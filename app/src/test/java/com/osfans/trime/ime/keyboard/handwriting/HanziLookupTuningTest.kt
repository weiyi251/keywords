/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import kotlin.math.hypot

/**
 * 连笔调参诊断台（JVM，真词库）：重连笔合成用例 × 松紧度扫描 × 变体扫描，
 * println 各组合下目标字的名次（结果在测试 XML 的 system-out 里看）。
 *
 * 断言只守底线（工整用例不得随参数劣化出前 5）；名次数字本身供人读——这是
 * 调参工具不是回归用例；真实样本回归见 HanziSampleReplayTest。
 */
class HanziLookupTuningTest :
    StringSpec({
        fun densify(
            stroke: List<Pair<Int, Int>>,
            spacing: Double = 7.0,
        ): IntArray {
            val points = ArrayList<Int>()
            for (seg in 0 until stroke.size - 1) {
                val (x1, y1) = stroke[seg]
                val (x2, y2) = stroke[seg + 1]
                val steps = maxOf(hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()) / spacing, 1.0).toInt()
                for (i in 0 until steps) {
                    val t = i.toDouble() / steps
                    points.add((x1 + (x2 - x1) * t).toInt())
                    points.add((y1 + (y2 - y1) * t).toInt())
                }
            }
            points.add(stroke.last().first)
            points.add(stroke.last().second)
            return points.toIntArray()
        }

        fun classifyVariant(
            strokes: List<List<Pair<Int, Int>>>,
            looseness: Double,
            withSplit: Boolean,
        ): List<ZinniaRecognizer.Candidate> {
            val parts = strokes.map { densify(it) }
            val points = parts.reduce { acc, next -> acc + next }
            val lengths = parts.map { it.size / 2 }.toIntArray()
            val best = HashMap<String, Float>()
            val variants =
                buildList {
                    add(points to lengths)
                    if (withSplit) {
                        HandwritingStrokes.splitConnected(points, lengths)?.let { add(it) }
                    }
                }
            for ((rawPoints, rawLengths) in variants) {
                val (normalized, normalizedLengths) =
                    HandwritingStrokes.prepareForRecognition(rawPoints, rawLengths, HandwritingWindow.NORMALIZED_CANVAS_SIZE)
                for (candidate in HanziLookupRecognizer.classify(normalized, normalizedLengths, 30, looseness)) {
                    val existing = best[candidate.text]
                    if (existing == null || existing < candidate.score) best[candidate.text] = candidate.score
                }
            }
            return best.entries
                .sortedByDescending { it.value }
                .take(30)
                .map { ZinniaRecognizer.Candidate(it.key, it.value) }
        }

        fun rank(
            candidates: List<ZinniaRecognizer.Candidate>,
            target: String,
        ) = candidates.indexOfFirst { it.text == target } + 1

        // 重连笔合成用例（300 框，参考 tune.py 的写/王笔画 + 手工连接段）
        val xieNeat =
            listOf(
                listOf(60 to 40, 70 to 62, 82 to 85, 95 to 105),
                listOf(30 to 140, 90 to 138, 150 to 134, 210 to 131, 262 to 130, 276 to 148, 285 to 165),
                listOf(75 to 185, 125 to 182, 175 to 180, 225 to 178),
                listOf(77 to 187, 79 to 215, 82 to 232, 120 to 230, 170 to 227, 220 to 225, 238 to 224, 242 to 250, 245 to 278, 230 to 262),
                listOf(35 to 282, 110 to 279, 185 to 277, 265 to 276),
            )
        // 写 5 笔并成 3 笔（点+冖连写；竖折钩连底横）
        val xieHeavy3 =
            listOf(
                listOf(60 to 40, 70 to 62, 82 to 85, 95 to 105, 150 to 122, 210 to 128, 262 to 130, 276 to 148, 285 to 165),
                listOf(75 to 185, 125 to 182, 175 to 180, 225 to 178),
                listOf(77 to 187, 79 to 215, 82 to 232, 120 to 230, 170 to 227, 220 to 225, 238 to 224, 242 to 250, 245 to 278, 230 to 262, 160 to 270, 90 to 278, 35 to 282, 110 to 279, 185 to 277, 265 to 276),
            )
        // 写 5 笔并成 2 笔（冖连横也并进来）
        val xieHeavy2 =
            listOf(
                listOf(60 to 40, 70 to 62, 82 to 85, 95 to 105, 150 to 122, 210 to 128, 262 to 130, 276 to 148, 285 to 165, 180 to 172, 120 to 175, 75 to 185, 125 to 182, 175 to 180, 225 to 178),
                listOf(77 to 187, 79 to 215, 82 to 232, 120 to 230, 170 to 227, 220 to 225, 238 to 224, 242 to 250, 245 to 278, 230 to 262, 160 to 270, 90 to 278, 35 to 282, 110 to 279, 185 to 277, 265 to 276),
            )
        // 王 4 笔并成 2 笔（三横用左端行程连起来 + 竖）
        val wangHeavy2 =
            listOf(
                listOf(40 to 60, 150 to 56, 255 to 52, 250 to 80, 60 to 132, 55 to 140, 150 to 137, 245 to 134, 248 to 160, 55 to 214, 48 to 220, 150 to 218, 250 to 214),
                listOf(148 to 56, 150 to 246),
            )

        "松紧度 × 变体扫描（诊断输出，看 system-out）" {
            opened shouldBe true
            val cases =
                listOf(
                    "写·工整5笔" to (xieNeat to "写"),
                    "写·连笔3笔" to (xieHeavy3 to "写"),
                    "写·连笔2笔" to (xieHeavy2 to "写"),
                    "王·连笔2笔" to (wangHeavy2 to "王"),
                )
            for (looseness in listOf(0.35, 0.45, 0.55, 0.65)) {
                for (withSplit in listOf(false, true)) {
                    val tag = "looseness=$looseness split=$withSplit"
                    val ranks =
                        cases.joinToString("  ") { (name, pair) ->
                            val (strokes, target) = pair
                            "$name=${rank(classifyVariant(strokes, looseness, withSplit), target)}"
                        }
                    println("TUNING $tag  $ranks")
                }
            }
        }

        "底线：工整用例不随松紧度劣化出前 5" {
            opened shouldBe true
            val shi =
                listOf(
                    listOf(40 to 110, 215 to 118),
                    listOf(128 to 20, 120 to 235),
                )
            for (looseness in listOf(0.35, 0.45, 0.55, 0.65)) {
                rank(classifyVariant(xieNeat, looseness, false), "写").let { rank ->
                    (rank in 1..5) shouldBe true
                }
                rank(classifyVariant(shi, looseness, false), "十").let { rank ->
                    (rank in 1..5) shouldBe true
                }
            }
        }
    }) {
    private companion object {
        private val opened: Boolean by lazy {
            HanziLookupRecognizer.openFromJson(File("src/main/assets/handwriting/mmah.json").readText())
        }
    }
}
