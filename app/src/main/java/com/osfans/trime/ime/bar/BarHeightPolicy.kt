/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar

/**
 * 候选栏竖直尺寸的唯一算式。单位一律 dp，由调用方转像素。
 * 放这里而不是写在视图里：JVM 单测跑不了 android.view，但可以跑这几个纯函数。
 */

/**
 * 候选正文区的高度：只看偏好，不看当前候选排了几行。
 * 任一行长到换第二行都会让整栏变高 → 输入法窗口跟着变高 → 毛玻璃背景图按新高度重缩放，
 * 那就是用户报的「候选词换行之后壁纸跳了一下」。
 */
fun candidateBarContentHeight(
    themedHeight: Int,
    sourceRowHeight: Int,
    translationLineHeight: Int,
    phoneticLineHeight: Int,
    reserveTranslationLine: Boolean,
    reservePhoneticLine: Boolean,
): Int {
    val translationHeight = if (reserveTranslationLine) translationLineHeight else 0
    val phoneticHeight =
        if (reserveTranslationLine && reservePhoneticLine) phoneticLineHeight else 0
    return maxOf(themedHeight, sourceRowHeight + translationHeight + phoneticHeight)
}

/** 整栏目标高度：引擎未就绪时退回主题高；译文带开着时兜一档音标行高度。 */
fun candidateBarTargetHeight(
    runtimeReady: Boolean,
    translationActive: Boolean,
    showingTab: Boolean,
    contentHeight: Int,
    phoneticThemedHeight: Int,
    themedHeight: Int,
): Int = when {
    !runtimeReady -> themedHeight
    translationActive && !showingTab -> maxOf(contentHeight, phoneticThemedHeight)
    else -> contentHeight
}

/**
 * 展开全部候选时整栏会转 GONE，从竖直链里消失。这段高度必须让给候选面板，
 * 否则输入法窗口整体变矮（装机实测 imeTop 从 1364 跳到 1511，差值正好是一栏的高），
 * 背景图在那一刻重缩放。工具栏本就没显示时无可让。
 */
fun reclaimableBarHeight(
    barTotalHeight: Int,
    unrolledCandidatesVisible: Boolean,
    hideQuickBar: Boolean,
): Int = if (unrolledCandidatesVisible && !hideQuickBar) barTotalHeight else 0
