/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ui.main

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.navigation.fragment.findNavController
import com.osfans.trime.R
import com.osfans.trime.data.footprints.InputFootprints
import com.osfans.trime.data.footprints.buildTypingSummary
import com.osfans.trime.data.footprints.TypingSummary
import com.osfans.trime.data.footprints.learningDay
import com.osfans.trime.data.theme.CustomAppearance
import com.osfans.trime.ui.main.footprints.WordbookActivity
import com.osfans.trime.util.InputMethodUtils
import com.osfans.trime.util.navigateWithAnim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.dimensions.dp
import kotlin.math.roundToInt

/**
 * 首页（2026-12-18 iOS 极简优化）。
 *
 * 布局顺序：大标题 + 输入法状态胶囊 → 今日统计卡 → 页内试打卡 → 单词本/主题双列卡 → 快捷入口。
 * 去掉右上角重复设置入口与与底栏重复的「我的单词」入口，统一收紧为 0.5dp 细描边与 16dp 圆角，
 * 配色维持纯黑白灰 + iOS 蓝单强调。
 */
class KeyWordsHomeFragment : Fragment() {
    private var focusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        state: Bundle?,
    ): View = KeyWordsHomeView(
        requireContext(),
        navigate = { findNavController().navigateWithAnim(it) },
        wordbook = { startActivity(Intent(requireContext(), WordbookActivity::class.java)) },
    ).apply {
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        val home = view as? KeyWordsHomeView ?: return
        home.refreshImeStatus()
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) home.refreshImeStatus()
        }
        focusListener = listener
        home.viewTreeObserver.addOnWindowFocusChangeListener(listener)

        if (!InputFootprints.isAvailable) return
        // 首页统计改成「打字量」：数据源是 typing_days，不再是 word_review_days。
        // 后者只记背词（且要求命中译词），拿它显示「今天打了多少字」会严重偏小。
        val days = InputFootprints.store.database.typingDayDao().all()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                days
                    .map { records ->
                        withContext(Dispatchers.Default) {
                            buildTypingSummary(learningDay(System.currentTimeMillis()), records)
                        }
                    }.collect { summary -> home.showStats(summary) }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        (view as? KeyWordsHomeView)?.refreshImeStatus()
    }

    override fun onDestroyView() {
        focusListener?.let { listener ->
            view?.viewTreeObserver?.takeIf { it.isAlive }?.removeOnWindowFocusChangeListener(listener)
        }
        focusListener = null
        super.onDestroyView()
    }
}

/** 首页视图：iOS 极简排版（标题状态、今日统计、页内试打、功能双卡、快捷入口）。 */
internal class KeyWordsHomeView(
    context: Context,
    navigate: (NavigationRoute) -> Unit,
    wordbook: () -> Unit,
) : ScrollView(context) {
    private val ink = color(R.color.keywords_cocoa)
    private val secondary = color(R.color.keywords_cocoa_secondary)
    private val surface = color(R.color.keywords_surface)
    private val accent = color(R.color.keywords_honey)
    private val hairlineStrokePx = (0.5f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
    private fun color(id: Int) = ContextCompat.getColor(context, id)

    private val imeStatusPill = ImeStatusPill(context)

    /** 今日统计卡里的可变部分，收到数据后由 [showStats] 填。 */
    private val statsCard = HomeStatsCard(context) { navigate(NavigationRoute.TypingStats) }
    private val tryField = TryInputField(context)

    /** 16dp 圆角 + 0.5dp 细描边，对齐设置页苹果极简卡片质感。 */
    private fun card(radius: Int = 16): GradientDrawable = GradientDrawable().apply {
        setColor(surface)
        cornerRadius = dp(radius).toFloat()
        setStroke(hairlineStrokePx, color(R.color.keywords_card_stroke))
    }

    private fun rounded(fill: Int, radius: Int = 16, stroke: Int? = null, strokeWidthPx: Int = hairlineStrokePx) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(radius).toFloat()
            stroke?.let { setStroke(strokeWidthPx, it) }
        }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun text(res: Int, size: Float = 16f, bold: Boolean = false, textColor: Int = ink) = TextView(context).apply {
        setText(res)
        textSize = size
        setTextColor(textColor)
        typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
        includeFontPadding = false
    }

    private fun clickable(view: View, action: () -> Unit) {
        view.isClickable = true
        view.isFocusable = true
        view.setOnClickListener { action() }
    }

    init {
        isFillViewport = true
        clipToPadding = false
        isVerticalScrollBarEnabled = false
        setBackgroundColor(color(R.color.keywords_page_background))
        val content = column().apply { setPadding(dp(20), dp(14), dp(20), dp(24)) }
        addView(content, ViewGroup.LayoutParams(-1, -2))

        // ---- 顶部大标题 + 精简输入法状态胶囊（去掉右上角设置按钮） ----
        val heading = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), 0, dp(2))
        }
        heading.addView(
            text(R.string.app_name_release, 30f, true).apply {
                letterSpacing = -0.02f
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        heading.addView(imeStatusPill, LinearLayout.LayoutParams(-2, -2))
        content.addView(heading)

        // ---- 今日统计卡：大字今日打字 + 近 30 天柱状图 ----
        content.addView(
            statsCard,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )

        // ---- 页内试打框：紧凑卡片 + 右上角按需出现的清空按钮 ----
        val clearTry = text(R.string.home_try_clear, 13f, textColor = accent).apply {
            visibility = GONE
            setPadding(dp(8), dp(2), 0, dp(2))
            clickable(this) { tryField.text?.clear() }
        }
        tryField.doAfterTextChanged { editable ->
            clearTry.visibility = if (editable.isNullOrEmpty()) GONE else VISIBLE
        }
        content.addView(
            column().apply {
                background = card()
                setPadding(dp(16), dp(12), dp(16), dp(14))
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(
                            text(R.string.home_try_inline, 14f, true),
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        addView(clearTry)
                    },
                )
                addView(
                    tryField,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) },
        )

        // ---- 双列功能卡片：单词本（独立入口） + 主题外观（高频视觉定制） ----
        val bento = LinearLayout(context)
        fun featureCard(
            title: Int,
            subtitle: Int,
            icon: Int,
            badgeFill: Int,
            iconTint: Int,
            action: () -> Unit,
        ): View = column().apply {
            background = card()
            setPadding(dp(16), dp(14), dp(14), dp(14))
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(
                        ImageView(context).apply {
                            setImageResource(icon)
                            imageTintList = ColorStateList.valueOf(iconTint)
                            background = rounded(badgeFill, 10)
                            setPadding(dp(8), dp(8), dp(8), dp(8))
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        LinearLayout.LayoutParams(dp(36), dp(36)),
                    )
                    addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
                    addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_keywords_chevron_right_24)
                            imageTintList = ColorStateList.valueOf(secondary)
                            alpha = 0.55f
                        },
                        LinearLayout.LayoutParams(dp(16), dp(16)),
                    )
                },
            )
            addView(
                text(title, 15f, true),
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) },
            )
            addView(
                text(subtitle, 12f, textColor = secondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) },
            )
            contentDescription = context.getString(title)
            clickable(this, action)
        }

        bento.addView(
            featureCard(
                title = R.string.home_wordbook,
                subtitle = R.string.home_wordbook_summary,
                icon = R.drawable.ic_baseline_star_24,
                badgeFill = ColorUtils.setAlphaComponent(accent, 0x1A),
                iconTint = accent,
                action = wordbook,
            ),
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(6) },
        )
        bento.addView(
            featureCard(
                title = R.string.product_theme,
                subtitle = R.string.home_theme_summary,
                icon = R.drawable.ic_baseline_color_lens_24,
                badgeFill = color(R.color.keywords_segment_surface),
                iconTint = ink,
                action = { navigate(NavigationRoute.Appearance) },
            ),
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(6) },
        )
        content.addView(bento, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // ---- 快捷入口分组 ----
        content.addView(
            text(R.string.home_section_shortcuts, 13f, textColor = secondary).apply {
                letterSpacing = 0.02f
            },
            LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(16)
                topMargin = dp(18)
                bottomMargin = dp(8)
            },
        )

        val quick = column().apply { background = card() }
        fun destination(title: Int, summary: Int, icon: Int, route: NavigationRoute) {
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(8), dp(14), dp(8))
                minimumHeight = dp(52)
            }
            row.addView(
                ImageView(context).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(ink)
                    background = rounded(color(R.color.keywords_segment_surface), 8)
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                },
                LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(12) },
            )
            row.addView(
                text(title, 15f),
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            row.addView(
                text(summary, 12f, textColor = secondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(4) },
            )
            row.addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_keywords_chevron_right_24)
                    imageTintList = ColorStateList.valueOf(secondary)
                    alpha = 0.55f
                },
                LinearLayout.LayoutParams(dp(16), dp(16)),
            )
            clickable(row) { navigate(route) }
            if (quick.childCount > 0) {
                quick.addView(
                    View(context).apply { setBackgroundColor(color(R.color.keywords_divider)) },
                    LinearLayout.LayoutParams(-1, hairlineStrokePx).apply { marginStart = dp(56) },
                )
            }
            quick.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        destination(
            R.string.home_input_preferences,
            R.string.home_input_short_summary,
            R.drawable.ic_baseline_keyboard_24,
            NavigationRoute.InputPreferences,
        )
        destination(
            R.string.home_translation,
            R.string.home_translation_short_summary,
            R.drawable.ic_keywords_translate_24,
            NavigationRoute.LanguageSettings,
        )
        destination(
            R.string.ime_common_phrases,
            R.string.home_phrases_short_summary,
            R.drawable.ic_baseline_text_fields_24,
            NavigationRoute.CommonPhrases,
        )
        content.addView(quick, LinearLayout.LayoutParams(-1, -2))
    }

    /** 收到（或刷新）今日数据。调用方在主线程。 */
    fun showStats(summary: TypingSummary) {
        statsCard.bind(summary)
    }

    /** 同步当前输入法状态胶囊。 */
    fun refreshImeStatus() {
        imeStatusPill.refresh()
    }
}

/** 顶部输入法状态胶囊：已设为当前输入法时安静展示，未启用/未切换时用淡蓝胶囊提示点击切换。 */
private class ImeStatusPill(
    context: Context,
) : LinearLayout(context) {
    private val ink = ContextCompat.getColor(context, R.color.keywords_cocoa)
    private val secondary = ContextCompat.getColor(context, R.color.keywords_cocoa_secondary)
    private val surface = ContextCompat.getColor(context, R.color.keywords_surface)
    private val stroke = ContextCompat.getColor(context, R.color.keywords_card_stroke)
    private val accent = ContextCompat.getColor(context, R.color.keywords_honey)
    private val hairlineStrokePx = (0.5f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    private val dot = View(context)
    private val label = TextView(context)
    private var enabled = false
    private var selected = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(6), dp(10), dp(6))
        isClickable = true
        isFocusable = true

        addView(
            dot,
            LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(6) },
        )
        addView(
            label.apply {
                textSize = 12f
                includeFontPadding = false
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            },
        )
        setOnClickListener {
            when {
                !enabled -> InputMethodUtils.showImeEnablerActivity(context)
                else -> InputMethodUtils.showImePicker()
            }
        }
        refresh()
    }

    fun refresh() {
        enabled = runCatching { InputMethodUtils.checkIsTrimeEnabled() }.getOrDefault(false)
        selected = enabled && runCatching { InputMethodUtils.checkIsTrimeSelected() }.getOrDefault(false)
        val radius = dp(99).toFloat()
        if (selected) {
            background = GradientDrawable().apply {
                setColor(surface)
                cornerRadius = radius
                setStroke(hairlineStrokePx, stroke)
            }
            dot.background = GradientDrawable().apply {
                setColor(accent)
                shape = GradientDrawable.OVAL
            }
            label.setText(R.string.home_ime_active)
            label.setTextColor(secondary)
        } else {
            background = GradientDrawable().apply {
                setColor(ColorUtils.setAlphaComponent(accent, 0x18))
                cornerRadius = radius
            }
            dot.background = GradientDrawable().apply {
                setColor(accent)
                shape = GradientDrawable.OVAL
            }
            label.setText(if (enabled) R.string.home_ime_switch else R.string.home_ime_enable)
            label.setTextColor(accent)
        }
        contentDescription = label.text
    }
}

/**
 * 今日统计卡：大字今日字数（附英文词数）+ 近 30 天柱状图，整卡可点进统计详情。
 */
private class HomeStatsCard(
    context: Context,
    private val onOpenDetail: () -> Unit,
) : LinearLayout(context) {
    private val ink = ContextCompat.getColor(context, R.color.keywords_cocoa)
    private val secondary = ContextCompat.getColor(context, R.color.keywords_cocoa_secondary)
    private val accent = ContextCompat.getColor(context, R.color.keywords_honey)
    private val hairlineStrokePx = (0.5f * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)

    private val todayValue = TextView(context)
    private val todayLabel = TextView(context)
    private val streakValue = TextView(context)
    private val chart = StatsBars(context)
    private val chartCaption = TextView(context)

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.keywords_surface))
            cornerRadius = dp(16).toFloat()
            setStroke(hairlineStrokePx, ContextCompat.getColor(context, R.color.keywords_card_stroke))
        }
        setPadding(dp(18), dp(14), dp(18), dp(14))
        isClickable = true
        isFocusable = true
        setOnClickListener { onOpenDetail() }

        addView(
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(
                    TextView(context).apply {
                        setText(R.string.home_stats_title)
                        textSize = 13f
                        setTextColor(secondary)
                        includeFontPadding = false
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    },
                    LayoutParams(0, -2, 1f),
                )
                addView(
                    TextView(context).apply {
                        setText(R.string.home_stats_detail_action)
                        textSize = 12.5f
                        setTextColor(accent)
                        includeFontPadding = false
                    },
                )
                addView(
                    ImageView(context).apply {
                        setImageResource(R.drawable.ic_keywords_chevron_right_24)
                        imageTintList = ColorStateList.valueOf(accent)
                    },
                    LayoutParams(dp(14), dp(14)).apply { marginStart = dp(1) },
                )
            },
        )

        // 今日总量大字 + 右侧近 7 天
        addView(
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.BOTTOM
                val left = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.BOTTOM
                    addView(
                        todayValue.apply {
                            textSize = 36f
                            setTextColor(ink)
                            includeFontPadding = false
                            fontFeatureSettings = "tnum"
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        },
                    )
                    addView(
                        todayLabel.apply {
                            textSize = 14f
                            setTextColor(secondary)
                            includeFontPadding = false
                        },
                        LayoutParams(-2, -2).apply {
                            marginStart = dp(6)
                            bottomMargin = dp(5)
                        },
                    )
                }
                addView(left, LayoutParams(0, -2, 1f))
                addView(
                    LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.END
                        addView(
                            streakValue.apply {
                                textSize = 18f
                                setTextColor(ink)
                                includeFontPadding = false
                                fontFeatureSettings = "tnum"
                                gravity = Gravity.END
                                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                            },
                        )
                        addView(
                            TextView(context).apply {
                                setText(R.string.home_stats_week_hanzi)
                                textSize = 12f
                                setTextColor(secondary)
                                includeFontPadding = false
                                gravity = Gravity.END
                                setPadding(0, dp(2), 0, dp(1))
                            },
                        )
                    },
                    LayoutParams(-2, -2),
                )
            },
            LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )

        addView(
            chart,
            LayoutParams(-1, dp(42)).apply { topMargin = dp(12) },
        )
        addView(
            chartCaption.apply {
                setText(R.string.home_stats_empty_caption)
                textSize = 12f
                setTextColor(secondary)
                includeFontPadding = false
            },
            LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )
    }

    /** 填充统计：主数字 = 今日汉字数，副文案 = 英文词数（无词时显示单位「字」）。 */
    fun bind(summary: TypingSummary) {
        todayValue.text = summary.todayHanzi.toString()
        todayLabel.text =
            if (summary.todayWords > 0) {
                context.getString(R.string.home_stats_today_words, summary.todayWords)
            } else {
                context.getString(R.string.home_stats_unit_hanzi)
            }
        streakValue.text = summary.weekHanzi.toString()
        chartCaption.setText(if (summary.hasAnyRecord) R.string.home_stats_range else R.string.home_stats_empty_caption)
        chart.setValues(summary.days, summary.peak, accent)
    }
}

/** 近 30 天柱状图：等宽圆角胶囊柱、底对齐；无数据时画 30 根极浅占位刻度，有数据时今天高亮。 */
private class StatsBars(
    context: Context,
) : View(context) {
    private val EMPTY_TICK_ALPHA = 38
    private val HISTORY_BAR_ALPHA = 155
    private val TODAY_BAR_ALPHA = 255

    private var values: List<Int> = emptyList()
    private var peak = 0
    private var barColor = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = context.resources.displayMetrics.density

    fun setValues(
        values: List<Int>,
        peak: Int,
        color: Int,
    ) {
        this.values = values
        this.peak = peak
        this.barColor = color
        invalidate()
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 自绘 View 在 LinearLayout 里的测量顺序不保证：数据可能先到、宽度后到。
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0) return
        val count = if (values.isNotEmpty()) values.size else 30
        val gap = 3.5f * density
        val barWidth = ((width - gap * (count - 1)) / count).coerceAtLeast(1f)
        val radius = barWidth.coerceAtMost(3f * density) / 2f
        val bottom = height.toFloat()

        if (peak <= 0) {
            paint.color = barColor
            paint.alpha = EMPTY_TICK_ALPHA
            val tickHeight = 3f * density
            for (index in 0 until count) {
                val left = index * (barWidth + gap)
                canvas.drawRoundRect(
                    left,
                    bottom - tickHeight,
                    left + barWidth,
                    bottom,
                    radius,
                    radius,
                    paint,
                )
            }
            return
        }

        values.forEachIndexed { index, value ->
            val heightPx = if (value == 0) 3f * density else ((value.toFloat() / peak) * (bottom - 2f * density)).coerceAtLeast(4f * density)
            paint.color = barColor
            paint.alpha =
                when {
                    value == 0 -> EMPTY_TICK_ALPHA
                    index == values.lastIndex -> TODAY_BAR_ALPHA
                    else -> HISTORY_BAR_ALPHA
                }
            val left = index * (barWidth + gap)
            canvas.drawRoundRect(
                left,
                bottom - heightPx,
                left + barWidth,
                bottom,
                radius,
                radius,
                paint,
            )
        }
    }
}

/**
 * 页内试打框：直接把输入焦点放在首页上。
 * 这里刻意不做任何 IME 特殊标记：试打框要和普通应用输入框一样，
 * 能正常参与联想与学习，否则首页看不到候选联想。
 */
private class TryInputField(
    context: Context,
) : EditText(context) {
    init {
        setHint(R.string.home_try_hint)
        setHintTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
        setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
        textSize = 15f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.keywords_segment_surface))
            cornerRadius = context.resources.displayMetrics.density * 12
        }
        setPadding(dp(14), dp(11), dp(14), dp(11))
        minLines = 1
        maxLines = 3
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        includeFontPadding = false
    }
}

/** 外观种类 id → 名称。毛玻璃排最后，且不可直接选中（进参数页）。 */
internal val APPEARANCE_KINDS = listOf(
    "default" to R.string.home_mint,
    "keywords_mist" to R.string.home_mist,
    "keywords_apricot" to R.string.home_apricot,
    "keywords_graphite" to R.string.home_graphite,
    CustomAppearance.FROST_SCHEME_ID to R.string.home_frost,
)

internal val SOLID_APPEARANCE_KINDS = APPEARANCE_KINDS.filterNot { it.first == CustomAppearance.FROST_SCHEME_ID }

/** 键盘主题名；毛玻璃方案对外叫「自定义主题」。 */
internal fun keyboardThemeName(context: Context, id: String): String = if (id == CustomAppearance.FROST_SCHEME_ID) {
    context.getString(R.string.custom_appearance_title)
} else {
    context.getString(APPEARANCE_KINDS.firstOrNull { it.first == id }?.second ?: R.string.home_theme)
}
