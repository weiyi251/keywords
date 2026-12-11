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
 * 页内滑杆拖不动的两个真因（2026-11-15 装机反馈「有的参数滑不动」）。
 *
 * 两个都不报错、不崩溃，只表现为「手指在滑杆上拖，指针不动」：
 *
 * 1. **拖动回调里改 `isEnabled`**。`Preference.setEnabled()` 内部会 `notifyChanged()`，
 *    RecyclerView 于是在手指还按着的时刻重新绑定这一行 —— 正在拖的 SeekBar 被换掉，
 *    手势直接断在这里。表现是「拖一格就弹回去，再拖又弹回去」。
 * 2. **禁用态没有任何视觉反馈**。图片暗化在没选背景图时本来就该禁用，
 *    但一根灰不灰、亮不亮的正常滑杆摆在那儿，用户只能得到「这个设置坏了」的结论。
 */
private val SLIDER_ROW = File("src/main/java/com/osfans/trime/ui/main/SliderRow.kt")
private val CUSTOM_SECTION = File("src/main/java/com/osfans/trime/ui/main/CustomAppearanceSection.kt")

class SliderDragTest :
    StringSpec({
        "拖动回调里不许改滑杆的可用状态" {
            val source = CUSTOM_SECTION.readText()
            val changed = source.indexOf("onValueChanged = {")
            val committed = source.indexOf("onValueCommitted = {")
            (changed >= 0 && committed > changed) shouldBe true
            // 模糊强度原来在拖动回调里写 `blurRadiusRow?.isEnabled = ...`，
            // 拖一格就把自己重绑一次，手势当场断掉。
            // 可用状态只许在 applyImageState() 里改——那个不在拖动路径上。
            val dragging = source.substring(changed, committed)
            dragging shouldNotContain "isEnabled"
            source shouldContain "private fun applyImageState()"
            source shouldContain "imageOnlyPrefs.forEach {"
        }

        "拖动中只管重画预览，不落盘也不重绑" {
            val source = CUSTOM_SECTION.readText()
            val changed = source.indexOf("onValueChanged = {")
            val committed = source.indexOf("onValueCommitted = {")
            (changed >= 0 && committed > changed) shouldBe true
            // 拖动段（onValueChanged 与 onValueCommitted 之间）不许出现 refresh()：
            // refresh() 会重跑整条图片处理链，一条拖动几十次，预览卡成幻灯片
            val dragging = source.substring(changed, committed)
            dragging shouldNotContain "refresh()"
        }

        "滑杆自己也要挡住拖动中的重绑" {
            val source = SLIDER_ROW.readText()
            // 只改文字、不 notifyChanged，是「拖到一半视图被换掉」的另一道防线
            source shouldContain "valueText.text = format(value)"
            source shouldNotContain "valueText.text = format(value)\n                    notifyChanged()"
        }

        "禁用态必须看得出来，否则「滑不动」等于「坏了」" {
            val source = SLIDER_ROW.readText()
            source shouldContain "DISABLED_ALPHA"
            source shouldContain "bar.alpha = alpha"
            // 禁用时 SeekBar 自身也要跟着禁用，别只做视觉
            source shouldContain "bar.isEnabled = isEnabled"
        }

        "颜色行要有看得见的色块" {
            // 「面板色调」「强调色」原来用 keywords_preference_nested，那布局右列只有一个
            // 文字位，色块塞不进去 —— 结果两行在页面上是空白的，用户看不到当前是什么色。
            File("src/main/res/layout/keywords_preference_color.xml").readText() shouldContain "@+id/color_swatch"
            CUSTOM_SECTION.readText() shouldContain "R.layout.keywords_preference_color"
            // 色块必须带描边：选到接近卡片底色的值时，没边框就等于看不见
            File("src/main/res/drawable/keywords_color_swatch.xml").readText() shouldContain "keywords_card_stroke"
        }
    })
