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
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.Lifecycle
import androidx.navigation.fragment.findNavController
import com.osfans.trime.R
import com.osfans.trime.data.footprints.InputFootprints
import com.osfans.trime.data.footprints.buildHomeStats
import com.osfans.trime.data.footprints.buildTypingSummary
import com.osfans.trime.data.footprints.TypingSummary
import com.osfans.trime.data.footprints.learningDay
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.CustomAppearance
import com.osfans.trime.data.theme.DEFAULT_THEME_ID
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ui.main.footprints.WordbookActivity
import com.osfans.trime.util.navigateWithAnim
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.dimensions.dp

/**
 * 首页（2026-11-15 重做）。
 *
 * 布局顺序：标题栏 → 今日统计卡 → 今日试打框 → 学习入口两卡 → 高频二级入口。
 *
 * 与青简首页对照后改的两处：
 * 1. **删掉品牌大卡与「试用键盘」按钮**。那张卡占了 160dp 只放一句标语，而用户每次进来
 *    真正想看的是「我今天打了几个词/学了几次」。试打框现在直接放在页面上，
 *    点进去就能打字，不再需要先点一个按钮把浮层叫出来（用户要求「把试用键盘那个栏整个删去」）。
 * 2. **加今日统计卡**。数字来自 `word_review_days`——它是项目里唯一可靠的按日序列
 *    （`input_footprints` 只保留最近若干条，按日汇总会偏小）。30 根柱子按日期升序，
 *    没学的那天留 0 高度，一眼能看出有没有断。
 *
 * 刻意**没有**做的事：不加「最近学过的词」列表。首页已经有「我的单词 / 单词本」两个入口，
 * 再放一份列表就是同一份数据在同一个页面上出现两次。
 */
class KeyWordsHomeFragment : Fragment() {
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
}

/** 首页视图：品牌标题、今日统计卡、试打框、学习入口、二级入口。 */
internal class KeyWordsHomeView(
    context: Context,
    navigate: (NavigationRoute) -> Unit,
    wordbook: () -> Unit,
) : ScrollView(context) {
    private val ink = color(R.color.keywords_cocoa)
    private val secondary = color(R.color.keywords_cocoa_secondary)
    private val surface = color(R.color.keywords_surface)
    private fun color(id: Int) = ContextCompat.getColor(context, id)

    /** 今日统计卡里的可变部分，收到数据后由 [showStats] 填。 */
    private val statsCard = HomeStatsCard(context) { navigate(NavigationRoute.TypingStats) }
    private val tryField = TryInputField(context)

    /**
     * 白卡底 + 描边（2026-11-15）。
     *
     * 为什么必须描边：浅色主题下页面底 #ECECF0 与卡片 #FFFFFF 只差 1.18:1，
     * 纯靠明度差分不出轮廓，用户反馈「浅色模式小组卡片看不清」。
     * 描边色比分隔线深一档（vs 白卡 1.68:1），在低质量屏幕上也是硬边界。
     * 深色主题下同一资源换成更亮的值，同样成立。
     */
    private fun card(radius: Int = 20): GradientDrawable = rounded(
        fill = surface,
        radius = radius,
        stroke = color(R.color.keywords_card_stroke),
        strokeWidth = 1,
    )

    private fun rounded(fill: Int, radius: Int = 20, stroke: Int? = null, strokeWidth: Int = 2) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        stroke?.let { setStroke(dp(strokeWidth), it) }
    }
    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private fun text(res: Int, size: Float = 16f, bold: Boolean = false) = TextView(context).apply {
        setText(res)
        textSize = size
        setTextColor(ink)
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
        setBackgroundColor(color(R.color.keywords_page_background))
        val content = column().apply { setPadding(dp(20), dp(16), dp(20), dp(28)) }
        addView(content, ViewGroup.LayoutParams(-1, -2))
        val heading = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        heading.addView(text(R.string.app_name_release, 28f, true), LinearLayout.LayoutParams(0, -2, 1f))
        heading.addView(
            ImageView(context).apply {
                setImageResource(R.drawable.ic_keywords_more_vert_24)
                imageTintList = ColorStateList.valueOf(ink)
                setPadding(dp(12), dp(12), dp(12), dp(12))
                contentDescription = context.getString(R.string.home_settings)
                clickable(this) { navigate(NavigationRoute.AllSettings) }
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        content.addView(heading)

        // ---- 今日统计卡：页面上第一块内容，取代了原来的品牌大卡 ----
        content.addView(
            statsCard,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) },
        )

        // ---- 今日试打框：直接铺在页面上，不再藏在浮层按钮后面 ----
        content.addView(
            column().apply {
                background = card()
                addView(
                    text(R.string.home_try_inline, 15f, true),
                    LinearLayout.LayoutParams(-2, -2).apply {
                        setPadding(dp(2), 0, 0, 0)
                    },
                )
                addView(
                    tryField,
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) },
                )
            }.apply { setPadding(dp(16), dp(14), dp(16), dp(14)) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) },
        )

        // ---- 学习入口两卡 ----
        val learning = LinearLayout(context)
        fun learningCard(title: Int, icon: Int, tint: Int, action: () -> Unit): View = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = card()
            setPadding(dp(16), dp(16), dp(16), dp(16))
            minimumHeight = dp(84)
            addView(
                ImageView(context).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(ink)
                    background = rounded(tint, 12)
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(40), dp(40)),
            )
            addView(
                text(title, 16f, true),
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(14) },
            )
            contentDescription = context.getString(title)
            clickable(this, action)
        }
        learning.addView(
            learningCard(R.string.home_words, R.drawable.ic_baseline_book_24, color(R.color.keywords_selection_surface)) {
                navigate(NavigationRoute.InputFootprints)
            },
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(6) },
        )
        learning.addView(
            learningCard(R.string.home_wordbook, R.drawable.ic_baseline_star_24, color(R.color.keywords_selection_surface), wordbook),
            LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(6) },
        )
        content.addView(learning, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        // ---- 高频二级入口：不带组标题 ----
        val quick = column().apply { background = card() }
        fun destination(title: Int, icon: Int, route: NavigationRoute) {
            val row = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(6), dp(12), dp(6))
                minimumHeight = dp(56)
            }
            row.addView(
                ImageView(context).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(secondary)
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(14) },
            )
            row.addView(text(title, 15f), LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_baseline_arrow_right_24)
                    imageTintList = ColorStateList.valueOf(secondary)
                    alpha = 0.5f
                },
                LinearLayout.LayoutParams(dp(22), dp(22)),
            )
            clickable(row) { navigate(route) }
            if (quick.childCount > 0) {
                quick.addView(
                    View(context).apply { setBackgroundColor(color(R.color.keywords_divider)) },
                    LinearLayout.LayoutParams(-1, dp(1)).apply { marginStart = dp(54) },
                )
            }
            quick.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        destination(R.string.home_input_preferences, R.drawable.ic_baseline_keyboard_24, NavigationRoute.InputPreferences)
        destination(R.string.home_translation, R.drawable.ic_keywords_translate_24, NavigationRoute.LanguageSettings)
        // 2026-11-16：「手写设置」从首页二级入口挪进「输入设置」页（单独占一组）。
        // 首页留输入/翻译两条高频入口即可，手写是输入设置的一个分支，不该在首页并列。
        content.addView(quick, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    /** 收到（或刷新）今日数据。调用方在主线程。 */
    fun showStats(summary: TypingSummary) {
        statsCard.bind(summary)
    }
}

/**
 * 今日统计卡：大字今日字数（附英文词数）+ 近 30 天柱状图，整卡可点进统计详情。
 *
 * 2026-11-16 用户要求「主页的统计改为今日打字数与英文词，然后要可以点进去，参考青简」。
 * 青简首页的口径是「今日字数（附英文词数）、最近 30 天每天的字数」，点卡片打开统计详情。
 *
 * 为什么主数字是**打字数**而不是之前的「今日新词/复习」：那两颗数是背词进度，
 * 与「今天敲了多少字」是两件事，用户要的是后者。连续天数保留在右侧——
 * 它是打卡信号，去掉会让首页少一个「今天要不要开张」的提示。
 */
private class HomeStatsCard(
    context: Context,
    private val onOpenDetail: () -> Unit,
) : LinearLayout(context) {
    private val ink = ContextCompat.getColor(context, R.color.keywords_cocoa)
    private val secondary = ContextCompat.getColor(context, R.color.keywords_cocoa_secondary)
    private val accent = ContextCompat.getColor(context, R.color.keywords_honey)

    private val todayValue = TextView(context)
    private val todayLabel = TextView(context)
    private val streakValue = TextView(context)
    private val emptyHint = TextView(context)
    private val chart = StatsBars(context)

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.keywords_surface))
            cornerRadius = context.resources.displayMetrics.density * 20
            setStroke(
                context.resources.displayMetrics.density.toInt(),
                ContextCompat.getColor(context, R.color.keywords_card_stroke),
            )
        }
        setPadding(dp(18), dp(16), dp(18), dp(16))
        // 整卡可点进统计详情（青简的做法）。加 ripple 让「能点」这件事被看出来——
        // 一张纯色卡片没有任何可点提示时，用户不会去点它。
        isClickable = true
        isFocusable = true
        foreground =
            ContextCompat.getDrawable(context, android.R.drawable.list_selector_background)
        setOnClickListener { onOpenDetail() }

        addView(
            TextView(context).apply {
                setText(R.string.home_stats_title)
                textSize = 13f
                setTextColor(secondary)
                includeFontPadding = false
            },
        )

        // 今日总量大字 + 右侧连续天数
        addView(
            LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.BOTTOM
                val left = LinearLayout(context).apply {
                    orientation = HORIZONTAL
                    gravity = Gravity.BOTTOM
                    addView(
                        todayValue.apply {
                            textSize = 40f
                            setTextColor(ink)
                            includeFontPadding = false
                            typeface = Typeface.create("sans-serif", Typeface.BOLD)
                        },
                    )
                    addView(
                        todayLabel.apply {
                            textSize = 14f
                            setTextColor(secondary)
                            includeFontPadding = false
                        },
                        LinearLayout.LayoutParams(-2, -2).apply {
                            marginStart = dp(8)
                            bottomMargin = dp(7)
                        },
                    )
                }
                addView(left, LinearLayout.LayoutParams(0, -2, 1f))
                addView(
                    LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.END
                        addView(
                            streakValue.apply {
                                textSize = 17f
                                setTextColor(ink)
                                includeFontPadding = false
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
                                setPadding(0, dp(3), 0, dp(1))
                            },
                        )
                    },
                    LinearLayout.LayoutParams(-2, -2),
                )
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
        )

        addView(
            emptyHint.apply {
                setText(R.string.home_stats_empty)
                textSize = 13f
                setTextColor(secondary)
                includeFontPadding = false
                visibility = GONE
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) },
        )

        addView(
            chart,
            LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(14) },
        )
        addView(
            TextView(context).apply {
                setText(R.string.home_stats_range)
                textSize = 12f
                setTextColor(secondary)
                includeFontPadding = false
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) },
        )
    }

    /**
     * 填充统计。
     *
     * 主数字 = 今日汉字数，副文案 = 英文词数；没有输入时主数字显示 0、
     * 副文案显示「还没有输入」而不是空着——青简也是「没有输入时显示 0 或「—」」。
     */
    fun bind(summary: TypingSummary) {
        todayValue.text = summary.todayHanzi.toString()
        todayLabel.text =
            if (summary.todayWords > 0) {
                context.getString(R.string.home_stats_today_words, summary.todayWords)
            } else {
                context.getString(R.string.home_stats_unit_hanzi)
            }
        streakValue.text = summary.weekHanzi.toString()
        emptyHint.visibility = if (summary.hasAnyRecord) GONE else VISIBLE
        chart.setValues(summary.days, summary.peak, accent)
    }
}

/** 近 30 天柱状图：等宽柱、底对齐、最高的那天顶到视图上限。 */
private class StatsBars(
    context: Context,
) : View(context) {
    /** 没有任何记录时那条底线的透明度：30% 的强调色，看得见但不抢眼。 */
    private val DEFAULT_EMPTY_ALPHA = 60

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
        // 不在宽度变化时重画，30 根柱会按 width=0 算，全挤在最右边。
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (values.isEmpty() || width <= 0) return
        val gap = 3f * density
        val barWidth = ((width - gap * (values.size - 1)) / values.size).coerceAtLeast(1f)
        val radius = barWidth.coerceAtMost(3f * density) / 2f
        paint.color = barColor
        // 全为 0 时画一条淡底线：要能和「数据没加载出来」（什么都没有）区分开，
        // 但不能用强调色——没数据的那条金线看着像一条分隔线，比空白更抢眼。
        val bottom = height.toFloat()
        if (peak <= 0) {
            paint.color = barColor
            paint.alpha = DEFAULT_EMPTY_ALPHA
            canvas.drawRoundRect(0f, bottom - 2f * density, width.toFloat(), bottom, 1f * density, 1f * density, paint)
            return
        }
        values.forEachIndexed { index, value ->
            // 有记录的那天至少给 3dp，否则「学了 1 次」和「没学」看不出区别
            val heightPx = if (value == 0) 0f else ((value.toFloat() / peak) * (bottom - 2f * density)).coerceAtLeast(3f * density)
            if (heightPx <= 0f) return@forEachIndexed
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
 * 页内试打框（2026-11-15 加）：直接把输入焦点放在首页上。
 *
 * 原来首页只有一个「试用键盘」按钮，点了才把整条输入法叫起来，键盘弹上来又盖住半屏。
 * 现在改成页内一个真正的 EditText：点一下就弹键盘，边打边看候选栏，
 * 也不需要「关掉浮层」这一步。
 *
 * `IME_FLAG_NO_PERSONALIZED_LEARNING` 必须关掉个人化学习：这是试打框，
 * 用户在这里打的字不应该进入系统的输入法学习记录。
 */
private class TryInputField(
    context: Context,
) : EditText(context) {
    init {
        setHint(R.string.home_try_hint)
        setHintTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
        setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
        textSize = 16f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
            android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.keywords_segment_surface))
            cornerRadius = context.resources.displayMetrics.density * 12
        }
        setPadding(dp(14), dp(12), dp(14), dp(12))
        minLines = 1
        maxLines = 3
        gravity = Gravity.TOP or Gravity.START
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
