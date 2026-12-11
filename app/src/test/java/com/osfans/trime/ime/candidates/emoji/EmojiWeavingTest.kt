/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 织入这一步的核心不变量：**原候选的顺序与相对位置一格不动**。
 *
 * 这是整件事里最容易被「优化」坏的地方——把 emoji 往前挪一格能省排版宽度，
 * 但会让用户按 1 选中的词从「你好」变成「😊」。这条测试就是为了让那种改动当场变红。
 */
class EmojiWeavingTest :
    FunSpec({

        test("emoji 紧跟在对应词后面，原候选顺序不变") {
            val candidates = listOf("哭", "笑", "你好")
            val emojis =
                listOf(
                    EmojiCandidate("😢", afterIndex = 0, sourceWord = "哭"),
                    EmojiCandidate("😂", afterIndex = 1, sourceWord = "笑"),
                )
            val woven =
                weaveEmojiCandidates(candidates, emojis) { emoji, _ -> emoji.emoji }
            woven shouldBe listOf("哭", "😢", "笑", "😂", "你好")
        }

        test("原候选的相对顺序绝不改变——第一个永远还在第一位") {
            val candidates = listOf("A", "B", "C")
            val emojis = listOf(EmojiCandidate("😢", 0, "A"))
            val woven = weaveEmojiCandidates(candidates, emojis) { e, _ -> e.emoji }
            // 第 0 位必须是原第一个候选，不能被 emoji 顶掉。
            woven.first() shouldBe "A"
            woven.filter { it in candidates } shouldBe candidates
        }

        test("同一个词的多条 emoji 连续排在一起，顺序与输入一致") {
            val candidates = listOf("哭", "笑")
            val emojis =
                listOf(
                    EmojiCandidate("😢", 0, "哭"),
                    EmojiCandidate("😭", 0, "哭"),
                    EmojiCandidate("😿", 0, "哭"),
                )
            val woven = weaveEmojiCandidates(candidates, emojis) { e, _ -> e.emoji }
            woven shouldBe listOf("哭", "😢", "😭", "😿", "笑")
        }

        test("afterIndex 超出范围时该 emoji 被丢弃，不崩") {
            val candidates = listOf("哭")
            val emojis = listOf(EmojiCandidate("😢", afterIndex = 5, sourceWord = "哭"))
            val woven = weaveEmojiCandidates(candidates, emojis) { e, _ -> e.emoji }
            woven shouldBe listOf("哭")
        }

        test("没有 emoji 时原样返回同一个实例，不做无谓拷贝") {
            val candidates = listOf("哭", "笑")
            val woven = weaveEmojiCandidates<Any>(candidates, emptyList()) { _, _ -> "x" }
            (woven === candidates) shouldBe true
        }

        test("候选为空时原样返回") {
            val emojis = listOf(EmojiCandidate("😢", 0, "哭"))
            val woven = weaveEmojiCandidates<Any>(emptyList(), emojis) { _, _ -> "x" }
            woven shouldBe emptyList()
        }

        test("织入的 emoji 各自带唯一负数下标") {
            val candidates = listOf("哭", "笑")
            val emojis =
                listOf(
                    EmojiCandidate("😢", 0, "哭"),
                    EmojiCandidate("😂", 1, "笑"),
                )
            val slots = ArrayList<Int>()
            weaveEmojiCandidates(candidates, emojis) { _, slot ->
                slots += slot
                slot
            }
            slots.size shouldBe 2
            slots.forEach { isEmojiCandidateIndex(it) shouldBe true }
            // 下标互不相同，否则点选会串到同一条
            slots.toSet().size shouldBe slots.size
        }

        test("emoji 掉在最后一位之后也能织入（afterIndex = 末位）") {
            val candidates = listOf("哭", "笑", "你好")
            val emojis = listOf(EmojiCandidate("👋", 2, "你好"))
            val woven = weaveEmojiCandidates(candidates, emojis) { e, _ -> e.emoji }
            woven shouldBe listOf("哭", "笑", "你好", "👋")
        }

        test("没组句时不给 emoji") {
            shouldOfferEmojiCandidates(listOf("哭"), composing = false) shouldBe false
        }

        test("没候选时不给 emoji") {
            shouldOfferEmojiCandidates(emptyList<Any>(), composing = true) shouldBe false
        }

        test("组过句且有候选才给") {
            shouldOfferEmojiCandidates(listOf("哭"), composing = true) shouldBe true
        }
    })
