/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 自定义表情覆盖表的纯逻辑（2026-12-12）。
 *
 * 这一层不碰 Android：编解码、去重、排序都在纯函数里做，
 * SharedPreferences 只是 [EmojiCustomization.save] 的落盘步骤；
 * 测试里 prefs 为 null，save/load/move/remove 仍走内存，足够守顺序与覆盖规则。
 */
class EmojiCustomizationTest :
    FunSpec({

        afterEach { EmojiCustomization.resetForTest() }

        test("编码/解码保留词与表情的顺序") {
            val entries = listOf("哭" to listOf("😭", "😢"), "笑" to listOf("😂"))
            decodeOverrides(encodeOverrides(entries)) shouldBe entries
        }

        test("空/损坏输入返回空表，不崩") {
            decodeOverrides(null) shouldBe emptyList()
            decodeOverrides("") shouldBe emptyList()
            decodeOverrides("不是表") shouldBe emptyList()
        }

        test("坏行跳过，不整表作废") {
            val raw = "哭\t😢\n\n没有tab的行\n\t😭\n笑\t\n笑\t😂"
            decodeOverrides(raw) shouldBe listOf("哭" to listOf("😢"), "笑" to listOf("😂"))
        }

        test("规范化：去空白、重复词只留第一条、重复表情去重") {
            val sanitized =
                sanitizeOverrides(
                    listOf(
                        " 哭 " to listOf("😭", " 😭 ", ""),
                        "哭" to listOf("😢"),
                        "笑" to listOf("😂"),
                    ),
                )
            sanitized shouldBe listOf("哭" to listOf("😭"), "笑" to listOf("😂"))
        }

        test("save/load/move/remove 保持顺序且即时生效") {
            EmojiCustomization.save(listOf("哭" to listOf("😭", "😢"), "笑" to listOf("😂")))
            EmojiCustomization.load() shouldBe listOf("哭" to listOf("😭", "😢"), "笑" to listOf("😂"))
            EmojiCustomization.overrideFor("哭") shouldBe listOf("😭", "😢")

            EmojiCustomization.move("笑", -1)
            EmojiCustomization.load().map { it.first } shouldBe listOf("笑", "哭")

            EmojiCustomization.remove("笑")
            EmojiCustomization.load().map { it.first } shouldBe listOf("哭")
            EmojiCustomization.overrideFor("笑") shouldBe null
        }

        test("setForWord 新增与覆盖同一个词") {
            EmojiCustomization.setForWord("哭", listOf("😢"))
            EmojiCustomization.setForWord("哭", listOf("😭", "😢"))
            EmojiCustomization.load() shouldBe listOf("哭" to listOf("😭", "😢"))
        }
    })
