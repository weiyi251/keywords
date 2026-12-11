/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * 「前词 → 后继词」的搭配统计表。
 *
 * 主键是 (prefix, successor) 组合，所以同一次搭配只累加计数，不会插入重复行。
 */
@Entity(
    tableName = AssociationPair.TABLE_NAME,
    primaryKeys = ["prefix", "successor"],
    indices = [Index("lastUsedAt")],
)
internal data class AssociationPair(
    /** 前一个词（查询键）。 */
    val prefix: String,
    /** 后继词（建议内容）。 */
    val successor: String,
    /** 用户这样搭配过多少次。 */
    val count: Int = 1,
    /** 最后一次这样搭配的时间，用于同频次时排序与冷数据淘汰。 */
    val lastUsedAt: Long = System.currentTimeMillis(),
) {
    companion object {
        const val TABLE_NAME = "association_pair"
    }
}

@Dao
internal interface AssociationDao {
    /** 命中已有搭配时累加计数（Room 的 UPSERT 语义，API 21 上也能用）。 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(pair: AssociationPair): Long

    @Query("UPDATE ${AssociationPair.TABLE_NAME} SET count = count + 1, lastUsedAt = :now WHERE prefix = :prefix AND successor = :successor")
    suspend fun touch(prefix: String, successor: String, now: Long)

    @Query("SELECT 1 FROM ${AssociationPair.TABLE_NAME} WHERE prefix = :prefix AND successor = :successor LIMIT 1")
    suspend fun exists(prefix: String, successor: String): Int?

    /**
     * 取某个前词的后继候选，按频次倒序。
     * 多取一些（[limit] 的倍数）交给 [rankSuccessors] 统一排序与裁剪，
     * 这样「排序规则」只有一处实现、只有一处测试。
     */
    @Query(
        "SELECT successor AS text, count AS count, lastUsedAt AS lastUsedAt FROM ${AssociationPair.TABLE_NAME} " +
            "WHERE prefix = :prefix ORDER BY count DESC, lastUsedAt DESC LIMIT :limit",
    )
    suspend fun successorsOf(prefix: String, limit: Int): List<SuccessorStat>

    /** 单个前词的后继条数，用于把表压到 [ASSOCIATION_MAX_SUCCESSORS_PER_PREFIX] 以内。 */
    @Query("SELECT COUNT(*) FROM ${AssociationPair.TABLE_NAME} WHERE prefix = :prefix")
    suspend fun countOfPrefix(prefix: String): Int

    /** 淘汰某个前词下最弱的一条（频次最低、最久未用）。 */
    @Query(
        "DELETE FROM ${AssociationPair.TABLE_NAME} WHERE prefix = :prefix AND successor IN (" +
            "SELECT successor FROM ${AssociationPair.TABLE_NAME} WHERE prefix = :prefix " +
            "ORDER BY count ASC, lastUsedAt ASC LIMIT :n)",
    )
    suspend fun trimPrefix(prefix: String, n: Int)

    @Query("SELECT COUNT(*) FROM ${AssociationPair.TABLE_NAME}")
    suspend fun totalRows(): Int

    /** 全局淘汰最久未用的一批，防止用户长期使用后表无限膨胀。 */
    @Query(
        "DELETE FROM ${AssociationPair.TABLE_NAME} WHERE rowid IN (" +
            "SELECT rowid FROM ${AssociationPair.TABLE_NAME} ORDER BY lastUsedAt ASC LIMIT :n)",
    )
    suspend fun trimOldest(n: Int)

    @Query("DELETE FROM ${AssociationPair.TABLE_NAME}")
    suspend fun clearAll()
}

@Database(entities = [AssociationPair::class], version = 1, exportSchema = false)
internal abstract class AssociationDatabase : RoomDatabase() {
    abstract fun associationDao(): AssociationDao

    companion object {
        /**
         * 刻意与 `clipboard.db`/`collection.db` **分开一个库**。
         *
         * 那两个库共用同一个 `Database` 类（见 `Database.kt` 的注释），任何迁移 SQL 都会同时
         * 作用到两边；联想表与它们毫无关系，混进去只会把「两个库共用一套迁移」这个已知坑再放大一层。
         * 独立库的代价只是多一个文件，换来的是：删这个功能时直接删库，不碰用户剪贴板与常用语。
         */
        const val DB_NAME = "association.db"
    }
}

/**
 * 联想历史仓库：记录用户上屏的词序，并按用户自己的搭配频次给建议。
 *
 * 全部离线。任何一步失败都只记日志、绝不影响上屏——联想是锦上添花，不能拖累打字。
 */
internal object AssociationStore : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.IO) {
    @Volatile
    private var dao: AssociationDao? = null

    /** 只用于避免重复初始化；数据库真正打开是异步的，见 [init]。 */
    @Volatile
    private var initialized = false

    @Volatile
    var isAvailable: Boolean = false
        private set

    private val mutex = Mutex()

    /** 上一次上屏的词，作为下一次搭配的前词；null = 句首或无有效上下文。 */
    @Volatile
    private var lastPrefix: String? = null

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
        }
        // 静态表与数据库互不依赖：数据库打不开时也要有词可联想。
        AssociationDictionary.init(context)
        // 打开 SQLite 是磁盘 IO，和静态词表一样放到 IO 线程：
        // `Application.onCreate` 在主线程，不能在这里同步等 `writableDatabase`。
        // 未就绪期间 `dao` 为 null，[suggest]/[onCommit] 都按「没有历史」降级，只少不错。
        launch {
            runCatching {
                val database =
                    Room
                        .databaseBuilder(context, AssociationDatabase::class.java, AssociationDatabase.DB_NAME)
                        // 这个库只存可再生的统计缓存，没有需要保全的用户数据，
                        // 所以宁可升级时重建，也不写迁移（少一处会静默失效的地方）。
                        .fallbackToDestructiveMigration(dropAllTables = true)
                        .build()
                database.openHelper.writableDatabase
                database.associationDao()
            }.onSuccess { d ->
                dao = d
                isAvailable = true
            }.onFailure { e ->
                isAvailable = false
                Timber.w(e, "Association database unavailable; suggestions disabled")
            }
        }
    }

    /** 清空学习到的搭配（设置页「清空联想记录」用）。 */
    fun clearAll() {
        launch {
            runCatching { dao?.clearAll() }
                .onFailure { Timber.w(it, "Failed to clear association history") }
            lastPrefix = null
        }
    }

    /**
     * 记录一次上屏，并推进「前词」上下文。
     *
     * 标点/换行会清空上下文（句读边界），其余合法词成为新的前词。
     * 这个方法不阻塞上屏：`launch` 到 IO 线程，失败只记日志。
     */
    fun onCommit(text: String) {
        if (text.isEmpty()) return
        val previous = lastPrefix
        if (breaksAssociationContext(text)) {
            lastPrefix = null
            return
        }
        if (!isAssociatableToken(text)) {
            // 超长内容（整句/网址）不作词，但它确实改变了上下文，清掉避免错配
            lastPrefix = null
            return
        }
        lastPrefix = text
        val prefix = previous ?: return
        launch {
            mutex.withLock {
                val d = dao ?: return@withLock
                val now = System.currentTimeMillis()
                runCatching {
                    if (d.exists(prefix, text) != null) {
                        d.touch(prefix, text, now)
                    } else {
                        d.insertIgnore(AssociationPair(prefix = prefix, successor = text, lastUsedAt = now))
                    }
                    // 双保险：单前词上限 + 全表上限
                    val ofPrefix = d.countOfPrefix(prefix)
                    if (ofPrefix > ASSOCIATION_MAX_SUCCESSORS_PER_PREFIX) {
                        d.trimPrefix(prefix, ofPrefix - ASSOCIATION_MAX_SUCCESSORS_PER_PREFIX)
                    }
                    val total = d.totalRows()
                    if (total > ASSOCIATION_MAX_PAIR_ROWS) {
                        d.trimOldest(total - ASSOCIATION_MAX_PAIR_ROWS)
                    }
                }.onFailure { Timber.w(it, "Failed to record association pair") }
            }
        }
    }

    /**
     * 按已上屏的上下文取建议。
     *
     * 查询键优先用**内存里记下的上一次上屏词**（[lastPrefix]）——它与写库时的 key 完全同源，
     * 必然对得上；只有进程重启后（内存前缀已丢）才退回去从编辑器文本里截末尾。
     * 这个顺序很重要：从文本里截词没有分词能力（见 [trailingTokenOf]），
     * 拿它当主力会让「今天」「天气」这类连续上屏的内容永远匹配不上。
     */
    suspend fun suggest(context: String, limit: Int): List<AssociationSuggestion> {
        if (limit <= 0) return emptyList()
        val prefix = lastPrefix ?: trailingTokenOf(context)
        if (prefix.isEmpty()) return emptyList()
        // 整句上屏时整段命不中词表（3 字以上上屏实测命中率 0%），退用末尾 2~4 字里
        // 第一个查得到后继的后缀当查询键；正常单字/二字词仍是整段本身。
        val key = resolveAssociationKey(prefix)
        // 内置词库 + 静态联想表都不依赖数据库：即使 association.db 打开失败，
        // 冷启动也该有常用搭配可显示。内置高频搭配排在静态词频表前面。
        val staticSuccessors = builtinSuccessorsOf(key) + staticSuccessorsOf(key)
        val d = dao
        val history =
            if (d == null) {
                emptyList()
            } else {
                val raw =
                    runCatching { d.successorsOf(key, limit * 3) }
                        .onFailure { Timber.w(it, "Failed to query association suggestions") }
                        .getOrNull()
                        ?: emptyList()
                rankSuccessors(raw, limit)
            }
        // 用户自己的搭配永远排前面；内置词只补历史留出的空位。
        val appendedSuggestions = filterSuggestionsForContext(mergeAssociations(history, staticSuccessors, limit), prefix)
        // 补全型（英文词条）不参与追加排序：它们的语义是「替换刚上屏的前缀」。
        return appendCompletions(appendedSuggestions, staticCompletionsOf(prefix), prefix, limit)
    }

    /**
     * 静态表查询，大小写各查一次。
     *
     * 用户打 `Git` 与 `git` 应当看到同一组建议；表里统一按小写建的索引。
     * 中文与 `@` 不受影响（`lowercase()` 对它们不改变内容）。
     */
    private fun staticSuccessorsOf(prefix: String): List<String> =
        AssociationDictionary.successorsOf(prefix).ifEmpty {
            val lower = prefix.lowercase()
            if (lower != prefix) AssociationDictionary.successorsOf(lower) else emptyList()
        }

    private fun staticCompletionsOf(prefix: String): List<String> =
        AssociationDictionary.completionsOf(prefix).ifEmpty {
            val lower = prefix.lowercase()
            if (lower != prefix) AssociationDictionary.completionsOf(lower) else emptyList()
        }

    /**
     * 把「刚上屏的整段文本」映射成真正去查词表的前词。
     *
     * 单字/二字词直接用整段；整句或三字以上的上屏内容先试末尾 4/3/2 字后缀，
     * 取第一个有静态后继的。查不到就退回整段，交由历史表决定（只少不错）。
     */
    private fun resolveAssociationKey(prefix: String): String {
        if (hasStaticSuggestions(prefix)) return prefix
        for (suffix in trailingHanSuffixes(prefix)) {
            if (hasStaticSuggestions(suffix)) return suffix
        }
        return prefix
    }

    private fun hasStaticSuggestions(key: String): Boolean =
        builtinSuccessorsOf(key).isNotEmpty() || staticSuccessorsOf(key).isNotEmpty()
}

/**
 * 把补全型词条接到追加型建议后面。
 *
 * 补全型排在最后是刻意的：中文历史与静态搭配命中时它们通常为空，
 * 只有 `git`/`npm` 这类英文前缀才会出现；一旦出现又不能挤掉更靠前的常用词。
 */
internal fun appendCompletions(
    existing: List<AssociationSuggestion>,
    completions: List<String>,
    prefix: String,
    limit: Int,
): List<AssociationSuggestion> {
    if (completions.isEmpty() || existing.size >= limit) return existing
    val result = ArrayList<AssociationSuggestion>(limit)
    result += existing
    val seen = existing.mapTo(HashSet()) { it.text }
    for (text in completions) {
        if (result.size >= limit) break
        if (!isAssociatableToken(text)) continue
        if (text == prefix) continue
        if (!seen.add(text)) continue
        result += AssociationSuggestion(text = text, kind = AssociationSuggestion.Kind.COMPLETION, completionPrefix = prefix)
    }
    return result
}
