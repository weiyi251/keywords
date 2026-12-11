/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.osfans.trime.R
import kotlin.math.min

/**
 * 全色取色弹窗：色相条 + 饱和度/明度方块，任意一个颜色都点得到。
 *
 * 2026-11-15 换用项目统一弹窗骨架 [AppDialog]：系统 AlertDialog 的直角白底与纯文字按钮
 * 跟应用内任何一页都不是一个语言（用户反馈「弹窗与整体 ui 设计不符」）。
 * 现在弹窗外壳是 20dp 圆角卡 + 胶囊按钮，色场本身没动——它已经是对的。
 *
 * 只出 RGB，不带 alpha：不透明度已经由「玻璃材质」「按键」那几根滑杆管着，取色器再塞一个
 * 透明度就变成同一个属性两处说了算。
 * 拖动只更新预览，按「确定」才写回，免得拖动过程中背景图被反复重烤。
 */
object ColorFieldDialog {
    fun build(
        context: Context,
        current: Int,
        titleRes: Int,
        onPick: (Int) -> Unit,
    ): AlertDialog {
        val density = context.resources.displayMetrics.density
        fun dp(value: Float) = (value * density).toInt()

        val preview = View(context)
        val hexText = TextView(context).apply {
            textSize = 15f
            setTextColor(context.getColor(R.color.keywords_cocoa))
        }

        fun showColor(argb: Int) {
            preview.background =
                android.graphics.drawable.GradientDrawable().apply {
                    setColor(argb)
                    cornerRadius = dp(8f).toFloat()
                    setStroke(dp(1f), context.getColor(R.color.keywords_card_stroke))
                }
            hexText.text = "#%06X".format(argb and 0x00FFFFFF)
        }

        val field =
            ColorFieldView(context).apply {
                setColor(current)
                onColorChanged = ::showColor
            }
        showColor(field.color)

        val previewRow =
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    preview,
                    LinearLayout.LayoutParams(dp(32f), dp(32f)),
                )
                addView(
                    hexText,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = dp(12f)
                    },
                )
            }

        return AppDialog.build(context, context.getString(titleRes)) { dialog ->
            // dialog.content 是 FrameLayout：直接往里 add 两个视图会**叠在一起**
            // （装机截图里色阶方块压在预览色块上、方块顶到标题行）。
            // 必须先套一个竖向 LinearLayout，再往里加。
            val body =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
            body.addView(
                field,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            body.addView(
                previewRow,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    topMargin = dp(14f)
                },
            )
            dialog.content.addView(
                body,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            dialog.onClose()
            dialog.onPositive { onPick(field.color) }
        }
    }
}

private const val DEFAULT_HUE = 210f
private const val MAX_FIELD_DP = 220f
private const val GAP_DP = 14f
private const val HUE_BAR_DP = 26f
private const val RADIUS_DP = 6f

private val HUE_STOPS =
    intArrayOf(
        0xFFFF0000.toInt(),
        0xFFFFFF00.toInt(),
        0xFF00FF00.toInt(),
        0xFF00FFFF.toInt(),
        0xFF0000FF.toInt(),
        0xFFFF00FF.toInt(),
        0xFFFF0000.toInt(),
    )

/** 方块内触点 → (饱和度, 明度)：左上角是纯白，右上角最饱和，往下变暗。越界夹在边缘。 */
internal fun satValueAt(
    x: Float,
    y: Float,
    size: Float,
): FloatArray {
    if (size <= 0f) return floatArrayOf(0f, 1f)
    return floatArrayOf((x / size).coerceIn(0f, 1f), 1f - (y / size).coerceIn(0f, 1f))
}

/** 色相条触点 → 角度：0 与 360 都是红，两端各自夹住不外溢。 */
internal fun hueAt(
    x: Float,
    width: Float,
): Float = if (width <= 0f) 0f else (x / width).coerceIn(0f, 1f) * 360f

/**
 * 色相条与 s-v 方块画在同一个 View 里：两块共用一份 hsv，省掉一次跨视图同步，
 * 也保证拖动时它们不可能对不上。
 */
private class ColorFieldView(context: Context) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f * density
        }
    private val rect = RectF()
    private val hsv = FloatArray(3)
    private var fieldSize = 0f
    private var hueTop = 0f
    private var hue = DEFAULT_HUE
    private var sat = 1f
    private var value = 1f

    var onColorChanged: ((Int) -> Unit)? = null

    val color: Int
        get() {
            hsv[0] = hue
            hsv[1] = sat
            hsv[2] = value
            return Color.HSVToColor(hsv)
        }

    fun setColor(argb: Int) {
        Color.colorToHSV(argb, hsv)
        hue = hsv[0]
        sat = hsv[1]
        value = hsv[2]
        invalidate()
    }

    override fun onMeasure(
        widthMeasureSpec: Int,
        heightMeasureSpec: Int,
    ) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        fieldSize = min(width.toFloat(), MAX_FIELD_DP * density)
        hueTop = fieldSize + GAP_DP * density
        setMeasuredDimension(width, (hueTop + HUE_BAR_DP * density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val size = fieldSize
        if (size <= 0f) return
        val left = (width - size) / 2f
        val radius = RADIUS_DP * density
        val pure = Color.HSVToColor(floatArrayOf(hue, 1f, 1f))

        rect.set(left, hueTop, left + size, hueTop + HUE_BAR_DP * density)
        paint.shader = LinearGradient(rect.left, 0f, rect.right, 0f, HUE_STOPS, null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null

        rect.set(left, 0f, left + size, size)
        paint.shader = LinearGradient(rect.left, 0f, rect.right, 0f, intArrayOf(Color.WHITE, pure), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom, intArrayOf(Color.TRANSPARENT, Color.BLACK), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.shader = null
        // 方块左上角是纯白渐变，在白色卡片上没有边界，看着像「没画居中」。
        // 描一圈浅边把四至定住，任何时候都读得出方块的准确范围。
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = density
        paint.color = androidx.core.content.ContextCompat.getColor(context, R.color.keywords_swatch_stroke)
        canvas.drawRoundRect(rect, radius, radius, paint)
        paint.style = Paint.Style.FILL

        // 游标颜色跟底色反着走，深底用白圈、浅底用黑圈，任何位置都看得见
        markerPaint.color = if (value < 0.5f) Color.WHITE else Color.BLACK
        canvas.drawCircle(rect.left + sat * size, rect.top + (1f - value) * size, 7f * density, markerPaint)
        markerPaint.color = pure
        canvas.drawCircle(left + hue / 360f * size, hueTop + HUE_BAR_DP * density / 2f, 9f * density, markerPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val size = fieldSize
        if (size <= 0f) return false
        if (event.actionMasked != MotionEvent.ACTION_DOWN && event.actionMasked != MotionEvent.ACTION_MOVE) return false
        when {
            event.y <= size -> satValueAt(event.x - (width - size) / 2f, event.y, size).let {
                sat = it[0]
                value = it[1]
            }
            event.y >= hueTop -> hue = hueAt(event.x - (width - size) / 2f, size)
            else -> return true // 方块与色相条之间的空隙不接，避免误拖
        }
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidate()
        onColorChanged?.invoke(color)
        return true
    }
}
