/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 一次手写的笔画缓冲，纯逻辑、可单测。
 *
 * DOWN 调 [startStroke] 起新笔，MOVE 沿途调 [extendStroke]（小于
 * [minPointDistance] 的抖动点被丢弃，返回值告诉画布该点是否真的被记录，
 * 画布据此同步路径），UP 调 [endStroke] 收笔。识别在抬笔后进行，
 * [toPoints] / [toStrokeLengths] 拍平成 zinnia JNI 的入参布局：
 * x,y 交替的坐标数组 + 每笔画的点数。
 */
class HandwritingStrokes(
    private val minPointDistance: Float = DEFAULT_MIN_POINT_DISTANCE,
) {
    private class Point(
        val x: Int,
        val y: Int,
    )

    private val finished = ArrayList<List<Point>>()
    private var current: ArrayList<Point>? = null

    /** 已收笔的笔画数（进行中的不计入）。 */
    val strokeCount: Int
        get() = finished.size

    /** 是否完全没有可识别的内容。 */
    val isEmpty: Boolean
        get() = finished.isEmpty() && current.isNullOrEmpty()

    fun startStroke(
        x: Int,
        y: Int,
    ) {
        current = ArrayList<Point>().apply { add(Point(x, y)) }
    }

    fun extendStroke(
        x: Int,
        y: Int,
    ): Boolean {
        val stroke = current ?: run {
            startStroke(x, y)
            return true
        }
        val last = stroke.last()
        val dx = (x - last.x).toFloat()
        val dy = (y - last.y).toFloat()
        if (dx * dx + dy * dy < minPointDistance * minPointDistance) return false
        stroke.add(Point(x, y))
        return true
    }

    fun endStroke() {
        current?.let { finished.add(it) }
        current = null
    }

    fun clear() {
        finished.clear()
        current = null
    }

    /**
     * 撤掉最近收笔的那一笔；返回是否真的撤掉了。
     *
     * 只有「双击退出全屏」用到：那一下的触摸序列已经按写字采集进缓冲了，
     * 不撤掉就会在退出全屏后留下一个孤立点笔，让下一次识别多出一个点的噪声。
     */
    fun clearLastStroke(): Boolean {
        if (finished.isEmpty()) return false
        finished.removeAt(finished.lastIndex)
        return true
    }

    fun toStrokeLengths(): IntArray = snapshot().map { it.size }.toIntArray()

    fun toPoints(): IntArray {
        val snapshot = snapshot()
        val points = IntArray(snapshot.sumOf { it.size } * 2)
        var index = 0
        snapshot.forEach { stroke ->
            stroke.forEach { point ->
                points[index++] = point.x
                points[index++] = point.y
            }
        }
        return points
    }

    private fun snapshot(): List<List<Point>> = if (current == null) finished else finished + listOf(current as List<Point>)

    companion object {
        const val DEFAULT_MIN_POINT_DISTANCE = 3f

        // ---- ShortStraw 常量，与 shortstraw.js 对齐 ----

        /** 等距重采样间隔 = 笔画包围盒对角线 / 此值。 */
        private const val DIAGONAL_INTERVAL = 40

        /** straw 取前后各几个点。 */
        private const val STRAW_WINDOW = 3

        /** 拐点判定阈值 = straw 中位数 × 此系数。 */
        private const val MEDIAN_THRESHOLD = 0.95

        /** 直线判定：端点距 / 路径长 > 此系数。 */
        private const val LINE_THRESHOLD = 0.95

        /** 分割结果笔画数上限，超过视为不可信（用户不是在写单字）。 */
        private const val MAX_SEGMENTED_STROKES = 12

        /** 笔顺重排的笔画数上限。 */
        private const val MAX_ORDERING_STROKES = 8

        /**
         * 把原始笔画整理成 zinnia 模型期望的输入形态，返回 (坐标数组, 每笔画点数)。
         *
         * ① 包围盒归一化：训练数据（tomoe）里字撑满整个坐标框，直接传画布坐标会因
         *    写得偏/写得小/写得窄而与训练分布错配——这是「识别不准」的主因。这里把
         *    全部笔画的包围盒缩放平移到 [side]×[side] 中央（短边贴满、长边居中留白，
         *    长宽各自独立缩放，字被强制拉成方形正是训练样本的形态）；放大倍数封顶
         *    [maxUpscale]，防止单独写一个点笔时被拉成整框长线。
         * ② 平滑：手指采样自带抖动，三点滑动平均一次，避免 zinnia 的顶点检测在噪声上起角。
         * ③ 等距重采样：按 [resampleSpacing] 折算每笔点数（钳在 [minPointsPerStroke] 与
         *    [maxPointsPerStroke] 之间），首尾点精确保留——zinnia 的 move 特征用每笔首尾节点。
         */
        fun prepareForRecognition(
            points: IntArray,
            strokeLengths: IntArray,
            side: Int = 256,
            margin: Int = 12,
            maxUpscale: Float = 2f,
            resampleSpacing: Double = 8.0,
            minPointsPerStroke: Int = 4,
            maxPointsPerStroke: Int = 40,
        ): Pair<IntArray, IntArray> {
            if (points.size < 2 || strokeLengths.isEmpty() || strokeLengths.sum() * 2 != points.size) {
                return points to strokeLengths
            }
            val usable = side - margin * 2
            if (usable <= 0) return points to strokeLengths

            var minX = Int.MAX_VALUE
            var minY = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var maxY = Int.MIN_VALUE
            for (i in points.indices step 2) {
                minX = minOf(minX, points[i])
                maxX = maxOf(maxX, points[i])
                minY = minOf(minY, points[i + 1])
                maxY = maxOf(maxY, points[i + 1])
            }
            val centerX = (minX + maxX) / 2.0
            val centerY = (minY + maxY) / 2.0
            val extentX = (maxX - minX).coerceAtLeast(0)
            val extentY = (maxY - minY).coerceAtLeast(0)
            val cap = maxUpscale.toDouble()
            val scaleX = if (extentX == 0) 0.0 else minOf(usable.toDouble() / extentX, cap)
            val scaleY = if (extentY == 0) 0.0 else minOf(usable.toDouble() / extentY, cap)
            val mid = side / 2.0

            var offset = 0
            val mappedStrokes = ArrayList<List<DoubleArray>>(strokeLengths.size)
            val outLengths = IntArray(strokeLengths.size)
            for (stroke in strokeLengths.indices) {
                val count = strokeLengths[stroke]
                val mapped = ArrayList<DoubleArray>(count)
                for (p in 0 until count) {
                    val index = (offset + p) * 2
                    val x = if (scaleX == 0.0) mid else mid + (points[index] - centerX) * scaleX
                    val y = if (scaleY == 0.0) mid else mid + (points[index + 1] - centerY) * scaleY
                    mapped.add(doubleArrayOf(x, y))
                }
                offset += count
                val resampled = resample(smooth(mapped), resampleSpacing, minPointsPerStroke, maxPointsPerStroke)
                mappedStrokes.add(resampled)
                outLengths[stroke] = resampled.size
            }

            val out = IntArray(mappedStrokes.sumOf { it.size } * 2)
            var outIndex = 0
            mappedStrokes.forEach { stroke ->
                stroke.forEach { point ->
                    out[outIndex++] = point[0].roundToInt()
                    out[outIndex++] = point[1].roundToInt()
                }
            }
            return out to outLengths
        }

        /**
         * ShortStraw 连笔分割（Wolin et al. 2010，qml-handwriting 的 js/shortstraw.js 同款）：
         * 连笔时用户一笔连写多画，zinnia 按「抬笔次数 = 笔画数」建模，直接喂会对不上。
         * 这里对每条抬笔路径等距重采样后按 straw 距离（前后 [STRAW_WINDOW] 点间距）找
         * 转折点，把一条路径切成多条虚拟笔画再送识别。
         *
         * 返回 null 表示不适用或没切出内容（笔画太短 / 没找到转折 / 结果超出
         * [MAX_SEGMENTED_STROKES]），调用方退回原始抬笔划分。分割在正常书写时会误切
         * 「折」笔（竖折折钩被切成三段），所以调用方必须把原始划分与分割结果当作两个
         * 变体都分类、按最高分合并，让两种书写方式各自胜出。
         */
        fun splitConnected(
            points: IntArray,
            strokeLengths: IntArray,
        ): Pair<IntArray, IntArray>? {
            if (points.size < 2 || strokeLengths.isEmpty() || strokeLengths.sum() * 2 != points.size) {
                return null
            }
            var offset = 0
            val segments = ArrayList<List<DoubleArray>>(strokeLengths.size)
            var split = false
            for (stroke in strokeLengths.indices) {
                val count = strokeLengths[stroke]
                val path = ArrayList<DoubleArray>(count)
                for (p in 0 until count) {
                    val index = (offset + p) * 2
                    path.add(doubleArrayOf(points[index].toDouble(), points[index + 1].toDouble()))
                }
                offset += count
                val corners = shortStrawCorners(path)
                if (corners == null || corners.second.size < 3) {
                    segments.add(path)
                } else {
                    split = true
                    val (resampled, indices) = corners
                    for (i in 0 until indices.size - 1) {
                        segments.add(resampled.subList(indices[i], indices[i + 1] + 1))
                    }
                }
            }
            if (!split || segments.size > MAX_SEGMENTED_STROKES) return null
            val out = IntArray(segments.sumOf { it.size } * 2)
            val outLengths = IntArray(segments.size)
            var outIndex = 0
            segments.forEachIndexed { stroke, segment ->
                outLengths[stroke] = segment.size
                segment.forEach { point ->
                    out[outIndex++] = point[0].roundToInt()
                    out[outIndex++] = point[1].roundToInt()
                }
            }
            return out to outLengths
        }

        /**
         * 返回（等距重采样后的路径, 拐点下标列表，含首尾）；找不到拐点返回 null。
         * 拐点下标以重采样后的路径为准，切分也必须切重采样路径。
         * 常量与 shortstraw.js 对齐：等距间隔 = 包围盒对角线 / [DIAGONAL_INTERVAL]，
         * straw 窗口 [STRAW_WINDOW]，阈值 = straw 中位数 × [MEDIAN_THRESHOLD]，
         * 直线判定 = 端点距 / 路径长 > [LINE_THRESHOLD]。
         */
        private fun shortStrawCorners(path: List<DoubleArray>): Pair<List<DoubleArray>, List<Int>>? {
            if (path.size < 8) return null
            var minX = Double.MAX_VALUE
            var minY = Double.MAX_VALUE
            var maxX = -Double.MAX_VALUE
            var maxY = -Double.MAX_VALUE
            path.forEach { p ->
                minX = minOf(minX, p[0])
                maxX = maxOf(maxX, p[0])
                minY = minOf(minY, p[1])
                maxY = maxOf(maxY, p[1])
            }
            val spacing = mathDist(doubleArrayOf(minX, minY), doubleArrayOf(maxX, maxY)) / DIAGONAL_INTERVAL
            if (spacing <= 0.0) return null
            val resampled = resampleEquidistant(path, spacing) ?: return null
            if (resampled.size < 8) return null
            val straws = DoubleArray(resampled.size) { Double.MAX_VALUE }
            for (i in STRAW_WINDOW until resampled.size - STRAW_WINDOW) {
                straws[i] = mathDist(resampled[i - STRAW_WINDOW], resampled[i + STRAW_WINDOW])
            }
            val inner = straws.filter { it < Double.MAX_VALUE }
            if (inner.size < 3) return null
            val threshold = median(inner) * MEDIAN_THRESHOLD

            val corners = mutableListOf(0)
            var i = STRAW_WINDOW
            while (i < resampled.size - STRAW_WINDOW) {
                if (straws[i] < threshold) {
                    var runEnd = i
                    while (runEnd < resampled.size - STRAW_WINDOW && straws[runEnd] < threshold) runEnd += 1
                    var minIndex = i
                    for (j in i until runEnd) {
                        if (straws[j] < straws[minIndex]) minIndex = j
                    }
                    if (minIndex != corners.last()) corners.add(minIndex)
                    i = runEnd
                } else {
                    i += 1
                }
            }
            corners.add(resampled.size - 1)

            // 细化：相邻拐点之间不是直线（端点距/路径长 ≤ LINE_THRESHOLD）且段够长时，
            // 在中段 straw 最小处补一个拐点；迭代到不再新增为止。
            var changed = true
            var rounds = 0
            while (changed && rounds < 5) {
                changed = false
                rounds += 1
                var k = 0
                while (k < corners.size - 1) {
                    val a = corners[k]
                    val b = corners[k + 1]
                    if (b - a >= 8 && !isStraight(resampled, a, b)) {
                        val quarter = (b - a) / 4
                        var best = -1
                        var bestStraw = Double.MAX_VALUE
                        for (j in (a + quarter)..(b - quarter)) {
                            if (straws[j] < bestStraw) {
                                bestStraw = straws[j]
                                best = j
                            }
                        }
                        if (best in (a + 1) until b) {
                            corners.add(k + 1, best)
                            changed = true
                        }
                    }
                    k += 1
                }
            }
            // 收尾：跨过该拐点的前后两拐点连线是直线的属冗余（之字形折线的拐点
            // 两侧各自都是直线但跨线不是，不能按「两侧直线」判，否则全被误删）。
            var k = 1
            while (k < corners.size - 1) {
                if (isStraight(resampled, corners[k - 1], corners[k + 1])) {
                    corners.removeAt(k)
                } else {
                    k += 1
                }
            }
            return resampled to corners
        }

        private fun isStraight(path: List<DoubleArray>, a: Int, b: Int): Boolean {
            var pathLength = 0.0
            for (i in a until b) pathLength += mathDist(path[i], path[i + 1])
            if (pathLength <= 0.0) return true
            return mathDist(path[a], path[b]) / pathLength > LINE_THRESHOLD
        }

        /** 沿路径每 [spacing] 距离取一点；首尾点保留，路径过短时返回 null。 */
        private fun resampleEquidistant(path: List<DoubleArray>, spacing: Double): List<DoubleArray>? {
            if (path.size < 2 || spacing <= 0.0) return null
            val out = mutableListOf(path.first())
            var accumulated = 0.0
            var i = 0
            while (i < path.size - 1) {
                val from = out.last()
                val to = path[i + 1]
                val remaining = spacing - accumulated
                val d = mathDist(from, to)
                if (d >= remaining) {
                    val t = remaining / d
                    out.add(doubleArrayOf(from[0] + (to[0] - from[0]) * t, from[1] + (to[1] - from[1]) * t))
                    accumulated = 0.0
                    if (mathDist(out.last(), to) < spacing) {
                        i += 1
                    }
                } else {
                    accumulated += d
                    i += 1
                }
            }
            out.add(path.last())
            return out
        }

        private fun mathDist(a: DoubleArray, b: DoubleArray): Double {
            val dx = a[0] - b[0]
            val dy = a[1] - b[1]
            return sqrt(dx * dx + dy * dy)
        }

        private fun median(values: List<Double>): Double {
            val sorted = values.sorted()
            val mid = sorted.size / 2
            return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
        }

        /** 按笔画下标排列 [order] 重排并重新拍平（窗口侧的笔顺变体用）。 */
        fun permuteStrokes(
            points: IntArray,
            strokeLengths: IntArray,
            order: IntArray,
        ): Pair<IntArray, IntArray> {
            if (order.size != strokeLengths.size || strokeLengths.sum() * 2 != points.size) {
                return points to strokeLengths
            }
            val slices = ArrayList<IntArray>(strokeLengths.size)
            var offset = 0
            for (count in strokeLengths) {
                slices.add(points.copyOfRange(offset * 2, (offset + count) * 2))
                offset += count
            }
            val out = IntArray(points.size)
            val outLengths = IntArray(strokeLengths.size)
            var outIndex = 0
            order.forEachIndexed { newStroke, source ->
                val slice = slices[source]
                slice.copyInto(out, outIndex)
                outIndex += slice.size
                outLengths[newStroke] = slice.size / 2
            }
            return out to outLengths
        }

        /**
         * 笔顺重排集合：恒等序 + 相邻交换 + 跳一位交换。tomoe 训练数据里部分部件的笔顺
         * 约定与规范笔顺不同（「与」部竖折折钩先写，写/与/马全家中招），用户按规范笔顺
         * 写会被排到几百名开外；重排后每序各分类一次、按最高分合并，把这类错位救回来。
         * 超过 [maxStrokes] 笔不再重排（单字模式很少写这么多，排列数也会失控）。
         */
        fun strokeOrderings(
            strokeCount: Int,
            maxStrokes: Int = MAX_ORDERING_STROKES,
        ): List<IntArray> {
            val identity = IntArray(strokeCount) { it }
            if (strokeCount < 2 || strokeCount > maxStrokes) return listOf(identity)
            val orders = mutableListOf(identity)
            for (i in 0 until strokeCount - 1) {
                val order = identity.copyOf()
                order[i] = order[i + 1].also { order[i + 1] = order[i] }
                orders.add(order)
            }
            if (strokeCount >= 3) {
                for (i in 0 until strokeCount - 2) {
                    val order = identity.copyOf()
                    order[i] = order[i + 2].also { order[i + 2] = order[i] }
                    orders.add(order)
                }
            }
            return orders
        }

        /** 三点滑动平均：首尾点不动，中间点取前后三点均值。 */
        private fun smooth(stroke: List<DoubleArray>): List<DoubleArray> {
            if (stroke.size < 3) return stroke
            val out = ArrayList<DoubleArray>(stroke.size)
            out.add(stroke.first())
            for (i in 1 until stroke.size - 1) {
                val prev = stroke[i - 1]
                val cur = stroke[i]
                val next = stroke[i + 1]
                out.add(doubleArrayOf((prev[0] + cur[0] + next[0]) / 3.0, (prev[1] + cur[1] + next[1]) / 3.0))
            }
            out.add(stroke.last())
            return out
        }

        /** 沿折线等距取 [target] 个点；首尾点精确保留。折线总长过短时原样返回。 */
        private fun resample(
            stroke: List<DoubleArray>,
            spacing: Double,
            minPoints: Int,
            maxPoints: Int,
        ): List<DoubleArray> {
            if (stroke.size < 2) return stroke
            val lengths = DoubleArray(stroke.size - 1)
            var total = 0.0
            for (i in lengths.indices) {
                val dx = stroke[i + 1][0] - stroke[i][0]
                val dy = stroke[i + 1][1] - stroke[i][1]
                lengths[i] = sqrt(dx * dx + dy * dy)
                total += lengths[i]
            }
            if (total <= 0.0) return listOf(stroke.first(), stroke.last())
            val count = (total / spacing).roundToInt().coerceIn(minPoints, maxPoints)
            val out = ArrayList<DoubleArray>(count)
            var segment = 0
            var consumed = 0.0
            out.add(stroke.first())
            for (k in 1 until count - 1) {
                val target = total * k / (count - 1)
                while (segment < lengths.size - 1 && consumed + lengths[segment] < target) {
                    consumed += lengths[segment]
                    segment += 1
                }
                val span = lengths[segment]
                val t = if (span <= 0.0) 0.0 else (target - consumed) / span
                val from = stroke[segment]
                val to = stroke[segment + 1]
                out.add(doubleArrayOf(from[0] + (to[0] - from[0]) * t, from[1] + (to[1] - from[1]) * t))
            }
            out.add(stroke.last())
            return out
        }
    }
}
