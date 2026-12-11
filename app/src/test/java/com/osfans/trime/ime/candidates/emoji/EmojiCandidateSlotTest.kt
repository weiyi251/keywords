/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

/**
 * emoji 插进候选格子这一层的四条硬约束。
 *
 * 这些断言守的都是「错了不会报错、只会静默出错」的地方——
 * 与项目里踩过的 `ViewAnimator` 那个坑同类：
 */
class EmojiCandidateSlotTest :
    FunSpec({

        test("emoji 下标是负数，永远小于任何真实候选下标") {
            val slot = emojiIndexFor(0)
            (slot < 0) shouldBe true
            (slot < 0 && emojiIndexFor(5) < 0) shouldBe true
            // 与 CandidateViewHolder.idx 的默认值 -1 明确分开
            (emojiIndexFor(0) != -1) shouldBe true
            isEmojiCandidateIndex(-1) shouldBe false
        }

        test("下标能反解回「第几条」") {
            for (position in 0..9) {
                val slot = emojiIndexFor(position)
                isEmojiCandidateIndex(slot) shouldBe true
                emojiPositionFromIndex(slot) shouldBe position
            }
        }

        test("真实候选下标一律不认成 emoji") {
            listOf(0, 1, 5, 99).forEach { real ->
                isEmojiCandidateIndex(real) shouldBe false
                emojiPositionFromIndex(real) shouldBe -1
            }
        }

        test("emoji 下标的递增方向：前一条比后一条大") {
            // 反解靠减法，必须保证 position 变大时下标变小，否则反解会算错。
            (emojiIndexFor(0) > emojiIndexFor(1)) shouldBe true
            (emojiIndexFor(1) > emojiIndexFor(2)) shouldBe true
        }
    })
