/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * 格子级织入：把「第几个候选词」翻译成格子位置。
 *
 * 守的是分页相关的那条坑——`globalIndex` 是全局的，`afterIndex` 是页内的。
 * 两者混用会让第 2 批的 emoji 挂空或挂错词，而且**不报错**。
 */
class EmojiCellWeavingTest :
    FunSpec({

        data class Cell(
            val name: String,
            val globalIndex: Int,
        )

        fun weave(
            cells: List<Cell>,
            emojis: List<EmojiCandidate>,
        ): List<Cell> = weaveEmojiCells(cells, emojis, { it.globalIndex }) { proto, slot ->
            Cell(proto.text, slot)
        }

        test("emoji 挂在正确候选后面，且带负数下标") {
            val out =
                weave(
                    listOf(Cell("哭", 0), Cell("笑", 1), Cell("你好", 2)),
                    listOf(EmojiCandidate("😢", afterIndex = 0, sourceWord = "哭")),
                )
            out.map { it.name } shouldBe listOf("哭", "😢", "笑", "你好")
            isEmojiCandidateIndex(out[1].globalIndex) shouldBe true
        }

        test("afterIndex 按页内序号算，首格全局下标是 16 时仍挂在第 0 个词后面") {
            val out =
                weave(
                    listOf(Cell("哭", 16), Cell("笑", 17), Cell("你好", 18)),
                    listOf(EmojiCandidate("😢", afterIndex = 0, sourceWord = "哭")),
                )
            // 若不做换算，16 - 0 ≠ 0，emoji 会挂空。
            out.map { it.name } shouldBe listOf("哭", "😢", "笑", "你好")
        }

        test("afterIndex 落在第二个候选上") {
            val out =
                weave(
                    listOf(Cell("哭", 16), Cell("笑", 17), Cell("你好", 18)),
                    listOf(EmojiCandidate("😂", afterIndex = 1, sourceWord = "笑")),
                )
            out.map { it.name } shouldBe listOf("哭", "笑", "😂", "你好")
        }

        test("多条 emoji 各自拿到互不相同的下标") {
            val out =
                weave(
                    listOf(Cell("哭", 0), Cell("笑", 1)),
                    listOf(
                        EmojiCandidate("😢", 0, "哭"),
                        EmojiCandidate("😭", 0, "哭"),
                        EmojiCandidate("😂", 1, "笑"),
                    ),
                )
            val emojiSlots = out.filter { isEmojiCandidateIndex(it.globalIndex) }.map { it.globalIndex }
            emojiSlots.size shouldBe 3
            emojiSlots.toSet().size shouldBe 3
        }

        test("没有 emoji 时原样返回同一个实例") {
            val cells = listOf(Cell("哭", 0))
            val out = weaveEmojiCells<Cell>(cells, emptyList(), { it.globalIndex }) { _, _ -> Cell("x", 0) }
            (out === cells) shouldBe true
        }

        test("afterIndex 超出格子范围时丢弃，不崩") {
            val out =
                weave(
                    listOf(Cell("哭", 0)),
                    listOf(EmojiCandidate("😢", afterIndex = 9, sourceWord = "哭")),
                )
            out.map { it.name } shouldBe listOf("哭")
        }

        test("候选为空时原样返回") {
            val out = weaveEmojiCells<Cell>(emptyList(), listOf(EmojiCandidate("😢", 0, "哭")), { it.globalIndex }) { _, _ ->
                Cell("x", 0)
            }
            out shouldBe emptyList()
        }
    })
