/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 长中文候选词「显示不全」的守卫（2026-12-08）。
 *
 * 用户反馈：偶尔候选栏不跟随候选词的长度扩大，长词右边被切掉。
 * 根因是非高亮格的内容宽度被 [COMPACT_CANDIDATE_MAX_WIDTH_DP] 硬夹住，
 * 而只有首选格（primary=true）才不设上限。长词一旦不是首选，就被压到上限宽度，
 * 横向滚动的兜底又未必跟到尾部，于是看起来「显示不全」。
 *
 * 修法：把上限放宽到能容纳常见长词（4~6 字），同时保留单行布局的收敛逻辑。
 * 这里既测纯函数的宽度算式，也用源码守卫钉住常量没有被调回去。
 */
class CompactCandidateCellWidthTest :
    StringSpec({
        val metrics =
            CompactCellWidthMetrics(
                minimumWidth = 48,
                contentMaximumWidth = 200,
                translationMaximumWidth = 160,
                contentPadding = 10,
                translationPadding = 10,
            )

        "短词按自然宽度，不受上限影响" {
            compactCandidateCellWidth(metrics, contentWidth = 60, translationRequiredWidth = 0, primary = false) shouldBe 80
        }

        "长词在上限内按自然宽度撑开，不被压到最小值" {
            // 6 个汉字 × 约 28px ≈ 168 + 内边距 20 = 188，在 200 上限内完整显示。
            compactCandidateCellWidth(metrics, contentWidth = 168, translationRequiredWidth = 0, primary = false) shouldBe 188
        }

        "超过上限的内容被夹住，交给横向滚动兜底（不无限撑开）" {
            compactCandidateCellWidth(metrics, contentWidth = 400, translationRequiredWidth = 0, primary = false) shouldBe 200
        }

        "首选格仍不设上限，整句译文能完整撑开" {
            compactCandidateCellWidth(metrics, contentWidth = 400, translationRequiredWidth = 0, primary = true) shouldBe 420
        }

        "译词需要的宽度能让格子至少装下译词" {
            compactCandidateCellWidth(metrics, contentWidth = 60, translationRequiredWidth = 150, primary = false) shouldBe 150
        }

        "一字格也有下限，不会出现 0 宽" {
            compactCandidateCellWidth(metrics, contentWidth = 0, translationRequiredWidth = 0, primary = false) shouldBe 48
        }

        "源码守卫：非首选格上限已放宽到 200dp，不再是最初的 112dp" {
            val src = File("src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt").readText()
            val cap = Regex("""COMPACT_CANDIDATE_MAX_WIDTH_DP\s*=\s*(\d+)""").find(src)?.groupValues?.get(1)
            ((cap?.toIntOrNull() ?: 0) >= 180) shouldBe true
        }
    })
