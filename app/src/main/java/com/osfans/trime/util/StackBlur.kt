/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import kotlin.math.max
import kotlin.math.min

/**
 * 堆栈模糊：两遍可分离滑窗盒状均值。两遍盒状的核形如三角形，一遍留下的方块感会被
 * 第二遍抹平，视觉上接近高斯，成本仍是每像素常数——与半径无关。
 *
 * 越界按「重复最外像素」处理，所以图边缘不会渗出暗边。alpha 一律写回不透明：
 * 这里只服务键盘背景图，输入是解码后的照片，没有半透明通道。
 *
 * radius 是单遍的窗口半径，小于 1 时原样返回。
 */
fun stackBlur(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
) {
    if (radius < 1 || width < 2 || height < 2) return
    boxPass(pixels, width, height, radius, horizontal = true)
    boxPass(pixels, width, height, radius, horizontal = false)
}

/** 沿一个方向做一遍滑窗均值；逐行/逐列取出一维来算，避免整幅临时副本。 */
private fun boxPass(
    pixels: IntArray,
    width: Int,
    height: Int,
    radius: Int,
    horizontal: Boolean,
) {
    val length = if (horizontal) width else height
    val lines = if (horizontal) height else width
    val div = radius * 2 + 1
    val line = IntArray(length)
    val last = length - 1

    fun at(
        row: Int,
        col: Int,
    ) = row * width + col

    for (i in 0 until lines) {
        for (j in 0 until length) {
            line[j] = pixels[if (horizontal) at(i, j) else at(j, i)]
        }
        var rs = 0
        var gs = 0
        var bs = 0
        for (k in -radius..radius) {
            val p = line[k.coerceIn(0, last)]
            rs += p shr 16 and 0xFF
            gs += p shr 8 and 0xFF
            bs += p and 0xFF
        }
        for (j in 0 until length) {
            val blurred = -0x1000000 or (rs / div shl 16) or (gs / div shl 8) or (bs / div)
            pixels[if (horizontal) at(i, j) else at(j, i)] = blurred
            // 窗口右移一格：进 j+radius+1、出 j-radius，两端都夹在图内
            val add = line[min(j + radius + 1, last)]
            val sub = line[max(j - radius, 0)]
            rs += (add shr 16 and 0xFF) - (sub shr 16 and 0xFF)
            gs += (add shr 8 and 0xFF) - (sub shr 8 and 0xFF)
            bs += (add and 0xFF) - (sub and 0xFF)
        }
    }
}
