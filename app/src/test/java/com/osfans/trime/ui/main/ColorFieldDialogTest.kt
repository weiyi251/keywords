/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import com.osfans.trime.data.theme.CustomAppearance
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/** FloatArray 直接 shouldBe 比的是引用，转成 List 才按元素比。 */
private fun sv(
    x: Float,
    y: Float,
    size: Float,
): List<Float> = satValueAt(x, y, size).toList()

/**
 * 全色取色面板里能纯算的那部分：触点换算成 hsv 的两个分量，和偏好里那串十六进制的往返。
 *
 * [ColorFieldView] 的绘制与触摸要 Canvas，JVM 单测里一碰就炸，那部分靠真机截图验；
 * 但「拖到左上角到底是不是纯白」「0x 前缀漏了会不会变黑」这两件事是纯算术，必须在这里锁死。
 */
class ColorFieldDialogTest :
    StringSpec({
        "方块：左上纯白、右上最饱和、往下变暗，四个角各管一件事" {
            // (sat, value)：横向是饱和度，纵向从上往下是明度递减
            sv(0f, 0f, 200f) shouldBe listOf(0f, 1f)
            sv(200f, 0f, 200f) shouldBe listOf(1f, 1f)
            sv(0f, 200f, 200f) shouldBe listOf(0f, 0f)
            sv(200f, 200f, 200f) shouldBe listOf(1f, 0f)
            sv(100f, 100f, 200f) shouldBe listOf(0.5f, 0.5f)
        }

        "方块：手指甩出边界要夹住，不能算出负饱和度" {
            sv(-40f, -40f, 200f) shouldBe listOf(0f, 1f)
            sv(900f, 900f, 200f) shouldBe listOf(1f, 0f)
            // 还没测量出尺寸时（size=0）不能除零，给一个中性的纯白
            sv(10f, 10f, 0f) shouldBe listOf(0f, 1f)
        }

        "色相条：整条摊开 0-360，两端都夹在红上" {
            hueAt(0f, 300f) shouldBe 0f
            hueAt(150f, 300f) shouldBe 180f
            hueAt(300f, 300f) shouldBe 360f
            hueAt(-10f, 300f) shouldBe 0f
            hueAt(1000f, 300f) shouldBe 360f
            hueAt(5f, 0f) shouldBe 0f
        }

        "写回偏好的颜色串：定长八位，带符号的 Int 也要按无符号打出来" {
            CustomAppearance.colorHex(0xFF0A84FF.toInt()) shouldBe "0xFF0A84FF"
            CustomAppearance.colorHex(0) shouldBe "0x00000000"
            // 取色器给的是带符号 Int，最高位为 1 时格式化错一点就存成七位，下次读回来颜色就变了
            CustomAppearance.colorHex(0x80000000.toInt()) shouldBe "0x80000000"
            // 存取两头必须对得上：选完存进去，下次打开弹窗还是同一个颜色
            CustomAppearance.colorInt(CustomAppearance.colorHex(0xFF10F20C.toInt())) shouldBe 0xFF10F20C.toInt()
        }
    })
