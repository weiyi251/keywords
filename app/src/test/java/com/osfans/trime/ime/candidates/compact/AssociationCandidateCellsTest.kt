/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import com.osfans.trime.ime.candidates.emoji.EMOJI_INDEX_BASE
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File

class AssociationCandidateCellsTest :
    StringSpec({
        "联想下标是独立负数段，不与 Rime 或 emoji 哨兵冲突" {
            val associationIndex = associationIndexFor(2)
            isAssociationCandidateIndex(associationIndex) shouldBe true
            associationPositionFromIndex(associationIndex) shouldBe 2
            isAssociationCandidateIndex(-1) shouldBe false
            isAssociationCandidateIndex(0) shouldBe false
            isAssociationCandidateIndex(EMOJI_INDEX_BASE) shouldBe false
            associationPositionFromIndex(EMOJI_INDEX_BASE) shouldBe -1
        }

        "联想文本编成与普通候选同构的格子" {
            val items = associationCandidateItems(listOf("好", "吗"), presentationVersion = 42L)
            items.map { it.candidate.text } shouldContainExactly listOf("好", "吗")
            items[0].globalIndex shouldBe associationIndexFor(0)
            items[1].globalIndex shouldBe associationIndexFor(1)
            items[1].presentationVersion shouldBe 42L
        }

        "联想格全部按高亮候选档测宽，长词不会被夹窄后缩字号（2026-12-09）" {
            val source = File("src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt").readText()
            val start = source.indexOf("private fun renderAssociationCandidates")
            val end = source.indexOf("internal fun clearAssociationCandidates")
            (start >= 0 && end > start) shouldBe true
            val body = source.substring(start, end)
            // 非首格若走 200dp 内容上限，AutoScaleTextView 会按比例缩字号，
            // 用户看到的就是「有的联想候选词显示变小」。
            body.contains("primary = true") shouldBe true
            body.contains("primary = item === items.firstOrNull()") shouldBe false
        }
    })
