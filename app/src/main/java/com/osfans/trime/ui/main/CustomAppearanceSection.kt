/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.CustomAppearance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 缩略图边框：当前那张用高亮蓝粗边，其余走淡灰细边。 */
private const val THUMB_SELECTED = 0xFF0A84FF.toInt()
private const val THUMB_BORDER = 0x33757575

/** 预览解图的边长上限（dp）：再大也只是把原图多解几像素，手势期间重画就慢。 */
private const val PREVIEW_EDGE_DP = 400f

/**
 * 「自定义主题」的参数段，挂在主题页「键盘主题」组末尾。
 *
 * **这些行是「自定义主题」那一行的下级**，所以全部用缩进布局
 * （[R.layout.keywords_preference_nested] / [R.layout.keywords_preference_slider]，
 * 比普通行再缩进一格，文字与父行标题对齐）。
 *
 * 行序按「你调的是什么」排，不按数据结构排：
 * 1. **取景预览**：整段调参的反馈面，放最上面，改下面任何一根都当场看效果；
 * 2. **背景图片**：换图/换历史；
 * 3. **毛玻璃**（开关）→ 模糊强度 → 暗化：这一串依赖背景图，没图时一起置灰；
 * 4. **玻璃材质**：面板不透明度 → 顶部高光 → 内描边 → 圆角 → 面板色 → 强调色；
 * 5. **按键**：按键不透明度。
 *
 * 刻意**不加小节标题**：整段已经明确从属于「自定义主题」一行，再插四条小标题会让人
 * 以为又多出四层。行序 + 依赖关系（没图时那三行变灰）已经足够表达分块。
 *
 * **参数不按「是否为当前配色」置灰。** 第一版加过这个锁，装机后用户反馈
 * 「自定义主题内调节不了了」：默认配色不是毛玻璃，点开就想先调再决定用不用，锁住永远调不到。
 * 只有依赖背景图的那几行会按「有没有图」置灰。
 */
internal class CustomAppearanceSection(
    private val fragment: Fragment,
    private val onPickImage: () -> Unit,
) {
    private var blurRadiusRow: SliderRow? = null

    /** 毛玻璃开关与图片暗化：有背景图才可用的那几行 */
    private var imageOnlyPrefs: List<Preference> = emptyList()

    /** 当前背景图的缩略图挂在「键盘背景图片」行的图标位上。 */
    private var pickRow: Preference? = null

    private var historyRow: HistoryRow? = null

    private var framerRow: FramerRow? = null

    /** 「高级玻璃参数」折叠项与它管的那几行；默认收起，避免一屏全是滑杆。 */
    private var advancedToggleRow: Preference? = null
    private var advancedRows: List<Preference> = emptyList()
    private var advancedExpanded = false

    private val ctx: Context get() = fragment.requireContext()

    /**
     * 把整段挂到主题页的「键盘主题」组末尾。
     *
     * 2026-12-12 重排（用户反馈「自定义主题太乱」）：从原来看不到头的 13 行压成
     * 「背景图相关（有图才出现）→ 常显的玻璃/按键 → 高级参数（默认收起）」三段。
     * 没设背景图时默认只看到 4 行，设了图才展开模糊那一组，细调参数收进折叠项，
     * 不再让整页一屏全是滑杆。
     */
    fun attachTo(group: PreferenceCategory) {
        // ---- 背景图片：整段的入口，常显 ----
        val pick =
            Preference(ctx).apply {
                setTitle(R.string.custom_appearance_pick_image)
                setSummary(R.string.custom_appearance_pick_image_summary)
                layoutResource = R.layout.keywords_preference_nested
                // 图标位留给当前背景图的缩略图
                isIconSpaceReserved = true
                setOnPreferenceClickListener {
                    onPickImage()
                    true
                }
            }
        pickRow = pick
        group.addPreference(pick)

        // ---- 以下三组图片相关行只在有背景图时出现 ----
        framerRow =
            FramerRow(ctx).apply { onFramingChanged = ::applyFraming }.also { group.addPreference(it) }

        val history = HistoryRow(ctx).apply { onPick = ::selectBackground }
        historyRow = history
        group.addPreference(history)

        // ---- 毛玻璃：开关 → 强度 → 暗化（三行都依赖背景图）----
        val blur =
            SwitchPreferenceCompat(ctx).apply {
                key = "custom_appearance_blur"
                setTitle(R.string.custom_appearance_blur)
                layoutResource = R.layout.keywords_preference_nested
                isPersistent = false
                isIconSpaceReserved = false
                isChecked = CustomAppearance.blurEnabled()
                setOnPreferenceChangeListener { _, value ->
                    CustomAppearance.setBlurEnabled(value == true)
                    applyImageState()
                    refresh()
                    true
                }
            }
        group.addPreference(blur)

        val radius =
            slider("custom_appearance_blur_radius", R.string.custom_appearance_blur_radius, 1, 40, CustomAppearance.blurRadius()) {
                CustomAppearance.setBlurRadius(it)
            }
        blurRadiusRow = radius
        group.addPreference(radius)

        val dim =
            slider("custom_appearance_dim", R.string.custom_appearance_dim, 0, 60, CustomAppearance.dimPercent()) {
                CustomAppearance.setDimPercent(it)
            }
        group.addPreference(dim)
        imageOnlyPrefs = listOf(blur, dim)

        // ---- 常显的玻璃 / 按键参数：最常用的两根 ----
        group.addPreference(
            slider("custom_appearance_panel_opacity", R.string.custom_appearance_panel_opacity, 0, 100, CustomAppearance.panelOpacity(), "%") {
                CustomAppearance.setPanelOpacity(it)
            },
        )
        group.addPreference(
            slider("custom_appearance_key_opacity", R.string.custom_appearance_key_opacity, 20, 100, CustomAppearance.keyOpacity(), "%") {
                CustomAppearance.setKeyOpacity(it)
            },
        )

        // ---- 高级参数：默认收起，点一下展开 ----
        val advancedToggle =
            Preference(ctx).apply {
                layoutResource = R.layout.keywords_preference_nested
                isIconSpaceReserved = false
                setTitle(R.string.custom_appearance_advanced)
                setSummary(R.string.custom_appearance_advanced_summary)
                setOnPreferenceClickListener {
                    advancedExpanded = !advancedExpanded
                    applyAdvancedState()
                    true
                }
            }
        group.addPreference(advancedToggle)
        advancedToggleRow = advancedToggle

        val advanced =
            listOf(
                slider("custom_appearance_specular", R.string.custom_appearance_specular, 0, 100, CustomAppearance.specularPercent(), "%") {
                    CustomAppearance.setSpecularPercent(it)
                },
                slider("custom_appearance_hairline", R.string.custom_appearance_hairline, 0, 100, CustomAppearance.hairlinePercent(), "%") {
                    CustomAppearance.setHairlinePercent(it)
                },
                slider("custom_appearance_corner", R.string.custom_appearance_corner, 0, 28, CustomAppearance.cornerDp()) {
                    CustomAppearance.setCornerDp(it)
                },
                colorRow(
                    "custom_appearance_tint",
                    R.string.custom_appearance_tint,
                    { CustomAppearance.frostTint() },
                    CustomAppearance::setFrostTint,
                ),
                colorRow(
                    "custom_appearance_accent",
                    R.string.custom_appearance_accent,
                    { CustomAppearance.accent() },
                    CustomAppearance::setAccent,
                ),
            )
        advancedRows = advanced
        advanced.forEach { group.addPreference(it) }

        applyImageState()
        applyAdvancedState()
    }

    /** 高级参数展开 / 收起。收起时隐藏那 5 行，标题用 ▸/▾ 明确可点。 */
    private fun applyAdvancedState() {
        advancedRows.forEach { it.isVisible = advancedExpanded }
        val label = ctx.getString(R.string.custom_appearance_advanced)
        advancedToggleRow?.setTitle(if (advancedExpanded) "$label ▾" else "$label ▸")
    }

    /**
     * 一根页内滑杆。
     *
     * 拖动中（[SliderRow.onValueChanged]）只重画预览、不落盘也不重跑处理链；
     * 抬手时（[SliderRow.onValueCommitted]）才落盘 + 重跑整条图片处理链。
     * 两者合成一个的话，拖一次会触发几十次模糊运算，预览卡成幻灯片。
     */
    private fun slider(
        key: String,
        title: Int,
        min: Int,
        max: Int,
        current: Int,
        unit: String = "",
        apply: (Int) -> Unit,
    ): SliderRow = SliderRow(ctx, min, max, current, unit).apply {
        this.key = key
        setTitle(title)
        onValueChanged = {
            // 拖动中：值先写进内存态，预览据此重画；不落盘、不重跑处理链
            apply(it)
            framerRow?.redraw()
        }
        onValueCommitted = {
            apply(it)
            refresh()
        }
    }

    /**
     * 颜色行：右侧显示当前颜色的色块，点开取色器。
     *
     * 色块必须在行上直接看得见。原来这两行（面板色调、强调色）在页面上是**空白**的
     * ——右侧什么都没画，用户不知道当前是什么颜色，只能点进弹窗才知道。
     */
    private fun colorRow(
        key: String,
        title: Int,
        read: () -> String,
        write: (String) -> Unit,
    ): Preference = SwatchRow(ctx) { read() }.apply {
        this.key = key
        setTitle(title)
        isIconSpaceReserved = false
        setOnPreferenceClickListener {
            ColorFieldDialog.build(ctx, CustomAppearance.colorInt(read()), title) { picked ->
                write(CustomAppearance.colorHex(picked))
                // 色块靠 onBindViewHolder 重画；setTitle 同一串文本不会触发重绑，
                // 所以用 summary 抖一下拿不到效果——改为直接让这一行重新绑定一次。
                (this as SwatchRow).refreshSwatch()
                refresh()
            }.show()
            true
        }
    }

    /** 外部（主题切换、回到本页）要求按当前状态刷新一次。 */
    fun refreshFromState() {
        applyImageState()
        historyRow?.let { row -> row.show(row.itemsSnapshot(), row.selectedSnapshot()) }
    }

    /** 按「当前是否已有背景图 / 是否开了毛玻璃」刷新那几行滑杆的可用状态。 */
    private fun applyImageState() {
        val hasImage = CustomAppearance.imageSourcePath() != null
        // 没图时这几根滑杆不可拖，但必须说清为什么——否则看着像坏了。
        // 提示挂在行下方那行小字上，不额外占一行。
        val imageHint = if (hasImage) null else ctx.getString(R.string.custom_appearance_needs_image)
        imageOnlyPrefs.forEach {
            // 2026-12-12：没图时直接隐藏，而不是留一行灰掉的滑杆占位置。
            // 选图那一行就在上面，看到图之后这些行自然出现。
            it.isVisible = hasImage
            it.isEnabled = hasImage
            if (it is SliderRow) it.setHint(imageHint)
        }
        // 模糊强度：没图时隐藏；有图但没开毛玻璃时显示但拖不动
        blurRadiusRow?.let {
            val blurOn = CustomAppearance.blurEnabled()
            it.isVisible = hasImage
            it.isEnabled = hasImage && blurOn
            it.setHint(
                when {
                    !hasImage -> imageHint
                    !blurOn -> ctx.getString(R.string.custom_appearance_needs_blur)
                    else -> null
                },
            )
        }
        // 取景预览与历史只在有图时有意义；没图时是空块，留着只会让人以为坏了
        framerRow?.isVisible = hasImage
        historyRow?.isVisible = hasImage && historyRow?.wantVisible() == true
    }

    /**
     * 换上一张新背景图。换图等于换了一张要取景的照片，旧图的取景中心不该跟过来。
     *
     * 处理链跑在 IO 线程，跑完回主线程刷新——在 IO 线程碰 View 会当场崩。
     */
    fun adoptImage(uri: Uri) {
        val resolver = fragment.requireContext().contentResolver
        fragment.viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            resolver.openInputStream(uri)?.use { input -> CustomAppearance.adoptImage(input) }
            CustomAppearance.setFraming(CustomAppearance.Framing())
            CustomAppearance.reprocess()
            ColorManager.invalidateImageCache()
            withContext(Dispatchers.Main) {
                applyImageState()
                loadThumbs()
            }
        }
    }

    /** 从历史里换一张当背景：换完必须重跑处理链，否则键盘上还是旧图。 */
    private fun selectBackground(path: String) {
        if (!CustomAppearance.selectFromHistory(path)) return
        CustomAppearance.setFraming(CustomAppearance.Framing())
        fragment.viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            CustomAppearance.reprocess()
            ColorManager.invalidateImageCache()
            withContext(Dispatchers.Main) {
                applyImageState()
                loadThumbs()
            }
        }
    }

    /** 解图放 IO 线程，解完再回主线程贴给各行；onBindViewHolder 是跑在主线程的。 */
    fun loadThumbs() {
        val edge = (32 * fragment.resources.displayMetrics.density).toInt()
        val previewEdge = (PREVIEW_EDGE_DP * fragment.resources.displayMetrics.density).toInt()
        fragment.viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val thumbs =
                CustomAppearance.historyPaths().mapNotNull { path ->
                    CustomAppearance.thumbnail(path, edge)?.let { path to it }
                }
            val current = CustomAppearance.imageSourcePath()
            val currentIcon = current?.let { CustomAppearance.thumbnail(it, edge) }
            val preview = current?.let { CustomAppearance.previewBitmap(it, previewEdge) }
            val processed = processedBitmap()
            withContext(Dispatchers.Main) {
                pickRow?.icon = currentIcon
                historyRow?.show(thumbs, current)
                framerRow?.show(preview, processed, CustomAppearance.framing())
                applyImageState()
            }
        }
    }

    /** 参数变了：预览当场重画，处理链在 IO 线程重跑，跑完换上新的成品图。 */
    private fun refresh() {
        framerRow?.redraw()
        fragment.viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            CustomAppearance.reprocess()
            ColorManager.invalidateImageCache()
            val processed = processedBitmap()
            withContext(Dispatchers.Main) {
                framerRow?.updateProcessed(processed)
            }
        }
    }

    /** 取景只在抬手时落盘，跟着手指重跑处理链会把预览卡成幻灯片。 */
    private fun applyFraming(value: CustomAppearance.Framing) {
        CustomAppearance.setFraming(value)
        refresh()
    }

    /** 处理成品就是键盘背景本尊（长边已封顶），静止时的预览画的正是它。 */
    private fun processedBitmap(): Bitmap? =
        android.graphics.BitmapFactory.decodeFile(CustomAppearance.processedPath() ?: return null)
}

/**
 * 带色块的颜色行（2026-11-15 加）。
 *
 * 色值取的是**当前状态**而不是 Preference 自己存的值（这两个颜色的真身在
 * `CustomAppearance`，取色弹窗写完后只 `notifyChanged()`），
 * 所以每次绑定都重新问一遍 [read]，不缓存。
 */
private class SwatchRow(
    context: Context,
    private val read: () -> String,
) : Preference(context) {
    init {
        layoutResource = R.layout.keywords_preference_color
    }

    /** 色值改了之后让这一行重画。`notifyChanged()` 是 protected，只能在这里转一次。 */
    fun refreshSwatch() {
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val swatch = holder.findViewById(R.id.color_swatch) ?: return
        val density = context.resources.displayMetrics.density
        swatch.background =
            GradientDrawable().apply {
                setColor(CustomAppearance.colorInt(read()))
                cornerRadius = 6f * density
                // 描边要比卡片描边深：面板色调默认是纯白，浅灰描边铺在白卡上等于看不见，
                // 用户会以为「这一行没有色块」。深一档之后白块也能显出轮廓。
                setStroke(
                    density.toInt().coerceAtLeast(1),
                    androidx.core.content.ContextCompat.getColor(context, R.color.keywords_swatch_stroke),
                )
            }
    }
}

/**
 * 「历史背景」一行：横排最多 [CustomAppearance.HISTORY_MAX] 张缩略图，点一张就切成当前背景。
 * 图在外层从 IO 线程解好再传进来——onBindViewHolder 跑在主线程，不该在这里解大图。
 */
private class HistoryRow(
    context: Context,
) : Preference(context) {
    var onPick: (String) -> Unit = {}

    private var items: List<Pair<String, Drawable>> = emptyList()
    private var selected: String? = null

    init {
        layoutResource = R.layout.item_background_history
        isIconSpaceReserved = false
        setTitle(R.string.custom_appearance_history)
        // 没选过图时整行不出现，只剩一个标题空站着
        isVisible = false
    }

    /** 一次赋值一次刷新：分开 notifyChanged 会让这一行重排两遍。 */
    fun show(
        thumbs: List<Pair<String, Drawable>>,
        current: String?,
    ) {
        items = thumbs
        selected = current
        isVisible = thumbs.isNotEmpty()
        notifyChanged()
    }

    fun wantVisible() = items.isNotEmpty()

    fun itemsSnapshot() = items

    fun selectedSnapshot() = selected

    override fun onBindViewHolder(
        holder: PreferenceViewHolder,
    ) {
        super.onBindViewHolder(holder)
        val strip = holder.findViewById(R.id.background_history_strip) as? LinearLayout ?: return
        strip.removeAllViews()
        val density = context.resources.displayMetrics.density
        val size = (56 * density).toInt()
        val gap = (8 * density).toInt()
        items.forEach { (path, image) ->
            val thumb =
                ImageView(context).apply {
                    setImageDrawable(image)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background =
                        GradientDrawable().apply {
                            setStroke(
                                ((if (path == selected) 3f else 1f) * density).toInt(),
                                if (path == selected) THUMB_SELECTED else THUMB_BORDER,
                            )
                        }
                    setOnClickListener { onPick(path) }
                }
            strip.addView(thumb, LinearLayout.LayoutParams(size, size).apply { marginEnd = gap })
        }
    }
}

/** 取景预览行：原图做手势反馈，成品图做真实缩略，手势结束回调外层。 */
private class FramerRow(
    context: Context,
) : Preference(context) {
    var onFramingChanged: (CustomAppearance.Framing) -> Unit = {}

    private var image: Bitmap? = null
    private var processed: Bitmap? = null
    private var framing = CustomAppearance.framing()
    private var view: KeyboardFramerView? = null

    init {
        layoutResource = R.layout.item_keyboard_preview
        isIconSpaceReserved = false
        setTitle(R.string.custom_appearance_preview)
    }

    fun show(
        image: Bitmap?,
        processed: Bitmap?,
        framing: CustomAppearance.Framing,
    ) {
        this.image = image
        this.processed = processed
        this.framing = framing
        notifyChanged()
    }

    /** 处理链跑完换新成品图：图已在屏上，直接贴给视图，不必 notifyChanged 整行重排。 */
    fun updateProcessed(processed: Bitmap?) {
        this.processed = processed
        view?.processed = processed
    }

    /** 色调、暗化、按键不透明度都改了：只重画，图没换不必重解。 */
    fun redraw() {
        view?.invalidate()
    }

    override fun onBindViewHolder(
        holder: PreferenceViewHolder,
    ) {
        super.onBindViewHolder(holder)
        val framer = holder.findViewById(R.id.keyboard_framer) as? KeyboardFramerView ?: return
        view = framer
        framer.image = image
        framer.processed = processed
        framer.framing = framing
        framer.onChanged = { next ->
            framing = next
            onFramingChanged(next)
        }
    }
}
