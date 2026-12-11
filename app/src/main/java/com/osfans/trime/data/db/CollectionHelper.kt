/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

object CollectionHelper : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default) {
    private lateinit var cltDb: Database
    private lateinit var cltDao: DatabaseDao

    @Volatile
    var isAvailable: Boolean = false
        private set

    private val mutex = Mutex()

    private var lastBean: DatabaseBean? = null

    fun init(context: Context) {
        val database =
            Room
                .databaseBuilder(context, Database::class.java, "collection.db")
                .addMigrations(*Database.ALL_MIGRATIONS)
                .build()
        try {
            val dao = database.databaseDao()
            database.openHelper.writableDatabase
            cltDb = database
            cltDao = dao
            isAvailable = true
        } catch (error: Throwable) {
            isAvailable = false
            database.close()
            throw error
        }
    }

    suspend fun insert(bean: DatabaseBean) = cltDao.insert(bean)

    /**
     * 插入一条常用语并返回它的 id；内容已存在时只刷新时间，不重复插入。
     *
     * 与 [addNewBean] 的区别是**这个会等结果**：剪贴板的「转到常用语」要先确认它落库，
     * 再去删剪贴板那条，否则中途失败就会出现「剪贴板删了、常用语没进去」的丢数据。
     * 返回被插入/命中的那条 id。
     */
    suspend fun insertOrTouch(text: String, category: String? = null): Int? = mutex.withLock {
        if (text.isBlank()) return@withLock null
        val bean = DatabaseBean(text = text, category = category)
        cltDao.find(text)?.let {
            cltDao.updateTime(it.id, bean.time)
            lastBean = it.copy(time = bean.time)
            return@withLock it.id
        }
        val inserted =
            cltDb.withTransaction {
                val rowId = cltDao.insert(bean)
                cltDao.get(rowId) ?: bean
            }
        lastBean = inserted
        inserted.id
    }

    suspend fun get(id: Int) = cltDao.get(id)

    suspend fun haveUnpinned() = cltDao.haveUnpinned()

    fun allBeans() = cltDao.allBeans()

    fun beansInCategory(category: String?) = cltDao.beansInCategory(category)

    suspend fun setCategory(id: Int, category: String?) = cltDao.updateCategory(id, category)

    suspend fun renameCategory(oldName: String, newName: String) = cltDao.renameCategory(oldName, newName)

    suspend fun clearCategory(name: String) = cltDao.clearCategory(name)

    /** 常用语自定义标签（null = 清除标签）。 */
    suspend fun setTag(id: Int, tag: String?) = cltDao.updateTag(id, tag)

    fun observeBeans() = cltDao.observeBeans()

    fun observeBeansInCategory(category: String?) = cltDao.observeBeansInCategory(category)

    suspend fun pin(id: Int) = cltDao.updatePinned(id, true)

    suspend fun unpin(id: Int) = cltDao.updatePinned(id, false)

    suspend fun delete(id: Int) = cltDao.delete(id)

    suspend fun deleteAll(skipPinned: Boolean = true) {
        if (skipPinned) {
            cltDao.deleteAllUnpinned()
        } else {
            cltDao.deleteAll()
        }
    }

    suspend fun updateText(
        id: Int,
        text: String,
    ) {
        lastBean?.let {
            if (id == it.id) lastBean = it.copy(text = text)
        }
        cltDao.updateText(id, text)
    }

    fun addNewBean(text: String, category: String? = null, tag: String? = null) {
        launch {
            mutex.withLock {
                val bean = DatabaseBean(text = text, category = category, tag = tag)
                if (bean.text.isNullOrBlank()) return@withLock
                try {
                    cltDao.find(text)?.let {
                        lastBean = it.copy(time = bean.time)
                        cltDao.updateTime(it.id, bean.time)
                        return@withLock
                    }
                    val insertedBean = cltDb.withTransaction {
                        val rowId = cltDao.insert(bean)
                        cltDao.get(rowId) ?: bean
                    }
                    lastBean = insertedBean
                } catch (e: Exception) {
                    Timber.w("Failed to update collection database: $e")
                    lastBean = bean
                }
            }
        }
    }
}
