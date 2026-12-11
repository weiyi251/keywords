/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ui.main

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.AppCompatButton
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.CustomAppearance
import com.osfans.trime.data.theme.DEFAULT_THEME_ID
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.util.ColorUtils
import com.osfans.trime.util.addCategory
import com.osfans.trime.util.setup
import com.osfans.trime.util.toast
import timber.log.Timber

/**
 * 「主题」：一页两组。
 *
 * 组一「界面主题」：自动／亮色／暗色三段就地选。
 * 组二「键盘主题」：立体键帽 → 配色预设（一行色卡）→ 自定义主题（主行 + 缩进的下级参数）。
 *
 * 三个层级必须一眼分得开（2026-11-15 重排，用户反馈「参数与自定义主题标题像同级」）：
 * · **组标题**在卡外，13sp 加粗次要色，x = 屏幕边距 + 16dp；
 * · **主行**（配色的「自定义主题」）是普通偏好行，带图标，文字在图标位之后；
 * · **从属行**（自定义主题的参数）用 [R.layout.keywords_preference_nested]，整体再缩进 16dp，
 *   于是它的文字比组标题更靠右，读起来是「上面那一行的子项」。
 *
 * 早先的错法：从属行直接用普通行布局，文字与组标题同一列，看起来像又开了几个组。
 */
class ThemeHubFragment : PaddingPreferenceFragment() {
    private var swatchRow: PaletteRow? = null
    private var customRow: Preference? = null
    private var modeRow: UiModeRow? = null

    /** 只有「键词主题」才生效的那几行，主题一换要当场改可用状态。 */
    private var builtInGatedRows: List<Preference> = emptyList()

    private var keycapRow: SwitchPreferenceCompat? = null

    private var custom: CustomAppearanceSection? = null

    /**
     * 选背景图。必须在本页创建前登记——放到点击时才 lazy 注册会抛 IllegalStateException，
     * 而 `registerForActivityResult` 只允许在本 Fragment 进入 CREATED 之前调用。
     */
    private val pickImage =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) custom?.adoptImage(uri)
        }

    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        val ctx = requireContext()
        val prefs = AppPrefs.defaultInstance()
        val builtIn = ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID
        val section = CustomAppearanceSection(this, onPickImage = { pickImage.launch("image/*") })
        custom = section

        preferenceScreen = preferenceManager.createPreferenceScreen(ctx).apply {
            // ---- 组一：界面主题 ----
            addCategory(R.string.theme_screen) {
                modeRow =
                    UiModeRow(ctx, prefs.advanced.uiMode.getValue()).also { row ->
                        row.onSelect = ::applyUiMode
                        addPreference(row)
                    }
            }

            // ---- 组二：键盘主题 ----
            addCategory(R.string.home_theme) {
                val keyboard = prefs.keyboard
                keycapRow =
                    SwitchPreferenceCompat(ctx).apply {
                        // 2026-12-12：摘要是整句（「立体键帽与按压反馈…」），用单行偏好布局
                        // 会把它放到标题右侧，标题被挤成省略号。改成两行入口卡（标题上、描述下）。
                        layoutResource = R.layout.keywords_preference_entry
                        setTitle(R.string.keycap_style_raised)
                        setSummary(if (builtIn) R.string.product_raised_summary else R.string.keycap_style_theme_hint)
                        isIconSpaceReserved = false
                        isSingleLineTitle = false
                        isPersistent = false
                        isEnabled = builtIn
                        isChecked = keyboard.keycapStyle.getValue() == AppPrefs.Keyboard.KeycapStyle.RAISED
                        setOnPreferenceChangeListener { _, value ->
                            keyboard.keycapStyle.setValue(
                                if (value == true) AppPrefs.Keyboard.KeycapStyle.RAISED else AppPrefs.Keyboard.KeycapStyle.CLASSIC,
                            )
                            true
                        }
                    }.also { addPreference(it) }

                // 四套预设横向排成一行色卡：它们是一个选择器，不该各占一整行
                swatchRow =
                    PaletteRow(ctx).apply {
                        onPick = { id -> selectPalette(id) }
                    }.also { addPreference(it) }

                // 「自定义主题」是这一组里的主行：点它切到毛玻璃配色，参数就在它下面
                customRow =
                    Preference(ctx).apply {
                        key = CustomAppearance.FROST_SCHEME_ID
                        // 平均摘要是「背景图片、毛玻璃与按键颜色」，同样不适合单行右对齐。
                        layoutResource = R.layout.keywords_preference_entry
                        setup(
                            ctx.getString(R.string.custom_appearance_title),
                            ctx.getString(R.string.custom_appearance_frost_summary),
                            R.drawable.ic_baseline_tune_24,
                        ) {
                            selectPalette(CustomAppearance.FROST_SCHEME_ID)
                        }
                        isEnabled = builtIn
                    }.also { addPreference(it) }

                // 它下面的全部参数：缩进的一排从属行
                section.attachTo(this)
                builtInGatedRows = listOfNotNull(keycapRow, customRow)
            }
        }
        renderValues()
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        // 缩略图要解大图，必须等 viewLifecycleOwner 存在；放回 onCreatePreferences 会一点就崩
        custom?.loadThumbs()
    }

    override fun onResume() {
        super.onResume()
        renderValues()
    }

    /** 界面主题就地生效：改完立刻重设夜间模式，页面由系统重建，不必再进二级页。 */
    private fun applyUiMode(mode: AppPrefs.Advanced.UiMode) {
        AppPrefs.defaultInstance().advanced.uiMode.setValue(mode)
        AppCompatDelegate.setDefaultNightMode(
            when (mode) {
                AppPrefs.Advanced.UiMode.AUTO -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                AppPrefs.Advanced.UiMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                AppPrefs.Advanced.UiMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            },
        )
        modeRow?.show(mode)
    }

    /**
     * 选中一套配色。
     *
     * 不能写成 `activeThemeOrNull?.colorSchemes?.find { ... }?.let { setColorScheme(it) }`：
     * 主题没加载时整段链式调用会被安全调用号吃掉，**点下去既不生效也不报错**，
     * 这正是 2026-11-15「配色预设选择不了」的现场。现在找不到就明确告诉用户，
     * 并把加载失败这条真因留在日志里。
     */
    private fun selectPalette(id: String) {
        val scheme = ThemeManager.activeThemeOrNull?.colorSchemes?.find { it.id == id }
        if (scheme == null) {
            Timber.w("Palette '$id' is unavailable; active theme is %s", ThemeManager.activeThemeOrNull?.name ?: "null")
            requireContext().toast(R.string.theme_unavailable)
            return
        }
        ColorManager.setColorScheme(scheme)
        renderValues()
    }

    private fun renderValues() {
        val ctx = requireContext()
        val selected = ThemeManager.prefs.normalModeColor.getValue()
        val selectedText = ctx.getString(R.string.product_selected)
        val builtIn = ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID
        modeRow?.show(AppPrefs.defaultInstance().advanced.uiMode.getValue())
        // 仅键词主题可用的那几行：换了主题就得当场改可用状态，不能等退出重进
        builtInGatedRows.forEach { it.isEnabled = builtIn }
        keycapRow?.setSummary(if (builtIn) R.string.product_raised_summary else R.string.keycap_style_theme_hint)
        swatchRow?.show(selected)
        val frostSummary = ctx.getString(R.string.custom_appearance_frost_summary)
        customRow?.summary =
            if (selected == CustomAppearance.FROST_SCHEME_ID) "$selectedText · $frostSummary" else frostSummary
        custom?.refreshFromState()
    }
}

/**
 * 配色预设行：四套配色的迷你键盘缩略图横排成一行，点哪张选哪套。
 *
 * 替换掉原来「每套配色各占一整行」的做法——四行共 280dp 只是在表达一个选择器，
 * 且无法横向比较。缩略图仍按各配色自己的颜色画，所以看起来就是键盘缩略图本身。
 */
private class PaletteRow(
    context: Context,
) : Preference(context) {
    var onPick: (String) -> Unit = {}

    private var selected = ""

    init {
        layoutResource = R.layout.keywords_preference_swatches
        isSelectable = false
        isIconSpaceReserved = false
        isPersistent = false
        key = "theme_palette_row"
        setTitle(R.string.keycap_palette_title)
    }

    fun show(id: String) {
        selected = id
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val strip = holder.findViewById(R.id.palette_strip) as? LinearLayout ?: return
        strip.removeAllViews()
        val density = context.resources.displayMetrics.density
        SOLID_APPEARANCE_KINDS.forEach { (id, label) ->
            strip.addView(
                swatch(id, context.getString(label), id == selected, density),
                LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (strip.childCount > 0) marginStart = (8 * density).toInt()
                },
            )
        }
    }

    /** 一张色卡：迷你键盘缩略图 + 名称；选中的那套加一圈高亮描边。 */
    private fun swatch(
        id: String,
        name: String,
        selectedNow: Boolean,
        density: Float,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isClickable = true
        isFocusable = true
        setOnClickListener { onPick(id) }
        contentDescription = name
        addView(
            ImageView(context).apply {
                setImageDrawable(paletteThumb(id, density))
                // 选中环：与外层缩略图同尺寸，靠 padding 让环露在四周
                setPadding(
                    (3 * density).toInt(), (3 * density).toInt(), (3 * density).toInt(), (3 * density).toInt(),
                )
                background =
                    GradientDrawable().apply {
                        cornerRadius = 10 * density
                        if (selectedNow) {
                            setStroke((2 * density).toInt(), SWATCH_SELECTED)
                        }
                    }
            },
            LinearLayout.LayoutParams(-1, (44 * density).toInt()),
        )
        addView(
            TextView(context).apply {
                text = name
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(
                    if (selectedNow) {
                        SWATCH_SELECTED
                    } else {
                        context.getColor(R.color.keywords_cocoa_secondary)
                    },
                )
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * density).toInt() },
        )
    }

    /** 迷你键盘缩略图：面板底色 + 三行白键 + 一行功能键，全部取自该配色方案本身。 */
    private fun paletteThumb(
        id: String,
        density: Float,
    ): LayerDrawable {
        val colors = ThemeManager.activeThemeOrNull?.colorSchemes?.find { it.id == id }?.colors
        fun color(key: String, fallback: Int) = colors?.get(key)?.let(ColorUtils::parseColor) ?: fallback
        fun rect(fill: Int, radius: Int) = GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radius * density
        }
        val width = (56 * density).toInt()
        val height = (36 * density).toInt()
        // GradientDrawable 默认没有 intrinsic size，LayerDrawable 会算出 -1，ImageView 量到 0×0 就整行不画
        val panel = rect(color("keyboard_back_color", 0xFFE7E2D8.toInt()), 8).apply { setSize(width, height) }
        val inset = (5 * density).toInt()
        val gap = (2 * density).toInt()
        val strip = (height - inset * 2 - gap * 3) / 4
        val cap = color("key_back_color", Color.WHITE)
        val function = color("on_key_back_color", 0xFF1D1D1F.toInt())
        val strips = (0..3).map { rect(if (it == 3) function else cap, 2) }
        return LayerDrawable((listOf(panel) + strips).toTypedArray()).apply {
            strips.forEachIndexed { i, _ ->
                val top = inset + i * (strip + gap)
                setLayerInset(i + 1, inset, top, inset, height - top - strip)
            }
        }
    }

    private companion object {
        const val SWATCH_SELECTED = 0xFF0A84FF.toInt()
    }
}

/**
 * 「界面主题」一行：自动 / 亮色 / 暗色三段并排，点哪段当场生效。
 *
 * 原来是个列表弹窗（点了才出一个只有三项的选择框）——用户明确要求
 * 「界面主题不要弹窗设置，直接放到页面内」。三项互斥且都要一直看得见，
 * 分段控件比弹窗少两次点击。
 */
private class UiModeRow(
    context: Context,
    private var selected: AppPrefs.Advanced.UiMode,
) : Preference(context) {
    var onSelect: (AppPrefs.Advanced.UiMode) -> Unit = {}

    init {
        layoutResource = R.layout.keywords_preference_segment
        // 行本身不可点：能点的是里面那三段
        isSelectable = false
        isIconSpaceReserved = false
        key = "theme_ui_mode_row"
        isPersistent = false
    }

    fun show(value: AppPrefs.Advanced.UiMode) {
        selected = value
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val track = holder.findViewById(R.id.theme_mode_track) as? LinearLayout ?: return
        val inflater = LayoutInflater.from(context)
        track.removeAllViews()
        // 顺序即枚举顺序（自动 / 亮色 / 暗色），不在这里另排一遍
        AppPrefs.Advanced.UiMode.entries.forEach { mode ->
            val button = inflater.inflate(R.layout.keywords_segment_button, track, false) as AppCompatButton
            button.setText(mode.stringRes)
            button.isSelected = mode == selected
            button.setOnClickListener { onSelect(mode) }
            track.addView(button)
        }
    }
}
