/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.util

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import kotlin.math.abs

/**
 * 模糊核的行为约束。背景图只处理一次，跑偏了不会崩、只会难看，
 * 所以这里管的是「模糊到底有没有发生、方向对不对、左右均不均匀」。
 */
private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()

private fun stepEdge(
    width: Int,
    height: Int,
    edge: Int,
): IntArray = IntArray(width * height) { if (it % width < edge) BLACK else WHITE }

private fun redLine(
    pixels: IntArray,
    width: Int,
    y: Int,
): IntArray = IntArray(width) { pixels[y * width + it] and 0xFF }

class StackBlurTest :
    StringSpec({
        "radius 小于 1 时原样返回" {
            val source = stepEdge(16, 4, 8)
            val expected = source.copyOf()
            stackBlur(source, 16, 4, 0)
            source.toList() shouldBe expected.toList()
        }

        "均匀色不受影响" {
            val pixels = IntArray(20 * 6) { WHITE }
            stackBlur(pixels, 20, 6, 5)
            pixels.toSet() shouldBe setOf(WHITE)
        }

        "两个方向都要糊：横边与竖边都得出现过渡带" {
            val width = 24
            val horizontal = stepEdge(width, 5, 12).also { stackBlur(it, width, 5, 4) }
            // 紧贴阶跃两侧必须不再是纯色
            val row = redLine(horizontal, width, 2)
            (row[11] > 0) shouldBe true
            (row[12] < 255) shouldBe true

            val vertical = IntArray(width * 5) { if (it < width * 3) BLACK else WHITE }
            stackBlur(vertical, width, 5, 4)
            val column = IntArray(5) { vertical[it * width + 12] and 0xFF }
            (column[2] > 0) shouldBe true
            (column[3] < 255) shouldBe true
        }

        "阶跃边缘左右渐变对称" {
            // 竖遍若读到自己写回的数据，一侧会比另一侧糊得更狠，梯度就歪了
            val width = 32
            val edge = 16
            val pixels = stepEdge(width, 9, edge)
            stackBlur(pixels, width, 9, 6)
            val row = redLine(pixels, width, 4)
            for (d in 1..5) {
                abs(row[edge - d] - (255 - row[edge + d - 1])) shouldBeLessThan 6
            }
        }

        "模糊不改变整体亮度" {
            val width = 40
            val pixels = stepEdge(width, 7, 20)
            stackBlur(pixels, width, 7, 5)
            // 只比对边界两侧都够远的中段，边缘延展会吃掉两头
            val mid = pixels.filterIndexed { i, _ -> i % width in 12..27 }.map { it and 0xFF }
            (mid.average() in 118.0..137.0) shouldBe true
        }

        "退化尺寸不崩" {
            val one = IntArray(1) { BLACK }
            stackBlur(one, 1, 1, 3)
            one[0] shouldBe BLACK

            val four = IntArray(4) { WHITE }
            stackBlur(four, 2, 2, 3)
            four.toSet() shouldBe setOf(WHITE)
        }
    })
