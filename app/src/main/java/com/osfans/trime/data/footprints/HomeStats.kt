/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.data.footprints

/**
 * 首页「今日统计卡」要显示的数字（2026-11-15 加）。
 *
 * 单独抽成一个纯数据类 + 纯函数 [buildHomeStats]，是因为首页那张卡的正确性全在
 * 「30 天里哪几天该有柱子、连续多少天、今天新词几个」这些算术上，而这些算术
 * 在真机截图上根本看不出来对不对——只能靠单元测试盯住。
 */
internal data class HomeStats(
    /** 今天新学的词数 */
    val todayNew: Int,
    /** 今天复习的词数（不含新词） */
    val todayReviewed: Int,
    /** 连续学习天数（今天还没学则从昨天往前数） */
    val streak: Int,
    /** 近 30 天每天的总量，**按日期升序**，最后一项是今天 */
    val days: List<HomeStatsDay>,
) {
    val todayTotal: Int get() = todayNew + todayReviewed

    /** 30 天里最大的那天，用来给柱状图定高。全为 0 时返回 0（调用方据此画一条平底）。 */
    val peak: Int get() = days.maxOfOrNull { it.total } ?: 0

    val hasAnyRecord: Boolean get() = days.any { it.total > 0 }
}

internal data class HomeStatsDay(val day: String, val total: Int)

/**
 * 把 `word_review_days` 的原始记录折成首页要的形状。
 *
 * 三条容易写错的规则，都在下面的测试里钉住：
 * 1. **固定 30 格**，没有记录的那天要补 0，否则柱状图会把「没学」的天整段挤掉，
 *    看上去像是天天都在学；
 * 2. 日期按字符串比较（`yyyy-MM-dd` 定长，字典序 = 时间序），不解析成 Date——
 *    解析要走时区，跨时区会让某一天凭空多出来或少掉；
 * 3. 连续天数：今天学过就从今天往前数，今天没学就从昨天往前数（当天还没开始不算断签）。
 *
 * @param today 今天的 `yyyy-MM-dd`
 * @param records 全部复习记录（含历史，函数自己会过滤到 30 天窗口）
 */
internal fun buildHomeStats(
    today: String,
    records: List<WordReviewDayEntity>,
    window: Int = 30,
): HomeStats {
    val byDay = records.groupBy { it.day }
    val dates = lastDays(today, window)
    val days =
        dates.map { day ->
            HomeStatsDay(day, byDay[day].orEmpty().size)
        }
    val todayRecords = byDay[today].orEmpty()
    return HomeStats(
        todayNew = todayRecords.count { it.wasNew },
        todayReviewed = todayRecords.count { !it.wasNew },
        streak = learningStreak(records.mapTo(mutableSetOf()) { it.day }, today),
        days = days,
    )
}

/**
 * 从 [today] 往前的 [window] 天，按日期升序，最后一项是 [today]。
 *
 * 用 `SimpleDateFormat` + UTC 做日期加减：项目的 [learningDay] 也用 UTC 存日期字符串，
 * 这里换成 UTC 才不会在「本地时间晚上 8 点」这种时刻把日期算偏一天。
 */
internal fun lastDays(
    today: String,
    window: Int,
): List<String> {
    if (window <= 0) return emptyList()
    val format =
        java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
    val calendar =
        java.util.Calendar.getInstance(format.timeZone).apply {
            time = format.parse(today) ?: return listOf(today)
            add(java.util.Calendar.DAY_OF_MONTH, -(window - 1))
        }
    return (0 until window).map {
        format.format(calendar.time).also { calendar.add(java.util.Calendar.DAY_OF_MONTH, 1) }
    }
}
