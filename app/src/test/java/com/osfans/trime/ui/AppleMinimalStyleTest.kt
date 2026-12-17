/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 设置页「苹果极简」改造的源码守卫（2026-12-11）。
 *
 * 布局渲染跑不了 JVM 单测，沿用本项目其它 *StyleTest 的字面量不变量写法。
 * 这些数值都是用户反馈「臃肿」后逐项调过的，回退一项就会悄悄变回厚重观感；
 * 而描边颜色是**故意不淡化**的——浅色主题曾因 #E5E5EA 太淡导致卡片看不清。
 */
private val PREF_ROW = File("src/main/res/layout/keywords_preference.xml")
private val PREF_CATEGORY = File("src/main/res/layout/keywords_preference_category.xml")
private val DIMENS = File("src/main/res/values/dimens.xml")
private val COLORS_LIGHT = File("src/main/res/values/colors.xml")
private val COLORS_NIGHT = File("src/main/res/values-night/colors.xml")

class AppleMinimalStyleTest :
    StringSpec({

        "偏好行是单行：标题左、当前值右对齐，不再上下两行" {
            val row = PREF_ROW.readText()
            row shouldContain """android:id="@android:id/title""""
            row shouldContain """android:id="@android:id/summary""""
            row shouldContain """android:gravity="end""""
            row shouldContain """android:maxLines="1""""
            // 旧结构是一个垂直 LinearLayout 把 title 和 summary 包起来，摘要独占第二行。
            row shouldNotContain """android:orientation="vertical""""
            row shouldContain """android:minHeight="52dp""""
            row shouldNotContain """android:minHeight="56dp""""
            row shouldContain """android:textSize="14sp""""
            // 控件仍在最右，不与右对齐的值重叠。
            row shouldContain """android:id="@android:id/widget_frame""""
        }

        "卡片度量：圆角收紧、线宽减半、侧边距放宽" {
            val d = DIMENS.readText()
            d shouldContain """<dimen name="keywords_preference_card_radius">12dp</dimen>"""
            d shouldContain """<dimen name="keywords_preference_card_stroke">0.5dp</dimen>"""
            d shouldContain """<dimen name="keywords_preference_row_gap">12dp</dimen>"""
            d shouldContain """<dimen name="keywords_preference_row_side_margin">20dp</dimen>"""
        }

        "分组标题与卡内正文左边界对齐，且留出呼吸空间" {
            val category = PREF_CATEGORY.readText()
            // 侧边距 20dp + 行内 paddingStart 16dp = 36dp。
            category shouldContain """android:layout_marginStart="36dp""""
            category shouldContain """android:layout_marginTop="20dp""""
        }

        "描边颜色保持可辨：曾因淡化导致浅色模式卡片看不清" {
            // 只减线宽、不改颜色。回退成 #E5E5EA 会重新引入「卡片轮廓看不见」。
            // 深色 2026-12-17 由暖棕 #5A554C 换成中性灰 #48484A（黑白灰配色）。
            (COLORS_LIGHT.readText().contains("""<color name="keywords_card_stroke">#C7C7CC</color>""")) shouldBe true
            (COLORS_NIGHT.readText().contains("""<color name="keywords_card_stroke">#48484A</color>""")) shouldBe true
        }

        "偏好行标题保持自然宽度，摘要占剩余宽度，标题不被挤窄" {
            // 2026-12-12：标题 weight=1、摘要 wrap_content 时，长摘要把标题压到 0dp，
            // 标题就竖排成「隐私/策略」。改成标题 wrap_content（最多 12em）、摘要 weight=1。
            val row = PREF_ROW.readText()
            row shouldContain """android:maxEms="12""""
            row shouldContain """android:layout_width="0dp""""
            row shouldContain """android:layout_weight="1""""
            val setup = File("src/main/java/com/osfans/trime/util/PreferenceScreen.kt").readText()
            setup shouldContain "isSingleLineTitle = true"
        }

        "设置首页入口卡高度统一，长描述不把标题挤成竖排" {
            // 2026-12-12：首页 6 行摘要是整句，用单行偏好布局会把标题压成窄列竖排、
            // 各卡参差。必须用专门的入口卡布局（标题上、描述下、统一最小高度）。
            val entry = File("src/main/res/layout/keywords_preference_entry.xml").readText()
            entry shouldContain """android:minHeight="72dp""""
            entry shouldContain """android:orientation="vertical""""
            // 标题与描述各限一行，长文本省略，不撑破卡片。
            (Regex("""android:maxLines="1"""").findAll(entry).count() >= 2) shouldBe true
            val mainFragment = File("src/main/java/com/osfans/trime/ui/main/MainFragment.kt").readText()
            mainFragment shouldContain "layoutResource = R.layout.keywords_preference_entry"
        }
    })
