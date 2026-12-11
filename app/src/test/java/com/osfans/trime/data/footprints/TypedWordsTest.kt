/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 统计详情「打过的字词」的区间与排序口径。
 *
 * 这些规则错了不会崩溃，只会显示「一串不相干的词」或「今天明明打了却空着」——
 * 和字数统计一样属于「错了也不报错」的那类，所以用纯函数测试钉住。
 */
class TypedWordsTest :
    FunSpec({

        val utc = TimeZone.getTimeZone("UTC")
        val today = "2026-11-16"

        fun stamp(day: String): Long = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { timeZone = utc }.parse(day)!!.time

        fun foot(text: String, count: Int, day: String) = InputFootprintEntity(text = text, lastUsedAt = stamp(day), useCount = count)

        val records =
            listOf(
                foot("你好", 9, today),
                foot("世界", 3, today),
                foot("中国", 7, "2026-11-15"), // 近 7 天
                foot("英文", 5, "2026-11-01"), // 近 30 天
                foot("远古", 11, "2026-01-01"), // 只在累计
            )

        test("今天只显示今天的词，按次数降序") {
            typedWordsForRange(records, TypingRange.TODAY, today, utc)
                .shouldContainExactly(TypedWord("你好", 9), TypedWord("世界", 3))
        }

        test("近 7 天含今天，按天滚动") {
            typedWordsForRange(records, TypingRange.WEEK, today, utc)
                .map { it.text }
                .shouldContainExactly("你好", "中国", "世界")
        }

        test("近 30 天不含 30 天前的词") {
            val words = typedWordsForRange(records, TypingRange.MONTH, today, utc)
            words.map { it.text }.shouldContainExactly("你好", "中国", "英文", "世界")
            words.none { it.text == "远古" } shouldBe true
        }

        test("累计全部都算，且次数最多的排最前（哪怕是很久以前打的）") {
            typedWordsForRange(records, TypingRange.TOTAL, today, utc)
                .map { it.text }
                .shouldContainExactly("远古", "你好", "中国", "英文", "世界")
        }

        test("没有 lastUsedAt 或次数为 0 的记录不展示") {
            val withInvalid =
                records +
                    listOf(
                        InputFootprintEntity(text = "无时间", useCount = 99),
                        InputFootprintEntity(text = "零次", lastUsedAt = stamp(today), useCount = 0),
                    )
            typedWordsForRange(withInvalid, TypingRange.TOTAL, today, utc)
                .none { it.text in setOf("无时间", "零次") } shouldBe true
        }

        test("次数相同时最近使用的在前，再相同时按词排序") {
            val tied =
                listOf(
                    foot("乙", 5, "2026-11-15"),
                    foot("甲", 5, today),
                    foot("丙", 5, today),
                )
            typedWordsForRange(tied, TypingRange.WEEK, today, utc)
                .map { it.text }
                // 丙(4E19) < 甲(7532)：同一天同一时间戳时按词字典序
                .shouldContainExactly("丙", "甲", "乙")
        }

        test("limit 截断，且非法 limit 返回空") {
            typedWordsForRange(records, TypingRange.TOTAL, today, utc, limit = 2).size shouldBe 2
            typedWordsForRange(records, TypingRange.TOTAL, today, utc, limit = 0).shouldBe(emptyList())
        }
    })
