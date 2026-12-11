/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe

/** 输入分析器几何：拐点切分与方向/长度/中心编码（与 mmah 词库同一编码系）。 */
class HanziInputAnalyzerTest :
    StringSpec({
        fun horizontalStroke(
            fromX: Int,
            toX: Int,
            y: Int,
        ): Pair<IntArray, IntArray> {
            val count = (toX - fromX) / 8 + 1
            val points = IntArray(count * 2)
            for (i in 0 until count) {
                points[i * 2] = fromX + i * 8
                points[i * 2 + 1] = y
            }
            return points to intArrayOf(count)
        }

        "横线切成一条子笔画，方向 0（向右）" {
            val (points, lengths) = horizontalStroke(20, 236, 128)
            val analyzed = HanziInputAnalyzer.analyze(points, lengths)
            analyzed.subStrokeCount shouldBe 1
            analyzed.strokes[0][0].direction shouldBe 0
        }

        "竖线方向 192（向下）" {
            val count = (236 - 20) / 8 + 1
            val points = IntArray(count * 2)
            for (i in 0 until count) {
                points[i * 2] = 128
                points[i * 2 + 1] = 20 + i * 8
            }
            val analyzed = HanziInputAnalyzer.analyze(points, intArrayOf(count))
            analyzed.subStrokeCount shouldBe 1
            analyzed.strokes[0][0].direction shouldBe 192
        }

        "L 形折线切成两条子笔画" {
            // 先向右再向下，拐点处切开；两段方向 0 与 192
            val leg = 14
            val points = IntArray(leg * 2 * 2)
            for (i in 0 until leg) {
                points[i * 2] = 40 + i * 8
                points[i * 2 + 1] = 60
            }
            for (i in 0 until leg) {
                points[(leg + i) * 2] = 40 + (leg - 1) * 8
                points[(leg + i) * 2 + 1] = 60 + (i + 1) * 8
            }
            val analyzed = HanziInputAnalyzer.analyze(points, intArrayOf(leg * 2))
            analyzed.subStrokeCount shouldBe 2
            analyzed.strokes[0].map { it.direction } shouldBe listOf(0, 192)
        }

        "横线长度归一化约为包围盒对角线的 0.707" {
            val (points, lengths) = horizontalStroke(20, 236, 128)
            val analyzed = HanziInputAnalyzer.analyze(points, lengths)
            // 归一化分母 = √2 × max(w,h) = √2 × 216；216 / (√2×216) ≈ 0.707 → ×255 ≈ 180
            analyzed.strokes[0][0].length shouldBe 180
        }

        "点笔画退化为一条零长子笔画" {
            val points = intArrayOf(128, 128, 128, 128, 128, 128, 128, 128)
            val analyzed = HanziInputAnalyzer.analyze(points, intArrayOf(4))
            analyzed.subStrokeCount shouldBe 1
            analyzed.strokes[0][0].length shouldBe 0
        }

        "连笔一笔写出的多个折被切开（右-下-右三段）" {
            // 模拟连笔「乙」形：右行 → 下折 → 右行
            val points = ArrayList<Int>()
            val marks = listOf(40 to 80, 160 to 80, 160 to 160, 236 to 160)
            for (seg in 0 until marks.size - 1) {
                val (x1, y1) = marks[seg]
                val (x2, y2) = marks[seg + 1]
                val steps = 12
                for (i in 0 until steps) {
                    val t = i.toDouble() / steps
                    points.add((x1 + (x2 - x1) * t).toInt())
                    points.add((y1 + (y2 - y1) * t).toInt())
                }
            }
            points.add(marks.last().first)
            points.add(marks.last().second)
            val analyzed = HanziInputAnalyzer.analyze(points.toIntArray(), intArrayOf(points.size / 2))
            analyzed.subStrokeCount shouldBe 3
            analyzed.strokes[0].map { it.direction } shouldBe listOf(0, 192, 0)
        }
    })
