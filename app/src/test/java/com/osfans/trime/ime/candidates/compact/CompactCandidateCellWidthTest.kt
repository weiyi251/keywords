/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 长中文候选词「显示不全」的守卫（2026-12-08，2026-12-17 改为自然宽不夹取）。
 *
 * 用户反馈：候选词右边被切掉，而且「好多都是两个字，第二个字就不显示」。
 * 旧实现把非高亮格内容宽度硬夹在 [COMPACT_CANDIDATE_MAX_WIDTH_DP] 以内，
 * 超出的部分只能靠缩字号或裁切兜底；2026-12-17 用户明确否决缩字号和裁切：
 * 「字多的话候选框就加宽就行了，反正可以一直向右延伸」。
 *
 * 因此候选字内容宽度不再设上限，只保底 [CompactCellWidthMetrics.minimumWidth]。
 */
class CompactCandidateCellWidthTest :
    StringSpec({
        val metrics =
            CompactCellWidthMetrics(
                minimumWidth = 48,
                translationMaximumWidth = 160,
                contentPadding = 10,
                translationPadding = 10,
            )

        "短词按自然宽度，不受上限影响" {
            compactCandidateCellWidth(metrics, contentWidth = 60, translationRequiredWidth = 0, primary = false) shouldBe 80
        }

        "长词按自然宽撑开，不会被压到最小值" {
            // 6 个汉字 × 约 28px ≈ 168 + 内边距 20 = 188，完整显示。
            compactCandidateCellWidth(metrics, contentWidth = 168, translationRequiredWidth = 0, primary = false) shouldBe 188
        }

        "超过 200dp 的长词也不夹宽，候选格按自然宽一直向右延伸" {
            compactCandidateCellWidth(metrics, contentWidth = 400, translationRequiredWidth = 0, primary = false) shouldBe 420
        }

        "首选格同样不设上限，整句也能完整撑开" {
            compactCandidateCellWidth(metrics, contentWidth = 400, translationRequiredWidth = 0, primary = true) shouldBe 420
        }

        "译词需要的宽度能让格子至少装下译词" {
            compactCandidateCellWidth(metrics, contentWidth = 60, translationRequiredWidth = 150, primary = false) shouldBe 150
        }

        "一字格也有下限，不会出现 0 宽" {
            compactCandidateCellWidth(metrics, contentWidth = 0, translationRequiredWidth = 0, primary = false) shouldBe 48
        }

        "源码守卫：候选字内容宽度不再有上限夹取" {
            val src =
                File("src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateCellWidth.kt")
                    .readText()
            src shouldNotContain "contentCap"
            src shouldNotContain "contentMaximumWidth"
        }
    })
