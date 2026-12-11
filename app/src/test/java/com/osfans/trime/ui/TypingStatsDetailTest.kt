/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * 统计详情页「打过的字词」卡片的结构守卫（2026-11-16）。
 *
 * 这块内容容易「代码在但看不见」：字词流忘了 collect、区间切换忘了重画、
 * 或词表被塞进柱状图那一页——这些都不报错，只是页面少一块。按源码字面量守住。
 */
private val FRAGMENT = File("src/main/java/com/osfans/trime/ui/main/footprints/TypingStatsFragment.kt")

class TypingStatsDetailTest :
    StringSpec({

        "详情页挂了字词卡片，且从遇见词表取数" {
            val source = FRAGMENT.readText()
            source shouldContain "typedWordsForRange"
            source shouldContain "footprintDao.recent"
            source shouldContain "R.string.typing_stats_words_title"
            source shouldContain "R.string.typing_stats_words_empty"
        }

        "区间切换同时刷新数字与字词（两者都随 chip 变）" {
            val source = FRAGMENT.readText()
            val select = source.substringAfter("private fun select(").substringBefore("private fun render(")
            select shouldContain "render()"
            select shouldContain "renderWords()"
        }

        "三语都有字词卡片的字符串" {
            val keys = listOf("typing_stats_words_title", "typing_stats_words_empty", "typing_stats_word_count")
            listOf(
                "values/keywords_product_strings.xml",
                "values-zh-rCN/strings.xml",
                "values-zh-rTW/strings.xml",
            ).forEach { path ->
                val strings = File("src/main/res/$path").readText()
                keys.forEach { key -> (strings.contains("name=\"$key\"") shouldBe true) }
            }
        }
    })
