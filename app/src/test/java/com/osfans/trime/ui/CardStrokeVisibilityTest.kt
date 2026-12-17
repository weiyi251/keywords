/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.doubles.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * 卡片描边的守卫（2026-11-15）。
 *
 * 用户反馈「浅色模式小组卡片看不清」。实测数据是根因：
 *   浅色：页面底 #ECECF0 vs 卡片 #FFFFFF = 1.18:1
 *   深色：页面底 #1D1C19 vs 卡片 #292723 = 1.14:1
 * 两个都远低于「肉眼可辨」的 1.5:1 门槛——纯靠明度差分不出卡片轮廓，
 * 在低质量屏幕上两张卡会融成一片。
 *
 * 单靠压暗背景解决不了：一直压到 #DEDEE3 也只有 1.34:1，而且整页会显脏。
 * 所以加 1dp 描边，提供不受屏幕素质影响的硬边界。
 *
 * 描边色**不能**复用 keywords_divider：那是卡片内部的线，浅一点无妨；
 * 描边要和卡片本身拉开差距。#E5E5EA vs 白卡只有 1.26:1，实测画上去仍看不见
 * （这一版试过，装机后像素采样确认没效果），所以另立 keywords_card_stroke。
 *
 * 本项目没有 Robolectric，沿用源码不变量 + 纯函数对比度计算。
 */
private const val LIGHT_COLORS = "src/main/res/values/colors.xml"
private const val DARK_COLORS = "src/main/res/values-night/colors.xml"
private const val CARD_DRAWABLE = "src/main/res/drawable/keywords_preference_card.xml"
private const val SELECTABLE_DRAWABLE = "src/main/res/drawable/keywords_preference_card_selectable.xml"
private const val PADDING_FRAGMENT = "src/main/java/com/osfans/trime/ui/common/PaddingPreferenceFragment.kt"
private const val HOME_FRAGMENT = "src/main/java/com/osfans/trime/ui/main/KeyWordsHomeFragment.kt"

/** 读某个 `values` 或 `values-night` 目录下 colors.xml 里名为 [name] 的颜色值。 */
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
    val channels = listOf(0, 2, 4).map { offset ->
        val value = clean.substring(offset, offset + 2).toInt(16) / 255.0
        if (value <= 0.03928) value / 12.92 else Math.pow((value + 0.055) / 1.055, 2.4)
    }
    return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2]
}

/** WCAG 相对对比度。要求 >= 1.5 才算「肉眼可辨」。 */
private fun contrast(
    first: String,
    second: String,
): Double {
    val a = relativeLuminance(first)
    val b = relativeLuminance(second)
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}

class CardStrokeVisibilityTest :
    StringSpec({
        val lightCard = readColor(LIGHT_COLORS, "keywords_surface")
        val lightStroke = readColor(LIGHT_COLORS, "keywords_card_stroke")
        val darkCard = readColor(DARK_COLORS, "keywords_surface")
        val darkStroke = readColor(DARK_COLORS, "keywords_card_stroke")

        "描边与卡片的对比度必须过肉眼可辨门槛（>= 1.5:1）" {
            // 这条是本轮的核心。原来描边用 keywords_divider（浅色 #E5E5EA），
            // vs 白卡 1.26:1，画上去装机看不见——像素采样确认过。
            contrast(lightStroke, lightCard) shouldBeGreaterThan 1.5
            contrast(darkStroke, darkCard) shouldBeGreaterThan 1.5
        }

        "描边色必须独立于分隔线色" {
            // 两者的职责不同：分隔线在卡片**内部**，浅一点无妨；描边要给卡片轮廓，
            // 必须比卡片本身明显。复用就会退回「看不见」。
            lightStroke shouldNotBe readColor(LIGHT_COLORS, "keywords_divider")
            darkStroke shouldNotBe readColor(DARK_COLORS, "keywords_divider")
        }

        "描边不能太重：与卡片的对比度不超过 3:1" {
            // 超过 3:1 就成了一条抢眼的深色轮廓线，与「轻量卡片」的设计目标相反。
            (contrast(lightStroke, lightCard) < 3.0) shouldBe true
            (contrast(darkStroke, darkCard) < 3.0) shouldBe true
        }

        "三处卡片实现都必须带描边" {
            // 这套 UI 有三个互不相干的卡片实现，漏任何一个都会出现「有的卡有边、有的没有」：
            // ① XML drawable（手搭布局）  ② 偏好框架的 ItemDecoration（代码画整组）
            // ③ 首页的 GradientDrawable（KeyWordsHomeFragment 代码构建）
            File(CARD_DRAWABLE).readText() shouldContain "@color/keywords_card_stroke"
            File(SELECTABLE_DRAWABLE).readText() shouldContain "@color/keywords_card_stroke"
            File(PADDING_FRAGMENT).readText() shouldContain "R.color.keywords_card_stroke"
            File(HOME_FRAGMENT).readText() shouldContain "R.color.keywords_card_stroke"
        }

        "描边宽度：XML 卡片 1dp，首页用 0.5dp 发丝线（不低于 1px）" {
            // 2026-12-18：首页改成 iOS 极简风，描边收成 0.5dp 发丝线；
            // 低密度屏上仍保底 1px，不会消失。设置页 XML 卡片维持 1dp。
            File(CARD_DRAWABLE).readText() shouldContain """android:width="1dp""""
            File(SELECTABLE_DRAWABLE).readText() shouldContain """android:width="1dp""""
            val home = File(HOME_FRAGMENT).readText()
            home shouldContain "hairlineStrokePx"
            home shouldContain "0.5f * context.resources.displayMetrics.density"
        }

        "首页卡片走统一的 card() 辅助，不再各处裸调 rounded()" {
            // rounded() 支持 stroke 但不传就是无描边；不许再有白卡裸调它。
            val home = File(HOME_FRAGMENT).readText()
            home shouldContain "private fun card(radius: Int = 16)"
            // 白卡必须走 card()。深色 hero 卡（keywords_brand_header）除外——
            // 它本身就是深底，不需要靠描边区分。
            Regex("""background = rounded\(surface\)""").containsMatchIn(home) shouldBe false
        }
    })