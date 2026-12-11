/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class HandwritingStrokesTest :
    StringSpec({
        "小于最小间距的抖动点被丢弃" {
            val strokes = HandwritingStrokes(minPointDistance = 3f)
            strokes.startStroke(10, 10)
            strokes.extendStroke(11, 11) shouldBe false
            strokes.extendStroke(20, 10) shouldBe true
            strokes.endStroke()
            strokes.toStrokeLengths() shouldBe intArrayOf(2)
            strokes.toPoints() shouldBe intArrayOf(10, 10, 20, 10)
        }

        "未 startStroke 的 extendStroke 自起新笔" {
            val strokes = HandwritingStrokes(minPointDistance = 1f)
            strokes.extendStroke(0, 0) shouldBe true
            strokes.endStroke()
            strokes.strokeCount shouldBe 1
            strokes.toStrokeLengths() shouldBe intArrayOf(1)
        }

        "两笔画按序拍平成 JNI 入参布局" {
            val strokes = HandwritingStrokes(minPointDistance = 1f)
            strokes.startStroke(0, 0)
            strokes.extendStroke(10, 0)
            strokes.endStroke()
            strokes.startStroke(0, 5)
            strokes.extendStroke(0, 15)
            strokes.endStroke()
            strokes.strokeCount shouldBe 2
            strokes.toStrokeLengths() shouldBe intArrayOf(2, 2)
            strokes.toPoints() shouldBe intArrayOf(0, 0, 10, 0, 0, 5, 0, 15)
        }

        "clear 清空已收笔与进行中的笔画" {
            val strokes = HandwritingStrokes(minPointDistance = 1f)
            strokes.startStroke(1, 1)
            strokes.extendStroke(2, 2)
            strokes.clear()
            strokes.isEmpty shouldBe true
            strokes.toPoints() shouldBe intArrayOf()
            strokes.toStrokeLengths() shouldBe intArrayOf()
        }

        "isEmpty 覆盖进行中的笔画" {
            val strokes = HandwritingStrokes()
            strokes.isEmpty shouldBe true
            strokes.startStroke(1, 1)
            strokes.isEmpty shouldBe false
            strokes.endStroke()
            strokes.isEmpty shouldBe false
            strokes.clear()
            strokes.isEmpty shouldBe true
        }

        "包围盒归一化：偏处一角的小字居中并撑满正方形" {
            // bbox (0,0)-(200,240)，side=256、margin=12：scaleX=232/200、scaleY=232/240（都未触 2 倍封顶）
            val (out, lengths) =
                HandwritingStrokes.prepareForRecognition(
                    intArrayOf(0, 0, 200, 240),
                    intArrayOf(2),
                )
            lengths[0] shouldBe 40 // 折线长约 328，重采样 328/8 ≈ 41，钳到上限 40
            out[0] shouldBe 12
            out[1] shouldBe 12
            out[out.size - 2] shouldBe 244
            out[out.size - 1] shouldBe 244
        }

        "放大倍数封顶：单独一个点笔不会被拉成整框长线" {
            // bbox 10×10，2 倍封顶后仍是小段居中斜线
            val (out, lengths) =
                HandwritingStrokes.prepareForRecognition(
                    intArrayOf(0, 0, 10, 10),
                    intArrayOf(2),
                )
            lengths[0] shouldBe 4
            out[0] shouldBe 118
            out[1] shouldBe 118
            out[out.size - 2] shouldBe 138
            out[out.size - 1] shouldBe 138
        }

        "单点笔画退化为画布中心" {
            val (out, lengths) =
                HandwritingStrokes.prepareForRecognition(
                    intArrayOf(500, 500),
                    intArrayOf(1),
                )
            lengths shouldBe intArrayOf(1)
            out shouldBe intArrayOf(128, 128)
        }

        "平滑抑制抖动且首尾点精确保留" {
            // y 在 50/80 之间抖动的折线：scaleY 触 2 倍封顶，y=50 → 98；平滑收敛中间点，首尾不动
            val (out, lengths) =
                HandwritingStrokes.prepareForRecognition(
                    intArrayOf(0, 50, 50, 80, 100, 50, 150, 80, 200, 50),
                    intArrayOf(5),
                )
            lengths[0] shouldBe 31
            out[0] shouldBe 12
            out[1] shouldBe 98
            out[out.size - 2] shouldBe 244
            out[out.size - 1] shouldBe 98
        }

        "多笔画分别重采样并保持拼接布局" {
            val (out, lengths) =
                HandwritingStrokes.prepareForRecognition(
                    intArrayOf(0, 0, 100, 0, 0, 100, 100, 100),
                    intArrayOf(2, 2),
                )
            // bbox (0,0)-(100,100)，2 倍封顶：两笔各映射为长 200 的横线，各重采样 25 点
            lengths shouldBe intArrayOf(25, 25)
            out[0] shouldBe 28
            out[1] shouldBe 28
            out[50] shouldBe 28 // 第二笔起点
            out[51] shouldBe 228
        }

        "点数与笔画长度不一致时原样返回" {
            val points = intArrayOf(1, 2, 3, 4)
            val lengths = intArrayOf(1)
            HandwritingStrokes.prepareForRecognition(points, lengths) shouldBe (points to lengths)
        }

        "连笔折线按拐点切成多条虚拟笔画" {
            // 一笔连写「几」形折线（3 个直角拐），每段采 6 个点
            val points = mutableListOf<Int>()
            val path = mutableListOf<Pair<Int, Int>>()
            val corners = listOf(0 to 0, 120 to 0, 120 to 120, 240 to 120, 240 to 240)
            for (i in 0 until corners.size - 1) {
                val (x1, y1) = corners[i]
                val (x2, y2) = corners[i + 1]
                for (t in 0 until 6) {
                    path.add(x1 + (x2 - x1) * t / 6 to y1 + (y2 - y1) * t / 6)
                }
            }
            path.forEach { (x, y) ->
                points.add(x)
                points.add(y)
            }
            val (out, lengths) = HandwritingStrokes.splitConnected(points.toIntArray(), intArrayOf(path.size))!!
            lengths.size shouldBe 4
            lengths.sum() * 2 shouldBe out.size
        }

        "直线与短笔画不触发分割" {
            val straight = mutableListOf<Int>()
            for (t in 0 until 40) {
                straight.add(10 + t * 10)
                straight.add(50)
            }
            val result = HandwritingStrokes.splitConnected(straight.toIntArray(), intArrayOf(40))
            result shouldBe null
        }

        "按排列重排笔画并重新拍平" {
            val points = intArrayOf(0, 0, 10, 0, 0, 100, 10, 100, 0, 200, 10, 200)
            val (out, lengths) = HandwritingStrokes.permuteStrokes(points, intArrayOf(2, 2, 2), intArrayOf(2, 0, 1))
            lengths shouldBe intArrayOf(2, 2, 2)
            out shouldBe intArrayOf(0, 200, 10, 200, 0, 0, 10, 0, 0, 100, 10, 100)
        }

        "笔顺重排集合：恒等加相邻交换加跳位交换" {
            HandwritingStrokes.strokeOrderings(1) shouldBe listOf(intArrayOf(0))
            HandwritingStrokes.strokeOrderings(2) shouldBe listOf(intArrayOf(0, 1), intArrayOf(1, 0))
            HandwritingStrokes.strokeOrderings(3) shouldBe
                listOf(intArrayOf(0, 1, 2), intArrayOf(1, 0, 2), intArrayOf(0, 2, 1), intArrayOf(2, 1, 0))
            // 超上限不再重排
            HandwritingStrokes.strokeOrderings(99) shouldBe listOf(IntArray(99) { it })
        }
    })
