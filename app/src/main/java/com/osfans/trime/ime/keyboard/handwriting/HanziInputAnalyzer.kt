/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 输入笔画 → 子笔画序列的分析器，移植自 HanziLookupJS（gugray/HanziLookupJS，
 * GPL-3.0，源自 Jordan Kiang 的 HanziLookup）的 analyzedCharacter.js。
 *
 * 每条笔画按拐点切成若干子笔画：局部几段的折线长度一旦明显超过首尾直线距离
 * （折角或弧线弯折）即落一个拐点——连笔一笔里拐出来的多个「折」因此天然被切开，
 * 这是它比 zinnia 更耐连笔的根基。每个子笔画编码为方向（0-255）、相对包围盒
 * 对角线的归一化长度（0-255）、包围盒内的归一化中心（0-15 的两个半字节）。
 * mmah 词库（Arphic 字形）就是同一套分析跑出来的，两边同坐标系。
 */
object HanziInputAnalyzer {
    /** 一条子笔画。 */
    data class SubStroke(val direction: Int, val length: Int, val centerX: Int, val centerY: Int)

    /** 分析结果：每条笔画的子笔画列表（笔画内有序），[subStrokeCount] 为总数。 */
    data class AnalyzedCharacter(val strokes: List<List<SubStroke>>, val subStrokeCount: Int)

    private const val MIN_SEGMENT_LENGTH = 12.5
    private const val MAX_LOCAL_LENGTH_RATIO = 1.1
    private const val MAX_RUNNING_LENGTH_RATIO = 1.09

    /**
     * [points] 为 x,y 交替坐标、[strokeLengths] 为每笔点数。调用方须先过
     * [HandwritingStrokes.prepareForRecognition]（256 框、等距重采样），让
     * [MIN_SEGMENT_LENGTH] 的绝对阈值落在设计尺度内，与 ZinniaRecognizer 同一入口形态。
     */
    fun analyze(
        points: IntArray,
        strokeLengths: IntArray,
    ): AnalyzedCharacter {
        if (points.isEmpty() || strokeLengths.isEmpty() || strokeLengths.sum() * 2 != points.size) {
            return AnalyzedCharacter(emptyList(), 0)
        }
        var minX = Double.POSITIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (i in points.indices step 2) {
            val x = points[i].toDouble()
            val y = points[i + 1].toDouble()
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        val strokes = ArrayList<List<SubStroke>>(strokeLengths.size)
        var subStrokeCount = 0
        var offset = 0
        for (count in strokeLengths) {
            val stroke = DoubleArray(count * 2)
            for (p in 0 until count) {
                stroke[p * 2] = points[(offset + p) * 2].toDouble()
                stroke[p * 2 + 1] = points[(offset + p) * 2 + 1].toDouble()
            }
            offset += count
            val subStrokes = buildSubStrokes(stroke, count, minX, minY, maxX, maxY)
            strokes.add(subStrokes)
            subStrokeCount += subStrokes.size
        }
        return AnalyzedCharacter(strokes, subStrokeCount)
    }

    private fun dist(stroke: DoubleArray, a: Int, b: Int): Double {
        val dx = stroke[a * 2] - stroke[b * 2]
        val dy = stroke[a * 2 + 1] - stroke[b * 2 + 1]
        return sqrt(dx * dx + dy * dy)
    }

    private fun pivotIndexes(
        stroke: DoubleArray,
        count: Int,
    ): IntArray {
        val markers = BooleanArray(count)
        markers[0] = true
        var prevPtIx = 0
        var firstPtIx = 0
        var pivotPtIx = 1
        var localLength = dist(stroke, 0, 1)
        var runningLength = localLength
        for (i in 2 until count) {
            val pivotLength = dist(stroke, pivotPtIx, i)
            localLength += pivotLength
            runningLength += pivotLength
            val distFromPrevious = dist(stroke, prevPtIx, i)
            val distFromFirst = dist(stroke, firstPtIx, i)
            if (localLength > MAX_LOCAL_LENGTH_RATIO * distFromPrevious ||
                runningLength > MAX_RUNNING_LENGTH_RATIO * distFromFirst
            ) {
                if (markers[prevPtIx] && dist(stroke, prevPtIx, pivotPtIx) < MIN_SEGMENT_LENGTH) {
                    markers[prevPtIx] = false
                }
                markers[pivotPtIx] = true
                runningLength = pivotLength
                firstPtIx = pivotPtIx
            }
            localLength = pivotLength
            prevPtIx = pivotPtIx
            pivotPtIx = i
        }
        markers[pivotPtIx] = true
        if (markers[prevPtIx] && prevPtIx != 0 && dist(stroke, prevPtIx, pivotPtIx) < MIN_SEGMENT_LENGTH) {
            markers[prevPtIx] = false
        }
        return (0 until count).filter { markers[it] }.toIntArray()
    }

    private fun buildSubStrokes(
        stroke: DoubleArray,
        count: Int,
        minX: Double,
        minY: Double,
        maxX: Double,
        maxY: Double,
    ): List<SubStroke> {
        if (count < 2) {
            // 退化单点笔画：给一条零长子笔画（prepareForRecognition 重采样后不该出现，防御）
            val center = normCenter(stroke[0], stroke[1], stroke[0], stroke[1], minX, minY, maxX, maxY)
            return listOf(SubStroke(0, 0, center[0], center[1]))
        }
        val width = maxX - minX
        val height = maxY - minY
        val normalizer = sqrt(2.0) * max(width, height)
        val result = ArrayList<SubStroke>()
        var prevIx = 0
        for (ix in pivotIndexes(stroke, count)) {
            if (ix == prevIx) continue
            val ax = stroke[prevIx * 2]
            val ay = stroke[prevIx * 2 + 1]
            val bx = stroke[ix * 2]
            val by = stroke[ix * 2 + 1]
            var direction = Math.round((PI - atan2(ay - by, ax - bx)) * 256.0 / PI / 2.0)
            if (direction == 256L) direction = 0
            val length = Math.round(min(dist(stroke, prevIx, ix) / normalizer, 1.0) * 255)
            val center = normCenter(ax, ay, bx, by, minX, minY, maxX, maxY)
            result.add(SubStroke(direction.toInt(), length.toInt(), center[0], center[1]))
            prevIx = ix
        }
        return result
    }

    /** 子笔画中点在包围盒内的归一化坐标（短边方向居中补齐，0-15）。 */
    private fun normCenter(
        ax: Double,
        ay: Double,
        bx: Double,
        by: Double,
        minX: Double,
        minY: Double,
        maxX: Double,
        maxY: Double,
    ): IntArray {
        val width = maxX - minX
        val height = maxY - minY
        val side = max(width, height)
        if (side <= 0.0) return intArrayOf(0, 0)
        var x = (ax + bx) / 2 - minX
        var y = (ay + by) / 2 - minY
        if (width > height) {
            y += (side - height) / 2
        } else {
            x += (side - width) / 2
        }
        return intArrayOf(Math.round(x / side * 15).toInt(), Math.round(y / side * 15).toInt())
    }
}
