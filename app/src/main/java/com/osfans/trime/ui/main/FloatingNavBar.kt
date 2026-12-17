/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.osfans.trime.R
import splitties.dimensions.dp

/**
 * 底部悬浮胶囊导航栏（2026-12-17）。
 *
 * 设计：半透明玻璃底（浅色偏白 / 深色偏暗）+ 一圈细描边 + 顶部高光 + 投影；
 * 4 个等宽标签，选中项有一枚圆角「药丸」指示器从左滑到右（FastOutSlowIn），
 * 同时图标轻微放大、标签加粗。全部用代码构建，避免 XML 里再维护一套尺寸。
 *
 * 指示器宽度固定 = [ITEM_WIDTH_DP]，因此平移量就是 index * itemWidth；
 * 首次布局不播放动画，避免刚进页面时药丸从左上角滑出来。
 */
internal class FloatingNavBar
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : FrameLayout(context, attrs) {
    private val glass = ContextCompat.getColor(context, R.color.keywords_nav_glass)
    private val stroke = ContextCompat.getColor(context, R.color.keywords_nav_stroke)
    private val indicatorColor = ContextCompat.getColor(context, R.color.keywords_nav_indicator)
    private val selectedColor = ContextCompat.getColor(context, R.color.keywords_nav_selected)
    private val unselectedColor = ContextCompat.getColor(context, R.color.keywords_nav_unselected)

    private val itemWidth = dp(ITEM_WIDTH_DP)
    private val indicatorHeight = dp(INDICATOR_HEIGHT_DP)

    private val indicator =
        View(context).apply {
            background =
                GradientDrawable().apply {
                    setColor(indicatorColor)
                    cornerRadius = dp(INDICATOR_RADIUS_DP).toFloat()
                }
            layoutParams =
                LayoutParams(itemWidth, indicatorHeight).apply {
                    gravity = Gravity.CENTER_VERTICAL
                }
            translationX = 0f
        }

    private val strip =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT)
        }

    private val items = mutableListOf<NavItem>()
    private var selectedIndex = -1
    private var firstSelection = true
    private var onClick: ((Int) -> Unit)? = null

    init {
        // LayerDrawable：上层给一道从白到透明的高光，下层是圆角玻璃 + 细描边。
        val highlight =
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(HIGHLIGHT_TOP, Color.TRANSPARENT),
            ).apply { cornerRadius = dp(BAR_RADIUS_DP).toFloat() }
        val body =
            GradientDrawable().apply {
                setColor(glass)
                cornerRadius = dp(BAR_RADIUS_DP).toFloat()
                setStroke(dp(1), stroke)
            }
        background = LayerDrawable(arrayOf(highlight, body))
        ViewCompat.setElevation(this, dp(14).toFloat())
        clipToPadding = false
        addView(indicator)
        addView(strip)
    }

    /** 设置 4 个标签。icons/labels 顺序一一对应。 */
    fun setItems(
        labels: List<Int>,
        icons: List<Int>,
        onClick: (Int) -> Unit,
    ) {
        strip.removeAllViews()
        items.clear()
        this.onClick = onClick
        labels.indices.forEach { index ->
            val view = createItem(labels[index], icons[index], index)
            items += view
            strip.addView(view.root, LayoutParams(itemWidth, LayoutParams.MATCH_PARENT))
        }
    }

    /** 选中第 index 项；第一次直接定位，之后播放滑动动画。 */
    fun select(
        index: Int,
        animate: Boolean = true,
    ) {
        if (index !in items.indices) return
        if (index == selectedIndex && !firstSelection) return
        selectedIndex = index
        items.forEachIndexed { i, item ->
            val active = i == index
            item.icon.setImageResource(item.iconRes)
            item.icon.imageTintList =
                android.content.res.ColorStateList.valueOf(if (active) selectedColor else unselectedColor)
            item.label.setTextColor(if (active) selectedColor else unselectedColor)
            item.label.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            item.icon
                .animate()
                .scaleX(if (active) 1.1f else 1f)
                .scaleY(if (active) 1.1f else 1f)
                .setDuration(if (animate && !firstSelection) 220L else 0L)
                .setInterpolator(EASE)
                .start()
        }
        val target = (index * itemWidth).toFloat()
        if (animate && !firstSelection && isAttachedToWindow) {
            indicator
                .animate()
                .translationX(target)
                .setDuration(320L)
                .setInterpolator(EASE)
                .start()
        } else {
            indicator.animate().cancel()
            indicator.translationX = target
        }
        firstSelection = false
    }

    /** 试打面板弹出时整体下滑淡出，关闭时滑回。 */
    fun setBarVisible(
        visible: Boolean,
        animate: Boolean = true,
    ) {
        if (visible && visibility == VISIBLE && alpha == 1f) return
        if (!visible && visibility == GONE) return
        animate().cancel()
        if (visible) {
            visibility = VISIBLE
            translationY = height.toFloat() + dp(28)
            alpha = 0f
            animate()
                .translationY(0f)
                .alpha(1f)
                // 必须清掉隐藏动画残留的 onAnimationEnd，否则它会在显示动画结束时
                // 再次把本视图设成 GONE——表现为「试打面板关了但导航栏再也不出现」。
                .setListener(null)
                .setDuration(if (animate) 280L else 0L)
                .setInterpolator(EASE)
                .start()
        } else {
            animate()
                .translationY(height.toFloat() + dp(28))
                .alpha(0f)
                .setDuration(if (animate) 220L else 0L)
                .setInterpolator(EASE)
                .setListener(
                    object : AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: Animator) {
                            visibility = GONE
                        }
                    },
                ).start()
        }
    }

    private fun createItem(
        @StringRes labelRes: Int,
        @DrawableRes iconRes: Int,
        index: Int,
    ): NavItem {
        val icon =
            ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
                scaleType = ImageView.ScaleType.FIT_CENTER
                imageTintList = android.content.res.ColorStateList.valueOf(unselectedColor)
            }
        val label =
            TextView(context).apply {
                text = context.getString(labelRes)
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(unselectedColor)
                layoutParams =
                    LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(4)
                    }
            }
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                val a =
                    context.obtainStyledAttributes(
                        null,
                        intArrayOf(android.R.attr.selectableItemBackgroundBorderless),
                        0,
                        0,
                    )
                try {
                    val resId = a.getResourceId(0, 0)
                    if (resId != 0) setBackgroundResource(resId)
                } finally {
                    a.recycle()
                }
                addView(icon)
                addView(label)
                setOnClickListener { onClick?.invoke(index) }
                contentDescription = context.getString(labelRes)
            }
        return NavItem(root, icon, label, iconRes)
    }

    private data class NavItem(
        val root: View,
        val icon: ImageView,
        val label: TextView,
        @DrawableRes val iconRes: Int,
    )

    private companion object {
        /** 等价于 Material 的 fast-out-slow-in，纯平台实现，不引额外依赖。 */
        val EASE = PathInterpolator(0.4f, 0f, 0.2f, 1f)

        const val ITEM_WIDTH_DP = 72
        const val BAR_RADIUS_DP = 30
        const val INDICATOR_HEIGHT_DP = 48
        const val INDICATOR_RADIUS_DP = 24
        const val HIGHLIGHT_TOP = 0x18FFFFFF
    }
}
