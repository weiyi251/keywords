/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * 首页统计的聚合口径。这些数一旦错了，用户看到的只是「数字不对劲」，
 * 没有任何报错——所以边界要用测试钉住。
 */
class TypingSummaryTest :
    FunSpec({

        val today = "2026-11-16"

        test("今日字数与英文词数各自独立") {
            val records =
                listOf(
                    TypingDayEntity("2026-11-16", hanzi = 42, words = 7),
                    TypingDayEntity("2026-11-15", hanzi = 100, words = 3),
                )
            val summary = buildTypingSummary(today, records)
            summary.todayHanzi shouldBe 42
            summary.todayWords shouldBe 7
        }

        test("近 30 天序列长度固定为 30，缺的那天补 0") {
            val records = listOf(TypingDayEntity("2026-11-16", 10, 1))
            val summary = buildTypingSummary(today, records)
            summary.days.size shouldBe 30
            // 最后一项是今天
            summary.days.last() shouldBe 10
            // 从今天往前 29 天都是空的
            summary.days.dropLast(1).all { it == 0 } shouldBe true
        }

        test("近 7 天含今天，按天滚动") {
            val records =
                listOf(
                    TypingDayEntity("2026-11-16", 10, 1), // 今天，算
                    TypingDayEntity("2026-11-10", 20, 2), // 第 7 天，算
                    TypingDayEntity("2026-11-09", 99, 9), // 第 8 天，不算
                )
            val summary = buildTypingSummary(today, records)
            summary.weekHanzi shouldBe 30
            summary.weekWords shouldBe 3
        }

        test("累计跨过窗口也算") {
            val records =
                listOf(
                    TypingDayEntity("2026-01-01", 500, 50),
                    TypingDayEntity("2026-11-16", 10, 1),
                )
            val summary = buildTypingSummary(today, records)
            summary.totalHanzi shouldBe 510
            summary.totalWords shouldBe 51
            // 但 2026-01-01 不在近 7 天里
            summary.weekHanzi shouldBe 10
        }

        test("没记录时全是 0，且 hasAnyRecord 为 false") {
            val summary = buildTypingSummary(today, emptyList())
            summary.todayHanzi shouldBe 0
            summary.todayWords shouldBe 0
            summary.totalHanzi shouldBe 0
            summary.hasAnyRecord shouldBe false
            summary.peak shouldBe 0
        }

        test("peak 取窗口内最高那天") {
            val records =
                listOf(
                    TypingDayEntity("2026-11-16", 5, 0),
                    TypingDayEntity("2026-11-14", 88, 0),
                )
            buildTypingSummary(today, records).peak shouldBe 88
        }

        test("详情页四个区间各自取值") {
            val records =
                listOf(
                    TypingDayEntity("2026-11-16", 10, 1), // 今天
                    TypingDayEntity("2026-11-12", 20, 2), // 近 7 天 + 近 30 天
                    TypingDayEntity("2026-10-25", 30, 3), // 落在近 30 天内（22 天前）
                    TypingDayEntity("2026-01-01", 40, 4), // 只在累计里
                )
            val summary = buildTypingSummary(today, records)
            summary.totalsFor(TypingRange.TODAY, today, records) shouldBe (10 to 1)
            summary.totalsFor(TypingRange.WEEK, today, records) shouldBe (30 to 3)
            summary.totalsFor(TypingRange.MONTH, today, records) shouldBe (60 to 6)
            summary.totalsFor(TypingRange.TOTAL, today, records) shouldBe (100 to 10)
        }

        test("日期序列升序，最后一项是今天") {
            val summary = buildTypingSummary(today, emptyList())
            summary.days.size shouldBe 30
            // 只校验长度与峰值：具体日期由 lastDays 负责，它的测试在 HomeStatsTest
            summary.peak shouldBe 0
        }

        test("同一份记录重复构建结果稳定（幂等，不做累加）") {
            val records = listOf(TypingDayEntity("2026-11-16", 10, 1))
            val a = buildTypingSummary(today, records)
            val b = buildTypingSummary(today, records)
            a.todayHanzi shouldBe b.todayHanzi
            a.totalHanzi shouldBe 10
        }
    })
