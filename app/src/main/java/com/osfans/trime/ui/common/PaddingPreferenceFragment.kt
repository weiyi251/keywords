/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import com.osfans.trime.R
import com.osfans.trime.util.applyNavBarInsetsBottomPadding

/**
 * A fragment template that apply navigation bar window insets bottom padding
 *
 * Taken from fcitx5-android project.
 * Source: https://github.com/fcitx5-android/fcitx5-android/blob/dedfc18/app/src/main/java/org/fcitx/fcitx5/android/ui/common/PaddingPreferenceFragment.kt
 *
 * 2026-11-15 起还负责把偏好列表画成**一卡一组**（与手搭的输入设置页同一套视觉）：
 * 同组连续多行合成一张白卡，组与组之间留白断开，组内行间画 1dp 分隔线。
 */
abstract class PaddingPreferenceFragment : PreferenceFragmentCompat() {
    /**
     * 每一行是否独立成卡（2026-11-15）。
     *
     * 默认 false：连续同组的多行合成一张卡，组间留白断开——这是「设置项」该有的样子。
     * 设置首页（`AllSettingsFragment`）覆写为 true：那 7 行是**平级的导航入口**，
     * 不是同一组设置项，加组标题反而多一层没意义的信息，各自独立成卡更清楚。
     */
    protected open val separateEveryRow: Boolean = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ) = super.onCreateView(inflater, container, savedInstanceState).apply {
        listView.applyNavBarInsetsBottomPadding()
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        // androidx 会给偏好列表挂默认分隔线，卡片式行距里会露出横线；这里全部摘掉，
        // 换成下面按分组关系自己画的线。
        while (listView.itemDecorationCount > 0) {
            listView.removeItemDecorationAt(0)
        }
        listView.addItemDecoration(GroupedCardDecoration())
        installGroupedCardStyling()
    }

    /**
     * 把「连续同组的多行」画成一张卡。
     *
     * 偏好框架是一行一个 item，没法像手搭布局那样把多行塞进同一个容器，所以按行在组内的
     * 位置改**圆角与行距**：组首行上圆、组末行下圆、中间行全直；组内行距 0，组间 14dp。
     * 视觉上就是「一张卡里若干行、组与组之间断开」。
     *
     * 判据只有一条：**相邻两行之间没有 PreferenceCategory 标题**就算同一组。
     * 复用的行不走 attach，所以滚动停下时统一重刷，避免圆角粘连上一行的位置。
     */
    private fun installGroupedCardStyling() {
        val adapter = listView.adapter as? PreferenceGroupAdapter ?: return
        listView.addOnChildAttachStateChangeListener(
            object : RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(child: View) = applyGroupedCard(adapter, child)

                override fun onChildViewDetachedFromWindow(child: View) = Unit
            },
        )
        listView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrollStateChanged(
                    recyclerView: RecyclerView,
                    newState: Int,
                ) {
                    if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                        refreshAllRows(adapter, recyclerView)
                    }
                }
            },
        )
        listView.post { refreshAllRows(adapter, listView) }
    }

    private fun refreshAllRows(
        adapter: PreferenceGroupAdapter,
        recyclerView: RecyclerView,
    ) {
        for (index in 0 until recyclerView.childCount) {
            applyGroupedCard(adapter, recyclerView.getChildAt(index))
        }
        recyclerView.invalidate()
    }

    private fun applyGroupedCard(
        adapter: PreferenceGroupAdapter,
        row: View,
    ) {
        val position = listView.getChildAdapterPosition(row)
        if (position == RecyclerView.NO_POSITION) return
        val preference = adapter.getItemOrNull(position)
        // 分组标题不是卡片：只清背景与纵向间距，**保留 XML 里的左右缩进**——
        // 早先把 marginStart 一起清零，标题就贴到了屏幕最左边（2026-11-15 装机发现）。
        if (preference is PreferenceCategory) {
            row.background = null
            (row.layoutParams as? ViewGroup.MarginLayoutParams)?.let {
                it.topMargin = 0
                it.bottomMargin = 0
                row.layoutParams = it
            }
            return
        }
        val first = isGroupStart(adapter, position)
        val last = isGroupEnd(adapter, position)
        row.background = groupedCardBackground(first, last)
        val params = row.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val gap = resources.getDimensionPixelSize(R.dimen.keywords_preference_row_gap)
        val side = resources.getDimensionPixelSize(R.dimen.keywords_preference_row_side_margin)
        params.marginStart = side
        params.marginEnd = side
        // 间距只由 topMargin 一处提供，避免「上一行 bottomMargin + 这一行 topMargin」
        // 叠成两倍（首页每行独立成卡时实测 28.2dp，用户反馈「间距有点太大」）。
        if (separateEveryRow) {
            // 每行独立成卡：行与行之间都要 gap，第一行贴着标题栏不用加
            params.topMargin = if (position == 0) 0 else gap
        } else {
            // 同组合成一张卡：只在组首行（上一行是分组标题或列表开头）补 gap
            val previous = adapter.getItemOrNull(position - 1)
            params.topMargin = if (first && (previous == null || previous is PreferenceCategory)) gap else 0
        }
        // 末行不再补下边距：列表底部的留白由 PaddingPreferenceFragment 的
        // applyNavBarInsetsBottomPadding 与 RecyclerView 自身 padding 负责。
        params.bottomMargin = 0
        row.layoutParams = params
    }

    /** 当前位置是否是一组的起始行（上一行不存在、或上一行是分组标题）。 */
    private fun isGroupStart(
        adapter: PreferenceGroupAdapter,
        position: Int,
    ): Boolean {
        // 每行独立成卡时，行行都是首行
        if (separateEveryRow) return true
        return adapter.getItemOrNull(position - 1)?.let { it !is PreferenceCategory } != true
    }

    /** 当前位置是否是一组的结束行（下一行不存在、或下一行是分组标题）。 */
    private fun isGroupEnd(
        adapter: PreferenceGroupAdapter,
        position: Int,
    ): Boolean {
        if (separateEveryRow) return true
        return adapter.getItemOrNull(position + 1)?.let { it !is PreferenceCategory } != true
    }

    private fun PreferenceGroupAdapter.getItemOrNull(position: Int): Preference? =
        if (position < 0 || position >= itemCount) null else getItem(position)

    private fun groupedCardBackground(
        first: Boolean,
        last: Boolean,
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(requireContext().getColor(R.color.keywords_surface))
        val radius = resources.getDimension(R.dimen.keywords_preference_card_radius)
        when {
            first && last -> cornerRadius = radius
            first -> cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
            last -> cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)
            else -> cornerRadius = 0f
        }
    }

    /** 组内相邻行之间画 1dp 分隔线；分组标题与组末行下面不画。 */
    private inner class GroupedCardDecoration : RecyclerView.ItemDecoration() {
        private val lineHeight = resources.displayMetrics.density
        private val inset = resources.getDimensionPixelSize(R.dimen.keywords_preference_row_divider_inset)
        private val adapter: PreferenceGroupAdapter?
            get() = listView.adapter as? PreferenceGroupAdapter

        override fun onDrawOver(
            canvas: Canvas,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val adapter = adapter ?: return
            val drawable = requireContext().getDrawable(R.drawable.keywords_preference_row_divider) ?: return
            drawable.setBounds(0, 0, 0, lineHeight.toInt().coerceAtLeast(1))
            for (index in 0 until parent.childCount) {
                val row = parent.getChildAt(index)
                val position = parent.getChildAdapterPosition(row)
                if (position == RecyclerView.NO_POSITION) continue
                val preference = adapter.getItemOrNull(position) ?: continue
                if (preference is PreferenceCategory) continue
                // 组末行下面不画
                if (isGroupEnd(adapter, position)) continue
                val bottom = row.bottom
                drawable.setBounds(row.left + inset, bottom - lineHeight.toInt(), row.right - inset, bottom)
                drawable.draw(canvas)
            }
            drawGroupBorders(canvas, parent, adapter)
        }

        /**
         * 给每一组画整圈外框（2026-11-15 加描边）。
         *
         * 为什么在这里画而不是画在行背景上：`GradientDrawable` 的描边只能整圈设，
         * 直接给每行描边会让一张卡里横着好几条线。按「组」为单位画一圈就没有这个问题，
         * 也不用 LayerDrawable 盖边那种绕法。
         *
         * 为什么需要描边：浅色主题下页面底 #ECECF0 与卡片 #FFFFFF 只差 1.18:1，
         * 纯靠明度差分不出轮廓，用户反馈「浅色模式小组卡片看不清」。
         */
        private fun drawGroupBorders(
            canvas: Canvas,
            parent: RecyclerView,
            adapter: PreferenceGroupAdapter,
        ) {
            // 每行独立成卡时，每行四周都要描边（它不是"一组里的行"，没有相邻行可借边）。
            // 此时走按行描边的分支，避免「只画组外框」把中间行的左右边漏掉。
            val paint = android.graphics.Paint().apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = resources.getDimensionPixelSize(R.dimen.keywords_preference_card_stroke).toFloat()
                color = requireContext().getColor(R.color.keywords_card_stroke)
                isAntiAlias = true
            }
            val radius = resources.getDimension(R.dimen.keywords_preference_card_radius)
            if (separateEveryRow) {
                for (index in 0 until parent.childCount) {
                    val row = parent.getChildAt(index)
                    val position = parent.getChildAdapterPosition(row)
                    if (position == RecyclerView.NO_POSITION) continue
                    val preference = adapter.getItemOrNull(position) ?: continue
                    if (preference is PreferenceCategory) continue
                    val rect = android.graphics.RectF(
                        row.left + paint.strokeWidth / 2,
                        row.top + paint.strokeWidth / 2,
                        row.right - paint.strokeWidth / 2,
                        row.bottom - paint.strokeWidth / 2,
                    )
                    canvas.drawRoundRect(rect, radius, radius, paint)
                }
                return
            }
            var index = 0
            while (index < parent.childCount) {
                val row = parent.getChildAt(index)
                val position = parent.getChildAdapterPosition(row)
                if (position == RecyclerView.NO_POSITION) {
                    index++
                    continue
                }
                val preference = adapter.getItemOrNull(position)
                if (preference == null || preference is PreferenceCategory) {
                    index++
                    continue
                }
                if (!isGroupStart(adapter, position)) {
                    // 只从组首行开始画，一次画完整组
                    index++
                    continue
                }
                // 找组末行
                var endIndex = index
                while (endIndex + 1 < parent.childCount) {
                    val nextRow = parent.getChildAt(endIndex + 1)
                    val nextPosition = parent.getChildAdapterPosition(nextRow)
                    if (nextPosition == RecyclerView.NO_POSITION) break
                    val nextPreference = adapter.getItemOrNull(nextPosition) ?: break
                    if (nextPreference is PreferenceCategory) break
                    endIndex++
                }
                val lastRow = parent.getChildAt(endIndex)
                val rect = android.graphics.RectF(
                    row.left + paint.strokeWidth / 2,
                    row.top + paint.strokeWidth / 2,
                    lastRow.right - paint.strokeWidth / 2,
                    lastRow.bottom - paint.strokeWidth / 2,
                )
                canvas.drawRoundRect(rect, radius, radius, paint)
                index = endIndex + 1
            }
        }
    }
}
