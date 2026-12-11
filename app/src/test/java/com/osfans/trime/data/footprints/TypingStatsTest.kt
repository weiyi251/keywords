/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 打字量统计的规则边界。这三条错了都不会报错，只会让首页数字看着不对。
 */
class TypingStatsTest :
    FunSpec({

        test("汉字按个算") {
            countTyped("你好") shouldBe TypingCount(hanzi = 2, words = 0)
            countTyped("今天天气很好") shouldBe TypingCount(hanzi = 6, words = 0)
        }

        test("英文按词算，不是按字母算") {
            // hello 5 个字母，但只是 1 个词——按字母算会让中英文不可比。
            countTyped("hello") shouldBe TypingCount(hanzi = 0, words = 1)
            countTyped("hello world") shouldBe TypingCount(hanzi = 0, words = 2)
        }

        test("中英混排各自算各自的") {
            countTyped("我 learn English") shouldBe TypingCount(hanzi = 1, words = 2)
        }

        test("标点、数字、空白都不算") {
            countTyped("，。！？123  \t\n") shouldBe TypingCount(0, 0)
            countTyped("你好，世界！") shouldBe TypingCount(hanzi = 4, words = 0)
        }

        test("连续字母被标点断开才算两个词") {
            countTyped("a-b") shouldBe TypingCount(0, 2)
            countTyped("a b") shouldBe TypingCount(0, 2)
            // 但没断开就是一个词
            countTyped("ab") shouldBe TypingCount(0, 1)
        }

        test("重音字母不断词（café 是一个词）") {
            countTyped("café") shouldBe TypingCount(0, 1)
        }

        test("emoji 不算字也不算词") {
            countTyped("😢") shouldBe TypingCount(0, 0)
            countTyped("哭😢") shouldBe TypingCount(hanzi = 1, words = 0)
        }

        test("扩展 A 的罕用字也算汉字") {
            countTyped("\u3400") shouldBe TypingCount(hanzi = 1, words = 0)
        }

        test("空串与纯空白都返回 0") {
            countTyped("") shouldBe TypingCount(0, 0)
            countTyped("   ") shouldBe TypingCount(0, 0)
        }

        test("累加：多次上屏把字数相加") {
            var total = TypingCount()
            total = countTyped("你好", total)
            total = countTyped("world", total)
            total = countTyped("中文", total)
            total shouldBe TypingCount(hanzi = 4, words = 1)
        }
    })
