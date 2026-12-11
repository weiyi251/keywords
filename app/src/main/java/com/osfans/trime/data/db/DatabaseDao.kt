/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DatabaseDao {
    @Insert
    suspend fun insert(bean: DatabaseBean): Long

    @Update
    suspend fun update(bean: DatabaseBean)

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET text=:newText WHERE id=:id")
    suspend fun updateText(
        id: Int,
        newText: String,
    )

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET pinned=:pinned WHERE id=:id")
    suspend fun updatePinned(
        id: Int,
        pinned: Boolean,
    )

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET time=:timestamp WHERE id=:id")
    suspend fun updateTime(
        id: Int,
        timestamp: Long,
    )

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET category=:category WHERE id=:id")
    suspend fun updateCategory(
        id: Int,
        category: String?,
    )

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET category=:newName WHERE category=:oldName")
    suspend fun renameCategory(
        oldName: String,
        newName: String,
    )

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET category=NULL WHERE category=:name")
    suspend fun clearCategory(name: String)

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET category=NULL")
    suspend fun clearAllCategories()

    @Query("UPDATE ${DatabaseBean.TABLE_NAME} SET tag=:tag WHERE id=:id")
    suspend fun updateTag(
        id: Int,
        tag: String?,
    )

    @Delete
    suspend fun delete(bean: DatabaseBean)

    @Query("DELETE FROM ${DatabaseBean.TABLE_NAME} WHERE text=:text")
    suspend fun delete(text: String)

    @Query("DELETE FROM ${DatabaseBean.TABLE_NAME} WHERE id=:id")
    suspend fun delete(id: Int)

    @Delete
    suspend fun delete(beans: List<DatabaseBean>)

    @Query("DELETE FROM ${DatabaseBean.TABLE_NAME}")
    suspend fun deleteAll()

    @Query("DELETE FROM ${DatabaseBean.TABLE_NAME} WHERE NOT pinned")
    suspend fun deleteAllUnpinned()

    @Query("DELETE FROM ${DatabaseBean.TABLE_NAME} WHERE time<:timestamp AND pinned=0")
    suspend fun deletedUnpinnedEarlierThan(timestamp: Long)

    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} ORDER BY pinned DESC, time DESC")
    fun allBeans(): PagingSource<Int, DatabaseBean>

    /** :category 传 null 取全部；传具体分类名只取该分类。 */
    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} WHERE :category IS NULL OR category = :category ORDER BY pinned DESC, time DESC")
    fun beansInCategory(category: String?): PagingSource<Int, DatabaseBean>

    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} ORDER BY pinned DESC, time DESC")
    fun observeBeans(): Flow<List<DatabaseBean>>

    /** :category 传 null 取全部；传具体分类名只取该分类。 */
    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} WHERE :category IS NULL OR category = :category ORDER BY pinned DESC, time DESC")
    fun observeBeansInCategory(category: String?): Flow<List<DatabaseBean>>

    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} WHERE id=:id LIMIT 1")
    suspend fun get(id: Int): DatabaseBean?

    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} WHERE rowId=:rowId LIMIT 1")
    suspend fun get(rowId: Long): DatabaseBean?

    @Query("SELECT EXISTS(SELECT 1 FROM ${DatabaseBean.TABLE_NAME} WHERE pinned=0)")
    suspend fun haveUnpinned(): Boolean

    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} WHERE pinned=0")
    suspend fun getAllUnpinned(): List<DatabaseBean>

    @Query("SELECT * FROM ${DatabaseBean.TABLE_NAME} WHERE text=:text LIMIT 1")
    suspend fun find(text: String): DatabaseBean?

    @Query("SELECT COUNT(*) FROM ${DatabaseBean.TABLE_NAME}")
    suspend fun itemCount(): Int
}
