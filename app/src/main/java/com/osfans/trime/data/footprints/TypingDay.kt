/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 每天打了多少字 / 多少个英文词。
 *
 * 一行 = 一天（`day` 是 `yyyy-MM-dd` 本地日期），与 `word_review_days` 同一套日期格式。
 * 只累加，不存明细——统计只需要天数序列，存明细会让库随时间无限增长，
 * 而本项目「不记录聊天上下文」的边界也不允许留全量输入内容。
 */
@Entity(tableName = TypingDayEntity.TABLE_NAME)
internal data class TypingDayEntity(
    @PrimaryKey val day: String,
    val hanzi: Int = 0,
    val words: Int = 0,
) {
    companion object {
        const val TABLE_NAME = "typing_days"
    }
}

@Dao
internal interface TypingDayDao {
    /** 当天累加。`ON CONFLICT REPLACE` 会清掉旧值，所以必须用 UPDATE-then-INSERT 两步。 */
    @Query(
        "INSERT INTO ${TypingDayEntity.TABLE_NAME} (day, hanzi, words) VALUES (:day, :hanzi, :words) " +
            "ON CONFLICT(day) DO UPDATE SET hanzi = hanzi + :hanzi, words = words + :words",
    )
    suspend fun add(
        day: String,
        hanzi: Int,
        words: Int,
    )

    @Query("SELECT * FROM ${TypingDayEntity.TABLE_NAME} WHERE day = :day LIMIT 1")
    suspend fun find(day: String): TypingDayEntity?

    /** 全部天数（首页/详情页都用它，量级是「天」不是「条」，直接全取）。 */
    @Query("SELECT * FROM ${TypingDayEntity.TABLE_NAME} ORDER BY day")
    fun all(): Flow<List<TypingDayEntity>>

    @Query("SELECT * FROM ${TypingDayEntity.TABLE_NAME} ORDER BY day")
    suspend fun allOnce(): List<TypingDayEntity>

    @Query("DELETE FROM ${TypingDayEntity.TABLE_NAME}")
    suspend fun clearAll()
}

/**
 * 按日累加打字量。
 *
 * 与 [InputFootprintRecorder] 分开：那一条是「遇见词」（要求命中译词），
 * 这一条是纯字数统计，每个上屏都记。门禁只用 [shouldCountTyping]。
 */
internal object TypingStatsStore {
    /** 把一次上屏计入当天。 */
    suspend fun record(
        text: String,
        timestamp: Long = System.currentTimeMillis(),
    ) {
        if (text.isEmpty()) return
        val count = countTyped(text)
        if (count.hanzi == 0 && count.words == 0) return
        // 日期键一律走 learningDay（本地时区），与 word_review_days 同源。
        // 不要另写一套 UTC 格式化：两套日期串混在同一个库里，跨零点就会
        // 出现「今天的数据记到昨天」这种查不出原因的偏移。
        val day = learningDay(timestamp)
        val store = InputFootprints.storeOrNull
        if (store == null) {
            timber.log.Timber.w("TypingStatsStore: store unavailable, drop ${count.hanzi}/${count.words}")
            return
        }
        runCatching {
            store.database.typingDayDao().add(day, count.hanzi, count.words)
        }.onFailure { timber.log.Timber.w(it, "TypingStatsStore: write failed for $day") }
    }
}
