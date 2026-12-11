/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * HanziLookup 匹配器，移植自 HanziLookupJS（gugray/HanziLookupJS，GPL-3.0，
 * 源自 Jordan Kiang 的 HanziLookup）的 matcher.js 与 cubicCurve2D.js。
 *
 * 对每个词库字跑一条「输入子笔画 × 词库子笔画」的动态规划对齐（类 Needleman-Wunsch）：
 * 匹配上拿「方向分 × 长度分 × 位置接近度」，跳过任一侧的子笔画按其长度付罚分。
 * 跳过罚分就是连笔容错的来源——用户少写的笔画（连并）、多写的运笔段（连笔的连接段）
 * 都可以按长度代价跳过，而不是像 zinnia 那样整字特征错位。
 * 方向打分曲线对 180° 反向也给部分分（ occasional backwards writing）。
 * 浮点运算顺序与 JS 保持一致（含三次方程求根），保证与原实现同分。
 */
class HanziLookupMatcher(
    private val repo: List<RepoChar>,
    /** 平铺的词库子笔画：每条 3 个 int——方向、长度、中心字节（高半字节 x、低半字节 y）。 */
    private val substrokes: IntArray,
    /** 松紧度：控制参与匹配的笔画数/子笔画数偏离幅度。默认值见 [DEFAULT_LOOSENESS]。 */
    private val looseness: Double = DEFAULT_LOOSENESS,
) {
    data class RepoChar(
        val char: String,
        val strokeCount: Int,
        val subStrokeCount: Int,
        val offset: Int,
    )

    data class Match(val char: String, val score: Double)

    private val directionScoreTable =
        initCubicCurveScoreTable(
            CubicCurve(0.0, 1.0, 0.5, 1.0, 0.25, -2.0, 1.0, 1.0),
            DIRECTION_TABLE_SIZE,
        )
    private val lengthScoreTable =
        initCubicCurveScoreTable(
            CubicCurve(0.0, 0.0, 0.25, 1.0, 0.75, 1.0, 1.0, 1.0),
            LENGTH_TABLE_SIZE,
        )
    private val posScoreTable = DoubleArray(POS_TABLE_SIZE) { i -> 1 - sqrt(i.toDouble()) / 22.0 }

    /** 打分矩阵全局复用：第 0 行/列是「从头跳过 i 条」的种子罚分，其余每次匹配整片覆写。 */
    private val scoreMatrix = Array(MAX_SUB_STROKE_COUNT + 1) { DoubleArray(MAX_SUB_STROKE_COUNT + 1) }

    init {
        for (i in 0..MAX_SUB_STROKE_COUNT) {
            val penalty = -AVG_SUBSTROKE_LENGTH * SKIP_PENALTY_MULTIPLIER * i
            scoreMatrix[i][0] = penalty
            scoreMatrix[0][i] = penalty
        }
    }

    /** 返回按分数降序的前 [limit] 个候选。 */
    fun match(
        analyzed: HanziInputAnalyzer.AnalyzedCharacter,
        limit: Int,
    ): List<Match> {
        val strokeCount = analyzed.strokes.size
        if (strokeCount == 0 || analyzed.subStrokeCount == 0 || limit <= 0) return emptyList()
        if (analyzed.subStrokeCount > MAX_SUB_STROKE_COUNT) return emptyList()
        val inputDir = IntArray(analyzed.subStrokeCount)
        val inputLen = IntArray(analyzed.subStrokeCount)
        val inputCx = IntArray(analyzed.subStrokeCount)
        val inputCy = IntArray(analyzed.subStrokeCount)
        var i = 0
        for (stroke in analyzed.strokes) {
            for (sub in stroke) {
                inputDir[i] = sub.direction
                inputLen[i] = sub.length
                inputCx[i] = sub.centerX
                inputCy[i] = sub.centerY
                i++
            }
        }

        val strokeRange = strokesRange(strokeCount)
        val minStrokes = max(strokeCount - strokeRange, 1)
        val maxStrokes = min(strokeCount + strokeRange, MAX_STROKE_COUNT)
        val subStrokesRange = subStrokesRange(analyzed.subStrokeCount)
        val minSubStrokes = max(analyzed.subStrokeCount - subStrokesRange, 1)
        val maxSubStrokes = min(analyzed.subStrokeCount + subStrokesRange, MAX_SUB_STROKE_COUNT)

        val matches = ArrayList<Match>(repo.size / 4)
        for (repoChar in repo) {
            if (repoChar.strokeCount < minStrokes || repoChar.strokeCount > maxStrokes) continue
            if (repoChar.subStrokeCount < minSubStrokes || repoChar.subStrokeCount > maxSubStrokes) continue
            var score =
                computeMatchScore(inputDir, inputLen, inputCx, inputCy, subStrokesRange, repoChar)
            if (strokeCount == repoChar.strokeCount && strokeCount < CORRECT_NUM_STROKES_CAP) {
                // 笔画数恰好相同的少量加分，随笔画数增多线性衰减
                val bonus =
                    CORRECT_NUM_STROKES_BONUS * max(CORRECT_NUM_STROKES_CAP - strokeCount, 0) /
                        CORRECT_NUM_STROKES_CAP.toDouble()
                score += bonus * score
            }
            matches.add(Match(repoChar.char, score))
        }
        matches.sortByDescending { it.score }
        return if (matches.size <= limit) matches else matches.subList(0, limit).toList()
    }

    private fun computeMatchScore(
        inputDir: IntArray,
        inputLen: IntArray,
        inputCx: IntArray,
        inputCy: IntArray,
        subStrokesRange: Int,
        repoChar: RepoChar,
    ): Double {
        val inputCount = inputDir.size
        val repoCount = repoChar.subStrokeCount
        val offset = repoChar.offset
        for (x in 0 until inputCount) {
            val rowNext = scoreMatrix[x + 1]
            val rowCur = scoreMatrix[x]
            val iDir = inputDir[x]
            val iLen = inputLen[x]
            val icx = inputCx[x]
            val icy = inputCy[x]
            for (y in 0 until repoCount) {
                var newScore = Double.NEGATIVE_INFINITY
                if (abs(x - y) <= subStrokesRange) {
                    val base = offset + y * 3
                    val cDir = substrokes[base]
                    val cLen = substrokes[base + 1]
                    val bCenter = substrokes[base + 2]
                    val skip1 = rowCur[y + 1] - iLen / 256.0 * SKIP_PENALTY_MULTIPLIER
                    val skip2 = rowNext[y] - cLen / 256.0 * SKIP_PENALTY_MULTIPLIER
                    val skipScore = max(skip1, skip2)
                    val matchScore = computeSubStrokeScore(iDir, iLen, cDir, cLen, icx, icy, bCenter)
                    newScore = max(rowCur[y] + matchScore, skipScore)
                }
                rowNext[y + 1] = newScore
            }
        }
        return scoreMatrix[inputCount][repoCount]
    }

    private fun computeSubStrokeScore(
        inputDir: Int,
        inputLen: Int,
        repoDir: Int,
        repoLen: Int,
        inputCx: Int,
        inputCy: Int,
        bCenter: Int,
    ): Double {
        var score = directionScore(inputDir, repoDir, inputLen) * lengthScore(inputLen, repoLen)
        if (bCenter > 0) {
            val dx = inputCx - (bCenter shr 4)
            val dy = inputCy - (bCenter and 0x0f)
            val closeness = posScoreTable[dx * dx + dy * dy]
            score = if (score > 0) score * closeness else score / closeness
        }
        return score
    }

    private fun directionScore(
        direction1: Int,
        direction2: Int,
        inputLength: Int,
    ): Double {
        var score = directionScoreTable[abs(direction1 - direction2)]
        // 短笔画（点）方向本就不可靠，给方向分兜底
        if (inputLength < 64) {
            val shortLengthBonusMax = min(1.0, 1.0 - score)
            val shortLengthBonus = shortLengthBonusMax * (1 - inputLength / 64.0)
            score += shortLengthBonus
        }
        return score
    }

    private fun lengthScore(
        length1: Int,
        length2: Int,
    ): Double = lengthScoreTable[lengthRatio(length1, length2)]

    private fun lengthRatio(
        length1: Int,
        length2: Int,
    ): Int {
        // 与 JS 同式：短者 << 7 再除以长者。JS 里 0/0 得 NaN 落表外，这里钳成 0（两条退化零长子笔画算完全匹配）
        val ratio =
            if (length1 > length2) {
                Math.round(length2.toDouble() * 128 / length1)
            } else {
                Math.round(length1.toDouble() * 128 / length2.coerceAtLeast(1))
            }
        return ratio.toInt().coerceIn(0, 128)
    }

    /** 输入 [strokeCount] 笔时允许词库字偏离的笔画数（松紧度经三次曲线映射）。 */
    private fun strokesRange(strokeCount: Int): Int {
        if (looseness == 0.0) return 0
        if (looseness == 1.0) return MAX_STROKE_COUNT
        val curve =
            CubicCurve(
                0.0,
                0.0,
                0.35,
                strokeCount * 0.4,
                0.6,
                strokeCount.toDouble(),
                1.0,
                MAX_STROKE_COUNT.toDouble(),
            )
        val t = curve.firstSolutionForX(looseness)
        return Math.round(curve.yOnCurve(t)).toInt()
    }

    private fun subStrokesRange(subStrokeCount: Int): Int {
        if (looseness == 1.0) return MAX_SUB_STROKE_COUNT
        val y0 = subStrokeCount * 0.25
        val curve =
            CubicCurve(
                0.0,
                y0,
                0.4,
                1.5 * y0,
                0.75,
                1.5 * (1.5 * y0),
                1.0,
                MAX_SUB_STROKE_COUNT.toDouble(),
            )
        val t = curve.firstSolutionForX(looseness)
        return Math.round(curve.yOnCurve(t)).toInt()
    }

    private fun initCubicCurveScoreTable(
        curve: CubicCurve,
        numSamples: Int,
    ): DoubleArray {
        val x1 = curve.x1
        val x2 = curve.x2
        val xInc = (x2 - x1) / numSamples
        var x = x1
        val table = DoubleArray(numSamples)
        for (i in 0 until numSamples) {
            val t = curve.firstSolutionForX(min(x, x2))
            table[i] = curve.yOnCurve(t)
            x += xInc
        }
        return table
    }

    /**
     * 三次贝塞尔曲线，移植自 cubicCurve2D.js（卡尔达诺公式解 x(t)=x）。对负数开立方
     * 返回 NaN 的语义也与 JS 一致——原实现的曲线参数下该分支不会被走到，守卫测试盯住表值。
     */
    private class CubicCurve(
        val x1: Double,
        private val y1: Double,
        ctrlx1: Double,
        ctrly1: Double,
        ctrlx2: Double,
        ctrly2: Double,
        val x2: Double,
        private val y2: Double,
    ) {
        private val cx = 3.0 * (ctrlx1 - x1)
        private val bx = 3.0 * (ctrlx2 - ctrlx1) - cx
        private val ax = x2 - x1 - bx - cx
        private val cy = 3.0 * (ctrly1 - y1)
        private val by = 3.0 * (ctrly2 - ctrly1) - cy
        private val ay = y2 - y1 - by - cy

        fun yOnCurve(t: Double): Double {
            val tSquared = t * t
            val tCubed = t * tSquared
            return ay * tCubed + by * tSquared + cy * t + y1
        }

        fun firstSolutionForX(x: Double): Double {
            val f = (3.0 * cx / ax - bx * bx / (ax * ax)) / 3.0
            val g = (2.0 * bx * bx * bx / (ax * ax * ax) - 9.0 * bx * cx / (ax * ax) + 27.0 * (x1 - x) / ax) / 27.0
            val h = g * g / 4.0 + f * f * f / 27.0
            val solutions = ArrayList<Double>(3)
            if (h > 0) {
                // 唯一实根
                val u = -g
                val r = u / 2 + sqrt(h)
                val s8 = r.powThird()
                val t8 = u / 2 - sqrt(h)
                val v8 = (-t8).powThird()
                solutions.add((s8 - v8) - bx / (3 * ax))
            } else if (f == 0.0 && g == 0.0 && h == 0.0) {
                solutions.add(-((x1 - x) / ax).powThird())
            } else {
                // 三实根
                val i = sqrt(g * g / 4.0 - h)
                val j = i.powThird()
                val k = acos(-g / (2 * i))
                val l = -j
                val m = cos(k / 3.0)
                val n = sqrt(3.0) * sin(k / 3.0)
                val p = -(bx / (3.0 * ax))
                solutions.add(2.0 * j * cos(k / 3.0) - bx / (3.0 * ax))
                solutions.add(l * (m + n) + p)
                solutions.add(l * (m - n) + p)
            }
            for (solution in solutions) {
                if (solution >= -0.00000001 && solution <= 1.00000001) {
                    if (solution >= 0.0 && solution <= 1.0) return solution
                    if (solution < 0.0) return 0.0
                    return 1.0
                }
            }
            return Double.NaN
        }

        /** 与 JS 的 Math.pow(x, 0.333...) 一致：负底数返回 NaN（不能用 cbrt）。 */
        private fun Double.powThird(): Double = Math.pow(this, 0.333333333333333333333333333)
    }

    companion object {
        const val MAX_STROKE_COUNT = 48
        const val MAX_SUB_STROKE_COUNT = 64
        const val DEFAULT_LOOSENESS = 0.15
        const val AVG_SUBSTROKE_LENGTH = 0.33
        const val SKIP_PENALTY_MULTIPLIER = 1.75
        const val CORRECT_NUM_STROKES_BONUS = 0.1
        const val CORRECT_NUM_STROKES_CAP = 10
        private const val DIRECTION_TABLE_SIZE = 256
        private const val LENGTH_TABLE_SIZE = 129
        private const val POS_TABLE_SIZE = 451
    }
}
