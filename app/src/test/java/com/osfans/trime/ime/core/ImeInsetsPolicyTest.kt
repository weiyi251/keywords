// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.core

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class ImeInsetsPolicyTest :
    StringSpec({
        "ready keyboard and bottom loading panel expose only their actual area" {
            ImeInsetsPolicy.contentTop(2550, true, 1592, 958, 696) shouldBe 1592
            ImeInsetsPolicy.contentTop(2550, true, 1854, 696, 696) shouldBe 1854
            ImeInsetsPolicy.contentTop(2550, true, 400, 2150, 696) shouldBe 400
        }
        "missing detached and unmeasured panels use bounded fallback geometry" {
            for (top in listOf(null, 0, -1, 2600)) {
                ImeInsetsPolicy.contentTop(2550, true, top, 0, 696) shouldBe 1854
            }
        }
        "stale geometry after rotation cannot claim the entire window" {
            ImeInsetsPolicy.contentTop(1000, true, 1592, 958, 464) shouldBe 536
            ImeInsetsPolicy.contentTop(1000, true, 700, 958, 464) shouldBe 536
        }
        "hidden input never retains a touch region or a previous keyboard inset" {
            ImeInsetsPolicy.contentTop(2550, false, 1592, 958, 696) shouldBe 2550
        }
        "zero sized windows and excessive fallbacks are safe" {
            ImeInsetsPolicy.contentTop(0, true, 0, 0, 696) shouldBe 0
            ImeInsetsPolicy.contentTop(-1, true, null, 0, 696) shouldBe 0
            ImeInsetsPolicy.contentTop(1, true, 0, 1, 696) shouldBe 1
            ImeInsetsPolicy.contentTop(400, true, null, 0, 696) shouldBe 200
        }

        "全屏书写只把底部一条算键盘，应用不会被满屏输入法顶掉" {
            // 2026-10-27 用户：「全屏书写很不合理……键盘会向下收缩，整个屏幕都能书写」。
            // 输入法窗口是满屏的，如果照 contentTop 走（panel top = 0），应用可视区会被
            // 压成 0；这里必须反过来用「底栏高度」算。
            ImeInsetsPolicy.fullscreenContentTop(2550, 200, 696) shouldBe 2350
            ImeInsetsPolicy.fullscreenContentTop(2400, 240, 696) shouldBe 2160
        }

        "全屏书写拿不到底栏高度时退回可见的兜底，绝不返回 0" {
            // contentTopInsets == 0 会把整个应用界面吞掉，比多留一条键盘严重得多。
            ImeInsetsPolicy.fullscreenContentTop(2550, 0, 696) shouldBe 1854
            ImeInsetsPolicy.fullscreenContentTop(2550, -3, 400) shouldBe 2150
            // 底栏比窗口还高（测量与配置不同步的异常状态）也要夹住，留至少 1px 给应用。
            ImeInsetsPolicy.fullscreenContentTop(1000, 1500, 696) shouldBe 1
        }

        "零尺寸窗口在全屏书写下同样安全" {
            ImeInsetsPolicy.fullscreenContentTop(0, 200, 696) shouldBe 0
            ImeInsetsPolicy.fullscreenContentTop(1, 200, 696) shouldBe 1
        }
    })
