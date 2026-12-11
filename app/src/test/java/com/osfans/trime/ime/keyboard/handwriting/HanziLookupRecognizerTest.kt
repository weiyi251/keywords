/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * HanziLookup 引擎端到端：真实 mmah 词库（9,507 字）上的工整与连笔识别，
 * 以及双引擎交错合并。笔画用折线控制点定义，测试内加密成近真实采样密度。
 */
class HanziLookupRecognizerTest :
    StringSpec({
        fun densify(
            stroke: List<Pair<Int, Int>>,
            spacing: Int = 7,
        ): IntArray {
            val points = ArrayList<Int>()
            for (seg in 0 until stroke.size - 1) {
                val (x1, y1) = stroke[seg]
                val (x2, y2) = stroke[seg + 1]
                val steps = maxOf(((x2 - x1) * (x2 - x1) + (y2 - y1) * (y2 - y1)) / (spacing * spacing), 1)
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

        fun recognize(vararg strokes: List<Pair<Int, Int>>): List<ZinniaRecognizer.Candidate> {
            val parts = strokes.map { densify(it) }
            val points = parts.reduce { acc, next -> acc + next }
            val lengths = parts.map { it.size / 2 }.toIntArray()
            val (normalized, normalizedLengths) =
                HandwritingStrokes.prepareForRecognition(points, lengths, HandwritingWindow.NORMALIZED_CANVAS_SIZE)
            return HanziLookupRecognizer.classify(normalized, normalizedLengths, 30)
        }

        fun rankOf(
            candidates: List<ZinniaRecognizer.Candidate>,
            target: String,
        ): Int = candidates.indexOfFirst { it.text == target } + 1

        "工整「一」进前 3" {
            opened shouldBe true
            val candidates = recognize(listOf(40 to 128, 220 to 128))
            rankOf(candidates, "一").let { rank ->
                (rank in 1..3) shouldBe true
            }
        }

        "工整「十」进前 3" {
            val candidates =
                recognize(
                    listOf(40 to 110, 215 to 118),
                    listOf(128 to 20, 120 to 235),
                )
            rankOf(candidates, "十").let { rank ->
                (rank in 1..3) shouldBe true
            }
        }

        "工整「写」（五笔）进前 10" {
            val candidates =
                recognize(
                    listOf(60 to 40, 70 to 62, 82 to 85, 95 to 105),
                    listOf(30 to 140, 90 to 138, 150 to 134, 210 to 131, 262 to 130, 276 to 148, 285 to 165),
                    listOf(75 to 185, 125 to 182, 175 to 180, 225 to 178),
                    listOf(77 to 187, 79 to 215, 82 to 232, 120 to 230, 170 to 227, 220 to 225, 238 to 224, 242 to 250, 245 to 278, 230 to 262),
                    listOf(35 to 282, 110 to 279, 185 to 277, 265 to 276),
                )
            rankOf(candidates, "写").let { rank ->
                (rank in 1..10) shouldBe true
            }
        }

        "连笔一笔「十」（横折连写）进前 10" {
            val candidates =
                recognize(
                    listOf(40 to 110, 120 to 114, 215 to 118, 205 to 150, 196 to 235),
                )
            rankOf(candidates, "十").let { rank ->
                (rank in 1..10) shouldBe true
            }
        }

        "连笔一笔「乙」（横折连写的 Z 形）进前 3" {
            // 两横 + 长斜连接段一笔连写，形状就是「乙」——识别成乙是正确行为，
            // 这条验证拐点分析 + DP 对齐在真连笔上的正向能力
            val candidates =
                recognize(
                    listOf(40 to 60, 225 to 66, 60 to 180, 230 to 190),
                )
            rankOf(candidates, "乙").let { rank ->
                (rank in 1..3) shouldBe true
            }
        }

        "双引擎交错合并：hanzi 先出、去重、按 limit 截断" {
            val hanzi =
                listOf(
                    ZinniaRecognizer.Candidate("写", 3f),
                    ZinniaRecognizer.Candidate("与", 2f),
                    ZinniaRecognizer.Candidate("冩", 1f),
                )
            val zinnia =
                listOf(
                    ZinniaRecognizer.Candidate("写", 9f),
                    ZinniaRecognizer.Candidate("马", 5f),
                    ZinniaRecognizer.Candidate("呜", 4f),
                    ZinniaRecognizer.Candidate("驫", 3f),
                )
            HandwritingWindow.mergeEngineCandidates(hanzi, zinnia, 20) shouldBe
                listOf("写", "与", "马", "冩", "呜", "驫")
            HandwritingWindow.mergeEngineCandidates(hanzi, zinnia, 3) shouldBe listOf("写", "与", "马")
            HandwritingWindow.mergeEngineCandidates(emptyList(), zinnia, 20) shouldBe
                listOf("写", "马", "呜", "驫")
            HandwritingWindow.mergeEngineCandidates(hanzi, emptyList(), 20) shouldBe
                listOf("写", "与", "冩")
        }

        "接线守卫：窗口双引擎调用与资产路径" {
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            window shouldContain "HanziLookupRecognizer.classify("
            window shouldContain "mergeEngineCandidates(hanzi, zinnia, MAX_CANDIDATES)"
            val recognizer =
                File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HanziLookupRecognizer.kt").readText()
            recognizer shouldContain "handwriting/mmah.json"
        }
    }) {
    private companion object {
        /** 懒加载一次词库（827 KB JSON 解析约数百毫秒，全部用例共享）。 */
        private val opened: Boolean by lazy {
            HanziLookupRecognizer.openFromJson(File("src/main/assets/handwriting/mmah.json").readText())
        }
    }
}
