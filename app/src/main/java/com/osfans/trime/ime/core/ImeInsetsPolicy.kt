// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.core

/** Window-relative geometry. An absent/unmeasured panel must never claim the whole screen. */
internal object ImeInsetsPolicy {
    fun contentTop(
        windowHeight: Int,
        inputVisible: Boolean,
        measuredTop: Int?,
        measuredHeight: Int,
        fallbackHeight: Int,
    ): Int {
        val height = windowHeight.coerceAtLeast(0)
        if (!inputVisible || height <= 1) return height
        if (
            measuredTop != null && measuredTop in 1 until height &&
            measuredHeight > 0 && measuredHeight <= height - measuredTop
        ) {
            return measuredTop
        }
        // A cached expanded panel or old display size must not become a full-screen fallback.
        return height - fallbackHeight.coerceIn(1, height / 2)
    }

    /**
     * 全屏书写时的 [contentTop]。全屏书写的输入法窗口是**满屏**的（画布透明铺满），
     * 但应用不能被顶掉：只有底部那一条（候选栏 + 控制条）算键盘。
     *
     * 为什么不能直接沿用 [contentTop]：那条路径依据 `keyboardView` 在窗口里的 top，
     * 而全屏时 `keyboardView` 自己就占满窗口，top = 0 → 应用可视区高度变成 0，
     * 用户看不到正在写进哪个输入框，也看不到已上屏的字。这里显式用「底栏高度」
     * 反推，才是「键盘向下收缩、整块屏幕可写」的正确几何。
     *
     * [bottomBarHeight] 拿不到（<= 0）时退回 [fallbackHeight]，绝不返回 0：
     * `contentTopInsets == 0` 会吞掉整个应用界面，比多留一条键盘更糟。
     */
    fun fullscreenContentTop(
        windowHeight: Int,
        bottomBarHeight: Int,
        fallbackHeight: Int,
    ): Int {
        val height = windowHeight.coerceAtLeast(0)
        if (height <= 1) return height
        val bar = if (bottomBarHeight > 0) bottomBarHeight else fallbackHeight
        val clamped = bar.coerceIn(1, height - 1)
        return height - clamped
    }
}
