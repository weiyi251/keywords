/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

/**
 * 首页统计卡需要的一屏数据。
 *
 * 照青简的首页（[文档](https://qingjian.app/docs/platforms/android-settings)）：
 * 「今日字数（附英文词数）、最近 30 天每天的字数」。用户要的是
 * 「今日打字数与英文词」，所以这两个是主角，其余是辅助。
 */
internal data class TypingSummary(
    /** 今天打的汉字数。 */
    val todayHanzi: Int = 0,
    /** 今天打的英文词数。 */
    val todayWords: Int = 0,
    /** 近 30 天每天的字数（汉字），按日期升序，最后一项是今天。 */
    val days: List<Int> = emptyList(),
    /** 近 7 天汉字总数。 */
    val weekHanzi: Int = 0,
    /** 近 7 天英文词总数。 */
    val weekWords: Int = 0,
    /** 累计汉字数。 */
    val totalHanzi: Int = 0,
    /** 累计英文词数。 */
    val totalWords: Int = 0,
) {
    val hasAnyRecord: Boolean get() = totalHanzi > 0 || totalWords > 0
    val peak: Int get() = days.maxOrNull() ?: 0
}

/** 统计窗口：详情页可在这四段之间切换，与青简一致。 */
internal enum class TypingRange {
    TODAY,
    WEEK,
    MONTH,
    TOTAL,
}

/**
 * 把 `typing_days` 的原始记录折成首页/详情页要的形状。
 *
 * @param today 今天的 `yyyy-MM-dd`（由 `learningDay` 生成，本地时区）
 */
internal fun buildTypingSummary(
    today: String,
    records: List<TypingDayEntity>,
    window: Int = HOME_STATS_WINDOW_DAYS,
): TypingSummary {
    val byDay = records.associateBy { it.day }
    val dates = lastDays(today, window)
    val days = dates.map { byDay[it]?.hanzi ?: 0 }
    val todayRecord = byDay[today]
    // 近 7 天：包含今天，按天滚动（不在周一归零——青简的口径也是这样，
    // 「近 7 天含今天，按天滚动，不在周一或周日归零」）。
    val weekDates = lastDays(today, WEEK_WINDOW_DAYS).toSet()
    val weekRecords = records.filter { it.day in weekDates }
    return TypingSummary(
        todayHanzi = todayRecord?.hanzi ?: 0,
        todayWords = todayRecord?.words ?: 0,
        days = days,
        weekHanzi = weekRecords.sumOf { it.hanzi },
        weekWords = weekRecords.sumOf { it.words },
        totalHanzi = records.sumOf { it.hanzi },
        totalWords = records.sumOf { it.words },
    )
}

/**
 * 取某个区间的合计，供详情页切换用。
 *
 * @return (汉字数, 英文词数)
 */
internal fun TypingSummary.totalsFor(
    range: TypingRange,
    today: String,
    records: List<TypingDayEntity>,
): Pair<Int, Int> =
    when (range) {
        TypingRange.TODAY -> todayHanzi to todayWords
        TypingRange.WEEK -> weekHanzi to weekWords
        TypingRange.MONTH -> {
            val dates = lastDays(today, MONTH_WINDOW_DAYS).toSet()
            val picked = records.filter { it.day in dates }
            picked.sumOf { it.hanzi } to picked.sumOf { it.words }
        }
        TypingRange.TOTAL -> totalHanzi to totalWords
    }

/** 首页统计卡覆盖的天数。青简是 30 天。 */
internal const val HOME_STATS_WINDOW_DAYS = 30

/** 「近 7 天」窗口，含今天。 */
internal const val WEEK_WINDOW_DAYS = 7

/** 「本月」在详情页里按近 30 天算——与首页图同一口径，不跟自然月走。 */
internal const val MONTH_WINDOW_DAYS = 30
