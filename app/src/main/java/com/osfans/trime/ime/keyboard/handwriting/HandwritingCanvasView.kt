/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View

/**
 * 手写画布：采集笔画并实时重绘墨迹。
 *
 * 路径只含通过去抖的采样点（[HandwritingStrokes.extendStroke] 返回 true 才
 * lineTo），保证看到的线与送识别的笔画一致；单击产生的孤立点画成实心圆点。
 */
class HandwritingCanvasView(context: Context) : View(context) {
    private val strokes = HandwritingStrokes()
    private val finishedPaths = ArrayList<Path>()
    private val dotPoints = ArrayList<Pair<Float, Float>>()
    private var currentPath: Path? = null

    var inkColor: Int = Color.BLACK
        set(value) {
            field = value
            inkPaint.color = value
            dotPaint.color = value
            invalidate()
        }

    var inkWidthPx: Float = DEFAULT_INK_WIDTH_PX
        set(value) {
            field = value
            inkPaint.strokeWidth = value
            invalidate()
        }

    var canvasColor: Int = Color.WHITE
        set(value) {
            field = value
            invalidate()
        }

    /**
     * 是否画手写参考格（2026-10-27 对照搜狗手写画板）。
     *
     * 搜狗的画板铺一层淡格：给出「字该写多大」的尺度，也让空白画布不至于像没内容。
     * 全屏书写时不画——那时画板必须完全透明以露出应用界面，压网格会挡内容
     * （见 [com.osfans.trime.ime.keyboard.handwriting.HandwritingWindow.notifyFullscreenState]）。
     */
    var showGuideGrid: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    /** 参考格颜色；透明度由 [GRID_ALPHA] 统一控制，只取调用方颜色的 RGB。 */
    var guideColor: Int = Color.LTGRAY
        set(value) {
            field = value
            gridPaint.color = (value and 0x00FFFFFF) or (GRID_ALPHA shl 24)
            invalidate()
        }

    /**
     * 笔画缓冲的修订号：每加一笔/撤一笔/清屏都自增。
     *
     * 「预识别」与「提交」两阶段共用同一次识别结果靠它判定：修订号没变说明笔画没动，
     * 提交阶段直接复用预识别的候选，不必再跑一遍引擎（那正是「卡卡的」的一半来源）。
     */
    var strokeRevision: Int = 0
        private set

    /** 抬笔（含被父级抢走时的 CANCEL）后回调，窗口据此启动停顿提交计时。 */
    var onStrokeFinished: (() -> Unit)? = null

    /** 落笔回调：停顿提交计时内再写字时，窗口据此撤销待执行的识别（笔画继续累积）。 */
    var onStrokeStarted: (() -> Unit)? = null

    /**
     * 双击回调：全屏书写时控制条整条隐藏，靠这个手势退出全屏。
     *
     * 用双击而不是单击/长按：单击会与「写字」冲突（点一下就是想画点），
     * 长按在手写里也容易被当成慢速起笔。
     */
    var onDoubleTap: (() -> Unit)? = null

    /** 双击已被消费（那一下不算写字）：窗口据此撤销待执行的识别计时。 */
    var onDoubleTapConsumed: (() -> Unit)? = null

    private val inkPaint =
        Paint().apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            isAntiAlias = true
        }

    /** 参考格画笔画。 */
    private val gridPaint =
        Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f
            isAntiAlias = true
        }

    /** 起笔位置与时间：判定「这一下是点还是笔画」用。 */
    private var strokeStartAt = 0L
    private var strokeStartX = 0f
    private var strokeStartY = 0f

    /** 上一次「点一下」的时间与位置，用于双击判定。 */
    private var lastTapAt = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f
    private val dotPaint =
        Paint().apply {
            style = Paint.Style.FILL
            isAntiAlias = true
        }

    val hasInk: Boolean
        get() = !strokes.isEmpty

    /** 拍平当前笔画，供 [ZinniaRecognizer.classify] 使用。 */
    fun recognitionInput(): Pair<IntArray, IntArray> = strokes.toPoints() to strokes.toStrokeLengths()

    fun clearInk() {
        strokes.clear()
        finishedPaths.clear()
        dotPoints.clear()
        currentPath = null
        strokeRevision += 1
        invalidate()
    }

    /**
     * 识别提交时换新笔画缓冲（不清屏幕墨迹——墨迹由 [clearInk] 在提交前后清）。
     * 与 [clearInk] 分开是为了让「缓冲换新」这个时序由窗口显式控制：
     * 提交瞬间换新，用户接下来写的笔画绝不可能混进刚提交的这次识别。
     */
    fun resetStrokeBuffer() {
        strokes.clear()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(canvasColor)
        if (showGuideGrid) drawGuideGrid(canvas)
        // 占位 Path 不画：它的存在只是为了让 finishedPaths 与笔画序号对齐。
        finishedPaths.forEach { if (it !== DOT_PLACEHOLDER) canvas.drawPath(it, inkPaint) }
        currentPath?.let { canvas.drawPath(it, inkPaint) }
        dotPoints.forEach { (x, y) ->
            canvas.drawCircle(x, y, inkWidthPx.coerceAtLeast(MIN_DOT_RADIUS_PX) * DOT_RADIUS_FACTOR, dotPaint)
        }
    }

    /**
     * 画参考格：一个居中的正方形（田字格外框 + 十字中线）。
     *
     * 只用「正方形 + 十字」而不是满屏网格：手写是单字模式，字落在中宫才认得准
     * （[HandwritingStrokes.prepareForRecognition] 会按包围盒归一化，但用户仍需要一个
     * 「字该写多大、写哪」的视觉锚点）。搜狗用的也是同样的淡格思路。
     */
    private fun drawGuideGrid(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val side = minOf(w, h) * GRID_SIDE_RATIO
        val left = (w - side) / 2f
        val top = (h - side) / 2f
        canvas.drawRect(left, top, left + side, top + side, gridPaint)
        canvas.drawLine(left + side / 2f, top, left + side / 2f, top + side, gridPaint)
        canvas.drawLine(left, top + side / 2f, left + side, top + side / 2f, gridPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                strokeStartAt = event.eventTime
                strokeStartX = event.x
                strokeStartY = event.y
                // 「落笔即上屏」：必须在笔画进缓冲之前回调，否则两个字会并进同一次识别。
                onStrokeStarted?.invoke()
                strokes.startStroke(event.x.toInt(), event.y.toInt())
                currentPath =
                    Path().apply {
                        moveTo(event.x, event.y)
                    }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                val path = currentPath ?: return true
                for (history in 0 until event.historySize) {
                    appendPoint(event.getHistoricalX(history), event.getHistoricalY(history), path)
                }
                appendPoint(event.x, event.y, path)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasTap = isTapGesture(event) && event.actionMasked == MotionEvent.ACTION_UP
                finishStroke()
                invalidate()
                if (wasTap && consumeDoubleTap(event)) {
                    // 双击已被识别成「退出全屏」：这一下不算写字，撤掉刚采进去的那一笔。
                    // 撤的是**墨迹与笔画缓冲两处**，否则退出全屏后画布上会留一个孤点。
                    undoLastStroke()
                    invalidate()
                    // 由窗口决定要不要撤掉待执行的识别（画布不持有窗口的 Handler）。
                    onDoubleTapConsumed?.invoke()
                } else {
                    onStrokeFinished?.invoke()
                }
            }
            else -> return false
        }
        return true
    }

    /**
     * 这一次抬手是不是「点一下」（而不是画了一笔）：位移小、时长短。
     *
     * 手写里真正的笔画几乎不可能在一瞬间原地起落，所以这个判据不会误伤写字。
     */
    private fun isTapGesture(event: MotionEvent): Boolean {
        val dx = event.x - strokeStartX
        val dy = event.y - strokeStartY
        val moved = dx * dx + dy * dy
        val limit = TAP_SLOP_PX * TAP_SLOP_PX
        return moved <= limit && event.eventTime - strokeStartAt <= TAP_TIMEOUT_MS
    }

    /**
     * 双击判定：上一次「点一下」在 [DOUBLE_TAP_TIMEOUT_MS] 内且位置接近，就算双击。
     *
     * 不用 `GestureDetector`：它要求整条触摸序列交给它，而本视图要同时采集笔画，
     * 两边抢事件会丢笔画。这里只在上层加一层「这次是不是第二下」的判断。
     */
    private fun consumeDoubleTap(event: MotionEvent): Boolean {
        val now = event.eventTime
        val dx = event.x - lastTapX
        val dy = event.y - lastTapY
        val close = dx * dx + dy * dy <= TAP_SLOP_PX * TAP_SLOP_PX
        val quick = now - lastTapAt <= DOUBLE_TAP_TIMEOUT_MS
        if (close && quick && lastTapAt > 0) {
            lastTapAt = 0
            onDoubleTap?.invoke()
            return true
        }
        lastTapAt = now
        lastTapX = event.x
        lastTapY = event.y
        return false
    }

    private fun appendPoint(
        x: Float,
        y: Float,
        path: Path,
    ) {
        if (strokes.extendStroke(x.toInt(), y.toInt())) {
            path.lineTo(x, y)
        }
    }

    private fun finishStroke() {
        val path = currentPath ?: return
        strokes.endStroke()
        strokeRevision += 1
        if (strokes.toStrokeLengths().lastOrNull() == 1) {
            // 孤立点（单击）：画成圆点，线段画出来不可见。
            // 点笔同时占一个 finishedPaths 槽位（放占位 Path），这样
            // finishedPaths 的下标与笔画序号一一对应，撤销时不必猜。
            strokes.toPoints().let { dotPoints.add(it[0].toFloat() to it[1].toFloat()) }
            finishedPaths.add(DOT_PLACEHOLDER)
        } else {
            finishedPaths.add(path)
        }
        currentPath = null
    }

    /**
     * 撤掉刚收笔的那一笔的墨迹；与 [HandwritingStrokes.clearLastStroke] 配套使用。
     *
     * 两者必须一起撤：只撤缓冲会在画布上留一个孤点，只撤墨迹则下一次识别多一个点笔的噪声。
     */
    private fun undoLastStroke() {
        if (!strokes.clearLastStroke()) return
        strokeRevision += 1
        if (finishedPaths.isEmpty()) return
        val last = finishedPaths.removeAt(finishedPaths.lastIndex)
        // 点笔在 finishedPaths 里放的是 DOT_PLACEHOLDER，真正的圆点在 dotPoints。
        if (last === DOT_PLACEHOLDER && dotPoints.isNotEmpty()) dotPoints.removeAt(dotPoints.lastIndex)
    }

    companion object {
        const val DEFAULT_INK_WIDTH_PX = 8f
        private const val MIN_DOT_RADIUS_PX = 4f
        private const val DOT_RADIUS_FACTOR = 0.75f

        /** 参考格边长占短边的比例：留出边距，字写在中宫才看得清四周。 */
        private const val GRID_SIDE_RATIO = 0.72f

        /** 参考格透明度（0-255）。压得很淡，只是提示，不能盖过墨迹。 */
        private const val GRID_ALPHA = 40

        /** 「点一下」的位移上限（像素）：手写笔画几乎不会在原地起落。 */
        private const val TAP_SLOP_PX = 24

        /** 「点一下」的时长上限（毫秒）。 */
        private const val TAP_TIMEOUT_MS = 250L

        /** 双击的最大间隔（毫秒），与系统双击超时同量级。 */
        private const val DOUBLE_TAP_TIMEOUT_MS = 350L

        /** 点笔在 [finishedPaths] 里的占位 Path：只为占住下标，从不参与绘制。 */
        private val DOT_PLACEHOLDER = Path()
    }
}
