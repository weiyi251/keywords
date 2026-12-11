/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

/**
 * 一个候选格的最终宽度，全项目只有这一处算式。
 *
 * 候选字那一行的自然宽与译词需要的宽度各自受自己的上限约束，最后取大：
 * - 自然宽：加左右内边距，夹进 [CompactCellWidthMetrics.minimumWidth]
 *   与 [CompactCellWidthMetrics.contentMaximumWidth] 之间；
 * - 译词宽：非高亮格落到 [CompactCellWidthMetrics.translationMaximumWidth] 以下，
 *   高亮格不设上限（一行装完早就不是要求了，长译词由整栏横向滑动看全）。
 *
 * 两种内边距都留着是既有行为：渲染端用的是主题的 candidatePadding，而历史上排版端
 * 还按另一个值算过一遍更宽的下限，两者取大才等于今天屏幕上的宽度。收敛成一种是另一件事。
 */
internal data class CompactCellWidthMetrics(
    val minimumWidth: Int,
    val contentMaximumWidth: Int,
    val translationMaximumWidth: Int,
    val contentPadding: Int,
    val translationPadding: Int,
)

internal fun compactCandidateCellWidth(
    metrics: CompactCellWidthMetrics,
    contentWidth: Int,
    translationRequiredWidth: Int,
    primary: Boolean,
): Int {
    val contentCap = if (primary) Int.MAX_VALUE else metrics.contentMaximumWidth
    val padded = maxOf(
        contentWidth + metrics.contentPadding * 2,
        contentWidth + metrics.translationPadding * 2,
    )
    val natural = padded.coerceIn(metrics.minimumWidth, contentCap)
    val translation =
        if (primary) translationRequiredWidth else minOf(translationRequiredWidth, metrics.translationMaximumWidth)
    return maxOf(natural, translation).coerceAtLeast(1)
}
