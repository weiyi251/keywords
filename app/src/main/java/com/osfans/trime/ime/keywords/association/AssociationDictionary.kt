/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 静态联想词表：从随包 Rime 词频表生成的「前词 → 后继」搭配。
 *
 * 青简的做法是本地 n-gram 与静态语言模型插值；Rime 官方 `librime-predict` 是
 * 「predict.db 共现库 + 预测词插进候选栏」。本项目已经有用户自己的搭配库
 * （[AssociationStore]），缺的是静态那一半，于是用一份随包 TSV 补上：
 *
 * - **追加型**（默认）：`天 → 气`，点击后把后继接在光标后；
 * - **补全型**（第四列 `c`）：`git → GitHub`，点击后替换掉刚上屏的前缀，
 *   这是英文补全必须的语义，详见 [AssociationSuggestion.completionPrefix]。
 *
 * 词表是只读资源，首次使用时在 IO 线程解析一次；解析失败只记日志，联想退化成
 * 内置词库 + 用户历史，不影响上屏。刻意异步：词表已近 2 MB，不能再让
 * `Application.onCreate` 的同步读盘把它算进冷启动时间。
 */
internal object AssociationDictionary : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.IO) {
    private const val ASSET_PATH = "keywords/association-zh.tsv"

    @Volatile
    private var initialized = false

    @Volatile
    private var appended: Map<String, List<String>> = emptyMap()

    @Volatile
    private var completions: Map<String, List<String>> = emptyMap()

    /**
     * 开始加载。重复调用无副作用；返回时**不保证**已经可查。
     *
     * 没有词条时联想只会少不会错，所以不值得为它阻塞启动或首帧。
     */
    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
        }
        val appContext = context.applicationContext
        launch {
            runCatching {
                appContext.assets.open(ASSET_PATH).bufferedReader().use { reader ->
                    parseAssociationTables(reader.readText())
                }
            }.onSuccess { tables ->
                appended = tables.appended
                completions = tables.completions
            }.onFailure { Timber.w(it, "Association dictionary unavailable") }
        }
    }

    /** 取某个前词的追加型后继；未收录或词表尚未加载完成时返回空表。 */
    fun successorsOf(prefix: String): List<String> = appended[prefix].orEmpty()

    /** 取某个前词的补全型词条（完整词，点击时替换前缀）。 */
    fun completionsOf(prefix: String): List<String> = completions[prefix].orEmpty()

    /** 解析结果：追加型与补全型分开存，点击路径才能各走各的上屏语义。 */
    internal data class Tables(
        val appended: Map<String, List<String>>,
        val completions: Map<String, List<String>>,
    )

    private const val MODE_COMPLETION = "c"

    /**
     * 解析生成的 TSV。
     *
     * 保留成独立纯函数，测试可以直接用样例串验证格式，不必依赖 Android AssetManager。
     * 行格式 `<prefix>\t<successor>\t<frequency>[\t<c>]`；注释行（`#` 开头）直接跳过。
     */
    internal fun parseAssociationTables(text: String): Tables {
        val appended = LinkedHashMap<String, ArrayList<String>>()
        val completions = LinkedHashMap<String, ArrayList<String>>()
        text.lineSequence().forEach { line ->
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val columns = line.split('\t')
            if (columns.size < 2) return@forEach
            val prefix = columns[0]
            val successor = columns[1]
            // 生成器已经过滤过，这里再守一道：手写/损坏的资产也不能把标点塞进候选栏。
            if (!isAssociatableToken(prefix) || !isAssociatableToken(successor)) return@forEach
            // 第四列是 `c` 表示补全型；手写补充表也允许省略权重、直接写成第三列 `c`。
            val completion = columns.drop(2).any { it == MODE_COMPLETION }
            // 追加型里「自己补自己」没有意义；补全型的目标是完整词，不受这条限制。
            if (!completion && prefix == successor) return@forEach
            val bucket = if (completion) completions else appended
            val list = bucket.getOrPut(prefix) { ArrayList() }
            if (successor !in list) list += successor
        }
        return Tables(appended = appended, completions = completions)
    }

    /** 只取追加型部分的兼容入口，现有调用方与测试按这个口径断言。 */
    internal fun parseAssociationTable(text: String): Map<String, List<String>> = parseAssociationTables(text).appended
}
