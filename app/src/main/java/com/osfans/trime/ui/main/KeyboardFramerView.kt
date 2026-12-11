/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.CustomAppearance
import com.osfans.trime.data.theme.CustomAppearance.Framing
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 自定义主题键盘的真实缩略预览：静止时画的就是键盘会显示的那张处理成品（裁切+模糊+暗化已烤进去），
 * 上面叠真实 QWERTY 键位（键色/字色走同一套配色叠加）。
 * 单指拖动移动画面，双指捏合缩放，双击复位——手势期间退回用原图按取景实时画
 * （成品要等抬手重跑模糊才有），松手后外层重新解成品图，预览回到与键盘一致。
 */
class KeyboardFramerView
@JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    /** 原图（降采样到预览量级）。为 null 时只能展示成品图，手势不可用。 */
    var image: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    /** 处理成品（files/custom_keyboard_bg.png），静止时画的它——与键盘上那张完全一致。 */
    var processed: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    var framing = Framing()
        set(value) {
            field = clamped(value)
            invalidate()
        }

    /** 抬手时回调一次，参数是最终取景。 */
    var onChanged: ((Framing) -> Unit)? = null

    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint()
    private val keyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val src = Rect()
    private val dst = Rect()
    private val keyRadius by lazy { 3f * resources.displayMetrics.density }
    private val maxHeightPx by lazy { 200f * resources.displayMetrics.density }
    private val touchSlop by lazy { ViewConfiguration.get(context).scaledTouchSlop }
    private var interacting = false
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f
    private var dragged = 0f
    private var lastTapAt = 0L

    /** 预览块按键盘比例定高，但封顶，否则设置页其余参数全被挤出屏幕。 */
    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val height = min(available / CustomAppearance.FRAMING_ASPECT, maxHeightPx).roundToInt()
        setMeasuredDimension((height * CustomAppearance.FRAMING_ASPECT).roundToInt(), height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        dst.set(0, 0, width, height)
        val bitmap = image
        val frost = processed
        when {
            // 手势期间用原图按取景实时画，松手后外层重新解成品图，预览回到与键盘一致
            (interacting || frost == null) && bitmap != null -> drawFramedOriginal(canvas, bitmap)
            frost != null -> canvas.drawBitmap(frost, null, dst, bitmapPaint)
            else -> {
                fillPaint.color = CustomAppearance.colorInt(CustomAppearance.frostPanelColor())
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)
            }
        }
        drawKeys(canvas)
    }

    /** 手势反馈：原图按取景框裁着画，再叠暗化——与键盘处理链的顺序一致。 */
    private fun drawFramedOriginal(
        canvas: Canvas,
        bitmap: Bitmap,
    ) {
        val rect = rectOf(framing)
        src.set(
            (rect.left * bitmap.width).roundToInt(),
            (rect.top * bitmap.height).roundToInt(),
            (rect.right * bitmap.width).roundToInt(),
            (rect.bottom * bitmap.height).roundToInt(),
        )
        canvas.drawBitmap(bitmap, src, dst, bitmapPaint)
        val dim = CustomAppearance.dimPercent()
        if (dim > 0) {
            fillPaint.color = CustomAppearance.colorInt(CustomAppearance.withAlpha("0x000000", dim))
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (image == null) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                interacting = true
                lastX = event.x
                lastY = event.y
                lastSpan = 0f
                dragged = 0f
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                lastSpan = spanOf(event)
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                lastSpan = 0f
                // 剩下一根手指的坐标要重新对齐，否则松手后会突然跳一下
                val keep = if (event.actionIndex == 0) 1 else 0
                if (event.pointerCount > 1) {
                    lastX = event.getX(keep)
                    lastY = event.getY(keep)
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2) {
                    val span = spanOf(event)
                    if (lastSpan > 0f && span > 0f) {
                        framing = framing.copy(zoom = framing.zoom * span / lastSpan)
                    }
                    lastSpan = span
                } else {
                    val rect = rectOf(framing)
                    dragged += hypot(lastX - event.x, lastY - event.y)
                    framing =
                        framing.copy(
                            centerX = framing.centerX + (lastX - event.x) * rect.width / width,
                            centerY = framing.centerY + (lastY - event.y) * rect.height / height,
                        )
                    lastX = event.x
                    lastY = event.y
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                interacting = false
                invalidate()
                val now = SystemClock.uptimeMillis()
                val doubled = dragged < touchSlop && now - lastTapAt < DOUBLE_TAP_MS
                lastTapAt = if (doubled) 0L else now
                if (doubled) framing = Framing()
                if (doubled || dragged >= touchSlop) onChanged?.invoke(framing)
                return true
            }
            else -> return false
        }
    }

    private fun spanOf(event: MotionEvent): Float = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    /** [value] 在这张图上的取景框。框由传进来的值算，不能读 [framing]——赋值时 field 还是旧值。 */
    private fun rectOf(value: Framing): CustomAppearance.FramingRect {
        val bitmap = requireNotNull(image)
        return CustomAppearance.framingRect(
            bitmap.width.toFloat() / bitmap.height,
            CustomAppearance.FRAMING_ASPECT,
            value,
        )
    }

    /** 中心夹回图内：贴边继续拖不该留下「看不见的余量」，松手再拖回来会先空一段。 */
    private fun clamped(value: Framing): Framing {
        val bitmap = image ?: return value
        return CustomAppearance.clampFraming(bitmap.width.toFloat() / bitmap.height, value)
    }

    /** 真实键位缩略：候选栏一条 + QWERTY 四行，键色与字色走键盘同一套配色叠加，所见即所得。 */
    private fun drawKeys(canvas: Canvas) {
        fillPaint.color = CustomAppearance.colorInt(CustomAppearance.frostKeyColor())
        keyTextPaint.color = ColorManager.getColor("key_text_color")
        val barHeight = height * BAR_RATIO
        canvas.drawRoundRect(
            GAP * width,
            GAP * height,
            width - GAP * width,
            barHeight,
            keyRadius,
            keyRadius,
            fillPaint,
        )
        val areaTop = barHeight + GAP * height
        val rowGap = GAP * height
        val rowH = (height - areaTop - rowGap * 5) / 4
        if (rowH <= 0f) return
        drawRow(canvas, areaTop + 0 * (rowH + rowGap), areaTop + 0 * (rowH + rowGap) + rowH, List(10) { 1f }, ROW_TOP)
        drawRow(canvas, areaTop + 1 * (rowH + rowGap), areaTop + 1 * (rowH + rowGap) + rowH, ROW_HOME_WEIGHTS, ROW_HOME)
        drawRow(canvas, areaTop + 2 * (rowH + rowGap), areaTop + 2 * (rowH + rowGap) + rowH, ROW_SHIFT_WEIGHTS, ROW_SHIFT)
        drawRow(canvas, areaTop + 3 * (rowH + rowGap), areaTop + 3 * (rowH + rowGap) + rowH, ROW_BOTTOM_WEIGHTS, ROW_BOTTOM)
    }

    /** 按相对宽度画一行键：weights 之和决定每键宽，labels 为空的格子只画键帽不写字。 */
    private fun drawRow(
        canvas: Canvas,
        top: Float,
        bottom: Float,
        weights: List<Float>,
        labels: List<String>,
    ) {
        val edge = GAP * width
        val gap = GAP * width
        val unit = (width - edge * 2 - gap * (weights.size - 1)) / weights.sum()
        keyTextPaint.textSize = (bottom - top) * 0.34f
        var x = edge
        for ((index, weight) in weights.withIndex()) {
            val keyWidth = unit * weight
            canvas.drawRoundRect(x, top, x + keyWidth, bottom, keyRadius, keyRadius, fillPaint)
            labels.getOrNull(index)?.takeIf { it.isNotEmpty() }?.let { label ->
                val textWidth = keyTextPaint.measureText(label)
                val baseline = (top + bottom) / 2 - (keyTextPaint.ascent() + keyTextPaint.descent()) / 2
                canvas.drawText(label, x + (keyWidth - textWidth) / 2, baseline, keyTextPaint)
            }
            x += keyWidth + gap
        }
    }

    private companion object {
        /** 双击判定的时间窗；不用 GestureDetector，这里只要「两下很快」这一条。 */
        const val DOUBLE_TAP_MS = 300L

        const val BAR_RATIO = 0.16f

        const val GAP = 0.012f

        private val ROW_TOP = "QWERTYUIOP".map(Char::toString)
        private val ROW_HOME_WEIGHTS = listOf(0.5f) + List(9) { 1f } + listOf(0.5f)
        private val ROW_HOME = "ASDFGHJKL".map(Char::toString)
        private val ROW_SHIFT_WEIGHTS = listOf(1.5f) + List(7) { 1f } + listOf(1.5f)
        private val ROW_SHIFT = listOf("⇧") + "ZXCVBNM".map(Char::toString) + listOf("⌫")
        private val ROW_BOTTOM_WEIGHTS = listOf(1f, 1f, 1f, 4f, 1f, 1.3f, 1.5f)
        private val ROW_BOTTOM = listOf("符", "123", "，", "", "。", "中", "⌫")
    }
}
