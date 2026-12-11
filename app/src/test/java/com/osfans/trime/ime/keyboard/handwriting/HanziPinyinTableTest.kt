/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 汉字→拼音表（assets/keywords/hanzi_pinyin.txt）的格式守卫。
 * 数据由 tools/gen_hanzi_pinyin.py 生成；生成器改格式必须同步改 [HanziPinyin] 读端，
 * 本测试用真实资产文件守住两边的契约。
 */
class HanziPinyinTableTest :
    StringSpec({
        beforeSpec {
            HanziPinyin.loadFromLines(
                File("src/main/assets/keywords/hanzi_pinyin.txt")
                    .readText(Charsets.UTF_8)
                    .split('\n'),
            )
        }

        "拼音表按键点严格递增且覆盖常用字" {
            val lines =
                File("src/main/assets/keywords/hanzi_pinyin.txt")
                    .readText(Charsets.UTF_8)
                    .split('\n')
                    .filter { it.isNotEmpty() }
            lines.size shouldBe 26703
            var previous = 0
            for (line in lines) {
                val parts = line.split('\t')
                parts.size shouldBe 2
                val code = line[0].code
                (code > previous) shouldBe true
                previous = code
                parts[1].isNotBlank() shouldBe true
            }
        }

        "HanziPinyin.of 查单字拼音、拒多字与代理对" {
            HanziPinyin.of("十") shouldBe "shi"
            HanziPinyin.of("写") shouldBe "xie"
            HanziPinyin.of("你好") shouldBe null
            HanziPinyin.of("") shouldBe null
            HanziPinyin.of("😀") shouldBe null
            HanziPinyin.of("A") shouldBe null
        }
    })
