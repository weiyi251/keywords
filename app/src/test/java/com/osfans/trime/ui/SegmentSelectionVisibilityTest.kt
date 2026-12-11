/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 分段控件选中态的守卫（2026-12-11 HIG 审计）。
 *
 * 问题不是「颜色不好看」，而是**选中态在深色下反相**：
 * 轨道 keywords_segment_surface = #302D28，选中胶囊原来复用 keywords_surface = #292723。
 * 设计稿像素采样（out/design/p-grouped.png）确认选中段确实比轨道更暗，
 * 视觉上像被按下去；Apple HIG 要求分段控件「clearly show their selection state」。
 *
 * 修法：新增 keywords_segment_selected，浅色仍为白胶囊，深色用 #636366
 * （比轨道亮 2.29:1，与选中文字 #F4ECE2 的对比度 5.1:1）。
 *
 * 本项目没有 Robolectric，沿用源码不变量 + 纯函数对比度计算。
 */
private const val LIGHT_COLORS = "src/main/res/values/colors.xml"
private const val DARK_COLORS = "src/main/res/values-night/colors.xml"
private const val ITEM_DRAWABLE = "src/main/res/drawable/keywords_segment_item_background.xml"
private const val PLAIN_DRAWABLE = "src/main/res/drawable/keywords_segment_background.xml"
private const val TEXT_SELECTOR = "src/main/res/color/keywords_segment_text.xml"

private fun readColor(
    path: String,
    name: String,
): String {
    val text = File(path).readText()
    val match = Regex("""<color name="$name">(#[0-9A-Fa-f]{6,8})</color>""").find(text)
    return match?.groupValues?.get(1) ?: error("找不到颜色 $name in $path")
}

private fun relativeLuminance(hex: String): Double {
    val clean = hex.removePrefix("#")
    val channels =
        listOf(0, 2, 4).map { offset ->
            val value = clean.substring(offset, offset + 2).toInt(16) / 255.0
            if (value <= 0.03928) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
        }
    return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
}

private fun contrast(
    first: String,
    second: String,
): Double {
    val a = relativeLuminance(first)
    val b = relativeLuminance(second)
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}

class SegmentSelectionVisibilityTest :
    StringSpec({
        val lightSelected = readColor(LIGHT_COLORS, "keywords_segment_selected")
        val darkSelected = readColor(DARK_COLORS, "keywords_segment_selected")
        val lightTrack = readColor(LIGHT_COLORS, "keywords_segment_surface")
        val darkTrack = readColor(DARK_COLORS, "keywords_segment_surface")
        val darkSurface = readColor(DARK_COLORS, "keywords_surface")
        val lightText = readColor(LIGHT_COLORS, "keywords_cocoa")
        val darkText = readColor(DARK_COLORS, "keywords_cocoa")

        "选中胶囊必须比轨道更亮，不能再复用深色卡片色" {
            relativeLuminance(lightSelected) shouldBeGreaterThan relativeLuminance(lightTrack)
            relativeLuminance(darkSelected) shouldBeGreaterThan relativeLuminance(darkTrack)
            darkSelected shouldNotBe darkSurface
        }

        "深色选中段与轨道要有可辨对比（>= 2:1）" {
            // 旧值 #292723 vs #302D28 只有 1.09:1，选中项几乎看不出来。
            contrast(darkSelected, darkTrack) shouldBeGreaterThan 2.0
        }

        "选中文字压在新胶囊上仍满足 4.5:1" {
            contrast(lightText, lightSelected) shouldBeGreaterThan 4.5
            contrast(darkText, darkSelected) shouldBeGreaterThan 4.5
        }

        "两种分段 drawable 的选中态都走专用色" {
            for (path in listOf(ITEM_DRAWABLE, PLAIN_DRAWABLE)) {
                val source = File(path).readText()
                source shouldContain "@color/keywords_segment_selected"
                // 选中态不能再退回卡片色，否则深色下又会反相。
                source shouldNotContain "@color/keywords_surface"
            }
        }

        "选中态同时改变文字颜色，不靠底色单独表达" {
            File(TEXT_SELECTOR).readText() shouldContain """android:state_selected="true""""
        }
    })
