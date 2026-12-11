/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import com.osfans.trime.core.CandidateProto
import com.osfans.trime.ime.candidates.unrolled.UnrolledCandidateItem
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** 候选栏「往右滑加载更多」的续接起点计算。 */
class CompactCandidateLoadMoreTest :
    StringSpec({
        fun cell(globalIndex: Int) = CompactCandidateCell(UnrolledCandidateItem(globalIndex, CandidateProto("你好$globalIndex", "", "")), 100)

        "first batch continues after the largest visible index" {
            // 首屏按偏好显示几个，最大索引 + 1 起步
            val base = listOf(cell(0), cell(1), cell(2))
            loadMoreStartIndex(emptyList(), base) shouldBe 3
        }

        "next batch continues after the last appended cell" {
            val base = listOf(cell(0), cell(1), cell(2))
            val appended = listOf(cell(3), cell(4), cell(5))
            loadMoreStartIndex(appended, base) shouldBe 6
        }

        "reordered first screen still continues after its max index" {
            // 多音节重排后首屏不是 0..n 连续，从最大索引之后续接（挤掉的短词不回头，已知取舍）
            val base = listOf(cell(2), cell(3), cell(0))
            loadMoreStartIndex(emptyList(), base) shouldBe 4
        }
    })
