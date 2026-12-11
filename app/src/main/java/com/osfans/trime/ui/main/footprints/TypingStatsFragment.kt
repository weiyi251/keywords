/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.footprints

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osfans.trime.R
import com.osfans.trime.data.footprints.InputFootprintEntity
import com.osfans.trime.data.footprints.InputFootprints
import com.osfans.trime.data.footprints.TypingDayEntity
import com.osfans.trime.data.footprints.TypingRange
import com.osfans.trime.data.footprints.TypingSummary
import com.osfans.trime.data.footprints.WEEK_WINDOW_DAYS
import com.osfans.trime.data.footprints.buildTypingSummary
import com.osfans.trime.data.footprints.learningDay
import com.osfans.trime.data.footprints.totalsFor
import com.osfans.trime.data.footprints.typedWordsForRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 统计详情：今天 / 近 7 天 / 本月 / 累计四档，下面是打字数、英文词数与柱状图。
 *
 * 照青简的统计详情（[文档](https://qingjian.app/docs/platforms/android-settings)）：
 * 「顶上切换今天、近 7 天、本月与累计，看这一段的字数与柱状图（今天按小时，其余按天）」。
 *
 * 本项目**没有按小时的记录**：`typing_days` 是按日累加的，存小时要改表结构且
 * 数据量涨 24 倍。所以「今天」这一档显示的是当天合计 + 近 30 天趋势，
 * 不假装有小时分布——那会画出一张全是 0 的图，比没有更糟。
 */
class TypingStatsFragment : Fragment() {
    private val range = MutableStateFlow(TypingRange.TODAY)
    private var latestRecords: List<TypingDayEntity> = emptyList()
    private var latestFootprints: List<InputFootprintEntity> = emptyList()
    private var latestSummary: TypingSummary? = null

    // 视图引用直接持有，不走 findViewById(R.id.*)：
    // 本项目没有 ids.xml，为一个页面单开一份 id 资源不划算。
    private var valueView: TextView? = null
    private var detailView: TextView? = null
    private var barsView: TypingBars? = null
    private var chipRow: ViewGroup? = null
    private var wordsBox: LinearLayout? = null

    override fun onCreateView(
        inflater: android.view.LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = inflater.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()

        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(24))
                setBackgroundColor(ContextCompat.getColor(context, R.color.keywords_page_background))
            }

        // 页内不再重复标题：导航栏（NavigationRoute.TypingStats 的 label）
        // 已经显示「输入统计」，页内再画一遍会上下两行同样的字。
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        chipRow = row
        TypingRange.entries.forEach { item ->
            row.addView(
                RangeChip(context, item) { select(item) },
                LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) },
            )
        }
        root.addView(row, LinearLayout.LayoutParams(-1, -2))

        val value = TextView(context)
        val detail = TextView(context)
        valueView = value
        detailView = detail
        root.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(18), dp(18), dp(16))
                setBackgroundColor(ContextCompat.getColor(context, R.color.keywords_surface))
                addView(
                    value.apply {
                        textSize = 40f
                        setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
                        typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                        includeFontPadding = false
                    },
                )
                addView(
                    detail.apply {
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                        setPadding(0, dp(6), 0, 0)
                    },
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )

        val bars = TypingBars(context)
        barsView = bars
        // 柱图必须给一个确定的宽高：用 wrap_content 时自绘 View 拿不到
        // 父容器的剩余宽度，`width` 会是 0 或极小值，30 根柱子被挤到最右边一根。
        root.addView(
            bars,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(120)).apply { topMargin = dp(18) },
        )
        root.addView(
            TextView(context).apply {
                setText(R.string.typing_stats_chart_caption)
                textSize = 12f
                setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
        )

        // ---- 打过的字词（2026-11-16）：上面是字数趋势，下面是「这段时间具体打了哪些词」 ----
        // 沿用设置页的组标题 + 白卡口径：组标题在卡外、卡片带描边，与全 App 一致。
        root.addView(
            TextView(context).apply {
                setText(R.string.typing_stats_words_title)
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(22) },
        )
        val box =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
                background =
                    android.graphics.drawable.GradientDrawable().apply {
                        setColor(ContextCompat.getColor(context, R.color.keywords_surface))
                        cornerRadius = density * 20
                        setStroke(
                            density.toInt(),
                            ContextCompat.getColor(context, R.color.keywords_card_stroke),
                        )
                    }
            }
        wordsBox = box
        root.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        val scroll =
            ScrollView(context).apply {
                addView(root, FrameLayout.LayoutParams(-1, -2))
            }
        return scroll
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        if (!InputFootprints.isAvailable) return
        val dao = InputFootprints.store.database.typingDayDao()
        val footprintDao = InputFootprints.store.database.inputFootprintDao()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                dao
                    .all()
                    .map { records ->
                        withContext(Dispatchers.Default) {
                            val today = learningDay(System.currentTimeMillis())
                            records to buildTypingSummary(today, records)
                        }
                    }.collect { (records, summary) ->
                        latestRecords = records
                        latestSummary = summary
                        render()
                    }
            }
        }
        // 字词来自「遇见词」表：按最近时间取一批候选，筛选/排序交给纯函数 typedWordsForRange。
        // 两张表分开 collect：字数来自 typing_days（每个上屏都记），词来自 input_footprints
        // （只记命中译词的词），数据源和门禁都不同，合一条流会把两者搅在一起。
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                footprintDao.recent(FOOTPRINT_SAMPLE_SIZE).collect { footprints ->
                    latestFootprints = footprints
                    renderWords()
                }
            }
        }
    }

    private fun select(value: TypingRange) {
        if (range.value == value) return
        range.value = value
        render()
        renderWords()
    }

    private fun render() {
        val summary = latestSummary ?: return
        val today = learningDay(System.currentTimeMillis())
        val (hanzi, words) = summary.totalsFor(range.value, today, latestRecords)
        valueView?.text = hanzi.toString()
        detailView?.text = getString(R.string.typing_stats_words_detail, words)
        // 柱图固定画近 30 天：它是「趋势」，不随上面的区间切换而变，
        // 否则切到「今天」时图会退化成一根柱子，看不出趋势。
        val values =
            when (range.value) {
                TypingRange.TOTAL -> latestRecords.sortedBy { it.day }.takeLast(30).map { it.hanzi }
                else -> summary.days
            }
        barsView?.setValues(values)
        chipRow?.let { refreshChips(it) }
        renderWords()
    }

    /**
     * 把所选区间打过的字词刷进白卡。词来自 `input_footprints` 的最近一批候选，
     * 用 [typedWordsForRange] 按当前区间筛选排序；空区间给一行提示，不留空卡。
     */
    private fun renderWords() {
        val box = wordsBox ?: return
        val context = box.context
        val density = context.resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        box.removeAllViews()
        val today = learningDay(System.currentTimeMillis())
        val words = typedWordsForRange(latestFootprints, range.value, today)
        if (words.isEmpty()) {
            box.addView(
                TextView(context).apply {
                    setText(R.string.typing_stats_words_empty)
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                },
            )
            return
        }
        words.forEachIndexed { index, word ->
            if (index > 0) {
                box.addView(
                    View(context).apply { setBackgroundColor(ContextCompat.getColor(context, R.color.keywords_divider)) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply {
                        marginStart = dp(12)
                        marginEnd = dp(12)
                    },
                )
            }
            box.addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    minimumHeight = dp(44)
                    addView(
                        TextView(context).apply {
                            text = word.text
                            textSize = 15f
                            setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                        LinearLayout.LayoutParams(0, -2, 1f),
                    )
                    addView(
                        TextView(context).apply {
                            text = context.getString(R.string.typing_stats_word_count, word.count)
                            textSize = 13f
                            setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                        },
                        LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(10) },
                    )
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        }
    }

    private fun refreshChips(parent: ViewGroup) {
        for (i in 0 until parent.childCount) {
            val child = parent.getChildAt(i)
            if (child is RangeChip) child.setSelectedRange(range.value)
            if (child is ViewGroup) refreshChips(child)
        }
    }

    private companion object {
        /** 「遇见词」表只取最近一批候选：字词展示不需要全表，且这张表按 RECENT_LIMIT 清理。 */
        const val FOOTPRINT_SAMPLE_SIZE = 200
    }
}

/** 区间按钮。选中态用底色 + 文字色双信号，单靠底色在深色主题下太弱。 */
private class RangeChip(
    context: android.content.Context,
    private val value: TypingRange,
    private val onPick: () -> Unit,
) : TextView(context) {
    init {
        gravity = Gravity.CENTER
        textSize = 14f
        setText(
            when (value) {
                TypingRange.TODAY -> R.string.typing_stats_range_today
                TypingRange.WEEK -> R.string.typing_stats_range_week
                TypingRange.MONTH -> R.string.typing_stats_range_month
                TypingRange.TOTAL -> R.string.typing_stats_range_total
            },
        )
        setOnClickListener { onPick() }
        setSelectedRange(value)
    }

    fun setSelectedRange(current: TypingRange) {
        val active = current == value
        setTextColor(
            ContextCompat.getColor(context, if (active) R.color.keywords_cocoa else R.color.keywords_cocoa_secondary),
        )
        background =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = context.resources.displayMetrics.density * 19
                setColor(
                    ContextCompat.getColor(
                        context,
                        if (active) R.color.keywords_surface else android.R.color.transparent,
                    ),
                )
                if (active) {
                    setStroke(
                        context.resources.displayMetrics.density.toInt(),
                        ContextCompat.getColor(context, R.color.keywords_card_stroke),
                    )
                }
            }
    }
}

/** 近 30 天柱状图。空数据时画一条底线，表示「有图但这段时间没数据」。 */
private class TypingBars(
    context: android.content.Context,
) : View(context) {
    private var values: List<Int> = emptyList()
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val accent = ContextCompat.getColor(context, R.color.keywords_honey)
    private val density = context.resources.displayMetrics.density

    fun setValues(values: List<Int>) {
        this.values = values
        invalidate()
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 首帧可能先把数据送到、后拿到宽度（自绘 View 在 LinearLayout 里
        // 测量顺序不保证）。宽度一到就重画，否则 30 根柱按 width=0 算，
        // 全挤在最右边看起来只有一根。
        invalidate()
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty() || width <= 0) return
        val gap = 3f * density
        val barWidth = ((width - gap * (values.size - 1)) / values.size).coerceAtLeast(1f)
        val peak = values.maxOrNull() ?: 0
        paint.color = accent
        if (peak <= 0) {
            // 全 0 时只画一条底线，不画 30 根等高的空柱（那看起来像数据坏了）
            canvas.drawRect(0f, height - 2f, width.toFloat(), height.toFloat(), paint.apply { alpha = 60 })
            return
        }
        values.forEachIndexed { index, value ->
            val ratio = value.toFloat() / peak
            val barHeight = (height * ratio).coerceAtLeast(if (value > 0) 3f else 0f)
            val left = index * (barWidth + gap)
            canvas.drawRect(left, height - barHeight, left + barWidth, height.toFloat(), paint)
        }
    }
}
