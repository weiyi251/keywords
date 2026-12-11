/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

/**
 * 首页今日统计卡的算术。
 *
 * 为什么要单测这些数：卡片画得对不对能从截图上看出来，但「连续 7 天」这个 7 是不是对，
 * 截图上永远是对的（你只能看到它显示了个数字）。而这里最容易错的三处——补零、跨月、
 * 今天还没学时算不算断签——都属于「错了也看不出来」的那类。
 */
class HomeStatsTest :
    StringSpec({
        fun record(
            day: String,
            wasNew: Boolean = true,
        ) = WordReviewDayEntity(day = day, chinese = "词", english = "word", wasNew = wasNew)

        "固定 30 格，没记录的那天补 0 而不是消失" {
            // 只有今天一条记录，其余 29 天必须是 0 高度存在——
            // 少了它们，柱状图会把「没学」的整段挤掉，看上去像天天都在学
            val stats = buildHomeStats("2026-11-15", listOf(record("2026-11-15")))
            stats.days shouldHaveSize 30
            stats.days.last().day shouldBe "2026-11-15"
            stats.days.last().total shouldBe 1
            stats.days.dropLast(1).all { it.total == 0 } shouldBe true
        }

        "日期升序，最后一项是今天" {
            val stats = buildHomeStats("2026-11-15", emptyList())
            stats.days.first().day shouldBe "2026-10-17"
            stats.days.last().day shouldBe "2026-11-15"
            stats.days.map { it.day } shouldBe stats.days.map { it.day }.sorted()
        }

        "跨月往前数日期不跳格" {
            // 10 月 31 天：从 11-03 往前 30 天应落到 10-05
            val stats = buildHomeStats("2026-11-03", emptyList())
            stats.days.first().day shouldBe "2026-10-05"
            stats.days shouldHaveSize 30
        }

        "今日新词与复习分开数" {
            val stats =
                buildHomeStats(
                    "2026-11-15",
                    listOf(
                        record("2026-11-15", wasNew = true),
                        record("2026-11-15", wasNew = true),
                        record("2026-11-15", wasNew = false),
                    ),
                )
            stats.todayNew shouldBe 2
            stats.todayReviewed shouldBe 1
            stats.todayTotal shouldBe 3
        }

        "窗口外的旧记录不进柱图，但今天照常统计" {
            val stats =
                buildHomeStats(
                    "2026-11-15",
                    listOf(record("2026-01-01"), record("2026-11-15")),
                )
            stats.days.sumOf { it.total } shouldBe 1
            stats.todayTotal shouldBe 1
        }

        "今天学过：连续天数含今天" {
            val stats =
                buildHomeStats(
                    "2026-11-15",
                    listOf(record("2026-11-13"), record("2026-11-14"), record("2026-11-15")),
                )
            stats.streak shouldBe 3
        }

        "今天还没学：从昨天往前数，不算断签" {
            // 早上打开应用还没开始学，此时显示「连续 0 天」会让人以为昨天白学了
            val stats =
                buildHomeStats(
                    "2026-11-15",
                    listOf(record("2026-11-13"), record("2026-11-14")),
                )
            stats.streak shouldBe 2
        }

        "中间断一天就从断点重新数" {
            val stats =
                buildHomeStats(
                    "2026-11-15",
                    listOf(record("2026-11-10"), record("2026-11-11"), record("2026-11-13"), record("2026-11-14")),
                )
            // 11-15 没学 → 从 11-14 往前：14、13 连续，12 断了
            stats.streak shouldBe 2
        }

        "完全没记录：连续 0 天、没有柱、给空提示" {
            val stats = buildHomeStats("2026-11-15", emptyList())
            stats.streak shouldBe 0
            stats.todayTotal shouldBe 0
            stats.hasAnyRecord shouldBe false
            stats.peak shouldBe 0
        }

        "峰值取 30 天内最大的那天，窗外的不算" {
            val stats =
                buildHomeStats(
                    "2026-11-15",
                    listOf(
                        record("2026-01-01"),
                        record("2026-01-01"),
                        record("2026-01-01"),
                        record("2026-11-15"),
                    ),
                )
            // 1 月那三天在窗口外；否则柱子会被压扁成几乎看不见
            stats.peak shouldBe 1
        }

        "30 天窗口可改，边界按参数走" {
            buildHomeStats("2026-11-15", emptyList(), window = 7).days shouldHaveSize 7
            buildHomeStats("2026-11-15", emptyList(), window = 1).days.single().day shouldBe "2026-11-15"
        }
    })
