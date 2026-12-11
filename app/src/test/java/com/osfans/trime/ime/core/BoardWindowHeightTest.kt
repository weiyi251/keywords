/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 输入区域高度的算式（2026-10-26「手写画板太小」修复的守门测试）。
 *
 * 这段逻辑以前内联在 InputView 的协程里，改坏了只能装机目测，
 * 抽成纯函数后可以在这里钉死每个分支。
 */
class BoardWindowHeightTest :
    StringSpec({
        "非手写窗口沿用「主键盘高度 + 候选栏让出的高」" {
            resolveBoardWindowHeight(
                BoardHeightInputs(
                    keyboardHeightPx = 800,
                    reclaimedPx = 120,
                    handwritingHeightPx = 1600,
                    handwritingAttached = false,
                ),
            ) shouldBe 920
        }

        "手写窗口贴顶时用它自己的请求高度" {
            resolveBoardWindowHeight(
                BoardHeightInputs(
                    keyboardHeightPx = 800,
                    reclaimedPx = 120,
                    handwritingHeightPx = 1600,
                    handwritingAttached = true,
                ),
            ) shouldBe 1600
        }

        "请求高度为 0 时回退主键盘高度，绝不能把面板设成 0" {
            // 这是最危险的一档：高度 0 会让整个输入区域消失，用户完全没法输入
            resolveBoardWindowHeight(
                BoardHeightInputs(
                    keyboardHeightPx = 800,
                    reclaimedPx = 120,
                    handwritingHeightPx = 0,
                    handwritingAttached = true,
                ),
            ) shouldBe 920
            resolveBoardWindowHeight(
                BoardHeightInputs(800, 120, -5, handwritingAttached = true),
            ) shouldBe 920
        }

        "键盘高度尚未测量时（0）也不产生负高度" {
            resolveBoardWindowHeight(
                BoardHeightInputs(
                    keyboardHeightPx = 0,
                    reclaimedPx = 0,
                    handwritingHeightPx = 0,
                    handwritingAttached = false,
                ),
            ) shouldBe 0
        }

        "全屏书写直接占满屏高，不被键盘高度或档位百分比截断" {
            // 2026-10-27 用户要求「全屏书写的时候键盘会向下收缩，整个屏幕都能书写」：
            // 宿主高度必须是整屏，否则画布铺不满、又会回到「有个小画板」的形态。
            resolveBoardWindowHeight(
                BoardHeightInputs(
                    keyboardHeightPx = 800,
                    reclaimedPx = 120,
                    handwritingHeightPx = 0,
                    handwritingAttached = true,
                ),
                fullscreen = true,
                displayHeightPx = 2400,
            ) shouldBe 2400
        }

        "全屏书写但没拿到屏高时退回老算式，绝不把面板设成 0" {
            resolveBoardWindowHeight(
                BoardHeightInputs(
                    keyboardHeightPx = 800,
                    reclaimedPx = 120,
                    handwritingHeightPx = 0,
                    handwritingAttached = true,
                ),
                fullscreen = true,
                displayHeightPx = 0,
            ) shouldBe 920
        }

        "全屏书写的锚点必须是真实 view id，NO_ID / UNSET / PARENT 一律不许进全屏" {
            // 2026-11-01 用户报「一点手写使用全屏之后就卡死了，什么都点不了」。
            // 真因：`InputBarDelegate.view` 是个裸 LinearLayout，从来没设过 id，
            // 于是 `bottomToTop = inputBar.view.id` 拿到的是 View.NO_ID(-1)。
            // ConstraintLayout 把 -1 当作「没写这条约束」，剩下的
            // 「topToTop=PARENT + MATCH_CONSTRAINT」算出高度 0 → 画布与控制条一起消失；
            // 而 onComputeInsets 仍按整屏注册 touchableRegion，整块屏吞掉触摸。
            canApplyFullscreenWriting(-1) shouldBe false // View.NO_ID / LayoutParams.UNSET
            // PARENT_ID 是 0，它虽然「不是 -1」，但同样不是一条可用锚点：
            // 拿 >= 0 判会放它过去，正是这条判据要挡的错法。
            canApplyFullscreenWriting(0) shouldBe false
            canApplyFullscreenWriting(1) shouldBe true
            canApplyFullscreenWriting(0x7f010001) shouldBe true
        }
    })
