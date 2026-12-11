/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.util.roundedRippleDrawable
import splitties.dimensions.dp

/**
 * 分类筛选条：「全部 | 分类1 | 分类2 | … | ＋」一行横滑 chip。
 * 不用 Material Chip —— IME 的 context 没有 MaterialComponents 主题，会崩。
 * chip 外观跟键盘图标键同一套（candidate 配色 + 12dp 圆角涟漪）。
 */
class ClipboardFilterUi(
    context: Context,
    private val onPick: (String?) -> Unit,
    private val onAdd: () -> Unit,
    private val onManage: (String) -> Unit,
) : HorizontalScrollView(context) {
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), dp(4), dp(6), dp(4))
    }

    private val textColor = ColorManager.getColor("candidate_text_color")
    private val hlTextColor = ColorManager.getColor("hilited_candidate_text_color")
    private val hlBackColor = ColorManager.getColor("hilited_candidate_back_color")

    // 涟漪走键盘图标键同一套：高亮色去掉 alpha 再压半透明黑
    private val rippleColor = hlTextColor and 0x00FFFFFF or 0x22000000

    init {
        isHorizontalScrollBarEnabled = false
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    /**
     * 重建 chip 行。必须显式 [requestLayout]：本视图由 [ClipboardLayout.attachFilterBar] 在
     * 一次布局之后才 addView，光改子视图不会触发重新布局，chip 会被 layout 成 0×0（画不出来）。
     */
    fun refresh(categories: List<String>, selected: String?) {
        row.removeAllViews()
        addChip(context.getString(R.string.keywords_clip_category_all), highlighted = selected == null, onPick = { onPick(null) })
        categories.forEach { name ->
            addChip(name, selected == name, onPick = { onPick(name) }, onLongPress = { onManage(name) })
        }
        addChip("+", highlighted = false, contentDescription = context.getString(R.string.keywords_clip_category_add), onPick = { onAdd() })
        requestLayout()
    }

    private fun addChip(
        label: String,
        highlighted: Boolean,
        contentDescription: String? = null,
        onPick: () -> Unit,
        onLongPress: (() -> Unit)? = null,
    ) {
        val chip = TextView(context).apply {
            text = label
            textSize = 13f
            setTypeface(null, if (highlighted) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (highlighted) hlTextColor else textColor)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = roundedRippleDrawable(
                rippleColor,
                dp(12).toFloat(),
                contentColor = if (highlighted) hlBackColor else 0,
            )
            this.contentDescription = contentDescription ?: label
            setOnClickListener { onPick() }
            onLongPress?.let { handler ->
                setOnLongClickListener {
                    handler()
                    true
                }
            }
        }
        val params = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        params.marginStart = dp(4)
        params.marginEnd = dp(4)
        row.addView(chip, params)
    }
}
