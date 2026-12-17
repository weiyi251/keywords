/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 底部悬浮导航栏守卫（2026-12-17）。
 *
 * 导航栏完全由代码构建，XML 里只有一个挂载点；少挂一次、丢了滑动动画或试打面板
 * 没联动隐藏都不会让构建失败，只能读源码钉住。
 */
class FloatingNavBarTest :
    StringSpec({
        val layout = File("src/main/res/layout/activity_main.xml").readText()
        val bar = File("src/main/java/com/osfans/trime/ui/main/FloatingNavBar.kt").readText()
        val activity = File("src/main/java/com/osfans/trime/ui/main/MainActivity.kt").readText()

        "主布局挂了悬浮导航栏，并给页面留出底部空间" {
            layout shouldContain "com.osfans.trime.ui.main.FloatingNavBar"
            layout shouldContain "@+id/floatingNavBar"
            layout shouldContain "android:paddingBottom=\"84dp\""
        }

        "玻璃圆角底 + 滑动药丸 + FastOutSlowIn 动画；去掉点击波纹与图标缩放反馈，并适当加宽" {
            bar shouldContain "LayerDrawable"
            bar shouldContain "cornerRadius"
            bar shouldContain "keywords_nav_glass"
            bar shouldContain "translationX"
            bar shouldContain "PathInterpolator"
            bar shouldContain "ITEM_WIDTH_DP = 80"
            bar shouldNotContain "selectableItemBackgroundBorderless"
            bar shouldNotContain "scaleX("
            bar shouldNotContain "scaleY("
        }

        "四个顶层标签接到对应路由，试打面板联动隐藏" {
            activity shouldContain "R.string.nav_home"
            activity shouldContain "R.string.nav_stats"
            activity shouldContain "R.string.nav_words"
            activity shouldContain "R.string.nav_settings"
            activity shouldContain "NavigationRoute.TypingStats"
            activity shouldContain "NavigationRoute.InputFootprints"
            activity shouldContain "NavigationRoute.AllSettings"
            activity shouldContain "setBarVisible(false)"
            activity shouldContain "onDismiss"
        }
    })
