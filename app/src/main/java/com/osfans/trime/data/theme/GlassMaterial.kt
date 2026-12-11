/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import com.osfans.trime.util.appContext
import kotlin.math.roundToInt

/**
 * 液态玻璃的分层材质。
 *
 * 说清楚一件事：Apple 的 Liquid Glass 是 Apple 平台专有 API，Android 上没有对应实现。
 * 这里复刻的是它公开的观感配方：半透明底色 + 顶部高光渐变 + 一圈 1px 内描边。
 * 底图仍然是 [CustomAppearance] 离线烤好的那张模糊图，不做运行时屏幕采样。
 *
 * 强度全部来自设置页滑杆，任何一层给 0 就不画；三项都给 0 时原样返回，等于回到旧观感。
 */
object GlassMaterial {
    private const val WHITE_RGB = 0x00FFFFFF
    private const val HAIRLINE_WIDTH_DP = 1f

    /** 滑杆百分比（0-100）换算成 alpha 字节。纯算术，JVM 单测直接断数字。 */
    fun alphaOf(percent: Int): Int = percent.coerceIn(0, 100) * 255 / 100

    /** 高光与描边都用白色，只调 alpha：浅色调靠白提亮，深色调同样靠白做玻璃边缘。 */
    fun whiteAt(percent: Int): Int = (alphaOf(percent) shl 24) or WHITE_RGB

    /**
     * 按深度系数压一档滑杆百分比，结果仍是整数百分比。
     *
     * 键帽上功能键本来就比字母键薄（`FUNCTION_KEY_DEPTH_ALPHA`），玻璃两层要跟着同一系数走，
     * 否则会出现「键面是淡的、高光却是浓的」这种自相矛盾的材质。
     */
    fun scalePercent(
        percent: Int,
        depthAlpha: Float,
    ): Int = (percent.coerceIn(0, 100) * depthAlpha).roundToInt().coerceIn(0, 100)

    private fun dpToPx(dp: Float): Float = appContext.resources.displayMetrics.density * dp

    /** 统一圆角（像素）。0 表示沿用主题里各自的圆角值。 */
    fun cornerPx(): Float = dpToPx(CustomAppearance.cornerDp().toFloat())

    fun decorate(
        base: Drawable?,
        cornerRadius: Float,
        specularPercent: Int,
        hairlinePercent: Int,
    ): Drawable? {
        base ?: return null
        if (specularPercent <= 0 && hairlinePercent <= 0) return base
        // 取一份参数的快照再进 apply：块里 `cornerRadius` 同时是这里的形参和 GradientDrawable 的属性名，
        // 裸名字会被解析成形参（val，不可赋值，直接编译失败），而「内描边要比外圆角缩进一个描边宽」
        // 要的正是这个参数值。换个不重名的局部量，两种解析规则下算出来的都是同一个数。
        val outerCorner = cornerRadius
        val layers = ArrayList<Drawable>(3)
        layers += base
        if (specularPercent > 0) {
            layers += GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(whiteAt(specularPercent), whiteAt(0)),
            ).apply { setCornerRadius(outerCorner) }
        }
        if (hairlinePercent > 0) {
            val width = dpToPx(HAIRLINE_WIDTH_DP).toInt().coerceAtLeast(1)
            layers += InsetDrawable(
                GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    setStroke(width, whiteAt(hairlinePercent))
                    setCornerRadius((outerCorner - width).coerceAtLeast(0f))
                },
                (width / 2f),
                (width / 2f),
                (width / 2f),
                (width / 2f),
            )
        }
        return LayerDrawable(layers.toTypedArray())
    }
}
