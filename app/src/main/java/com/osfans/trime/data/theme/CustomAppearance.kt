/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.osfans.trime.util.appContext
import com.osfans.trime.util.stackBlur
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.InputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 「自定义外观」：用户自选键盘背景图 + 毛玻璃（静态模糊）+ 图片暗化 + 按键不透明度。
 *
 * 叠加原理：ColorManager 解析颜色前先查 [colorOverride]——
 * `keyboard_background` 指向处理后的图片文件，按键类颜色按 [keyOpacity] 追加 alpha 通道。
 * 关闭（未启用/无图片）时全部回落到当前配色方案，互不污染。
 */
object CustomAppearance {
    const val FROST_SCHEME_ID = "keywords_frost"

    /** 毛玻璃的夜间变体。只由配色方案里的 dark_scheme 解析出来，不是用户在主题页点的那一项。 */
    const val FROST_DARK_SCHEME_ID = "keywords_frost_dark"

    private val FROST_SCHEME_IDS = setOf(FROST_SCHEME_ID, FROST_DARK_SCHEME_ID)

    /** 文字墨色：浅色调配深墨，深色调配浅墨。 */
    private const val INK_LIGHT = "0xE61D1D1F"
    private const val INK_DARK = "0xE6F5F5F7"
    private const val INK_LIGHT_SOFT = "0xB31D1D1F"
    private const val INK_DARK_SOFT = "0xB3F5F5F7"

    /** 底色由用户色调统一接管的键，文字类键在 FROST_INK_KEYS 里。 */
    private val FROST_KEY_BG_KEYS =
        setOf(
            "key_back_color",
            "off_key_back_color",
            "hilited_key_back_color",
            "hilited_off_key_back_color",
            "candidate_background",
        )

    /** 落在按键或候选底色上的正文，必须跟着 tint 明暗走。 */
    private val FROST_INK_KEYS =
        setOf(
            "key_text_color",
            "off_key_text_color",
            "hilited_key_text_color",
            "hilited_off_key_text_color",
            "candidate_text_color",
            "hilited_candidate_text_color",
            "text_color",
            "hilited_text_color",
        )

    /** 次要信息：符号、注释、标签、工具栏图标，用同一套墨色降一档不透明度。 */
    private val FROST_SOFT_INK_KEYS =
        setOf(
            "key_symbol_color",
            "off_key_symbol_color",
            "hilited_key_symbol_color",
            "comment_text_color",
            "label_color",
            "hilited_comment_text_color",
            "toolbar_icon_color",
            "hilited_toolbar_icon_color",
        )

    const val DEFAULT_TINT = "0xFFFFFFFF"

    /** 强调色默认值：系统蓝，浅深两档共用一个。 */
    const val DEFAULT_ACCENT = "0xFF0A84FF"
    private const val KEY_TINT = "frost_tint"
    private const val KEY_ACCENT = "frost_accent"
    private const val KEY_PANEL_OPACITY = "panel_opacity"
    private const val KEY_SPECULAR = "specular_percent"
    private const val KEY_HAIRLINE = "hairline_percent"
    private const val KEY_CORNER_DP = "corner_dp"
    private const val PREFS = "custom_appearance"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_IMAGE = "image_path"
    private const val KEY_BLUR = "blur_enabled"
    private const val KEY_BLUR_RADIUS = "blur_radius"
    private const val KEY_DIM = "dim_percent"
    private const val KEY_OPACITY = "key_opacity"
    private const val KEY_HISTORY = "history"
    private const val KEY_FOCUS = "focus"
    private const val KEY_RECIPE_VERSION = "recipe_version"

    /**
     * 成品图配方版本：改了缩小倍数、补色、暗化这类影响产物的参数就 +1。
     * 设备上已生成的成品图是旧配方烤的，启动同步时按版本号决定要不要重跑，
     * 否则升级后用户看到的还是旧效果，得手动动一下滑杆才刷新。
     */
    private const val RECIPE_VERSION = 4

    /** 处理产物（模糊+暗化后）固定文件名，参数变化即重写并整体失效。 */
    private const val PROCESSED_NAME = "custom_keyboard_bg.png"

    /** 历史背景图的存放目录与保留张数。 */
    private const val HISTORY_DIR = "custom_backgrounds"
    const val HISTORY_MAX = 4

    /** 解码上限：模糊的成本与内存都按长边封顶。 */
    private const val DECODE_MAX_EDGE = 720

    /**
     * 模糊前先缩小几倍：等效把模糊半径放大同倍数，同时少算平方倍的像素。
     * 缩小本身就会抹掉细节——原先不分强度一律压 4 倍，滑杆拉到最小背景也透不出轮廓。
     * 现在随强度走：轻纱档（1-8）全分辨率只加一点点糊，重磨砂档（25+）才压到 1/4。
     */
    fun blurShrink(radius: Int): Int = ((radius - 1) / 8 + 1).coerceIn(1, 4)

    /**
     * 补色强度跟缩小倍数走：糊得越重洗掉的颜色越多。
     * 轻纱档（shrink 1）为 0——颜色保持原样；1/4 档为 1——全额补色。
     */
    fun vibrancyStrength(shrink: Int): Float = ((shrink - 1) / 3f).coerceIn(0f, 1f)

    /**
     * 取景框的宽高比。真机实测（1200x2670 屏，键盘含候选栏与底栏）是 1200x1022，取 1.2。
     * 预览按同一比例画，键盘上看到的才是预览里那一块：比例错了，InputView 的
     * CENTER_CROP 会在裁切之上再裁一道，用户拖到的画面和实际显示的对不上。
     */
    const val FRAMING_ASPECT = 1.2f

    /** 最多放大到取景框的 1/4。再大就把照片的单个像素拉到整屏。 */
    const val FRAMING_MAX_ZOOM = 4f

    /** 磨砂背板的补色参数。模糊是均值滤波，色彩被抹平，靠饱和度和亮度平移补回来。 */
    private const val SATURATION = 1.6f
    private const val BRIGHTNESS_LIFT = 15f

    private val prefs by lazy { appContext.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE) }
    private val processMutex = Mutex()

    /**
     * 补色滤镜：按 SATURATION 做饱和度矩阵，再给 RGB 各加一点亮度平移。
     * 强度按 [vibrancyStrength] 走而不是固定全额——饱和度拉满时超出色彩范围的
     * 分量会被钳位压暗（粉色壁纸的 G 通道掉一大截，整张偏黑偏色），
     * 轻纱档几乎没洗掉颜色，就不该补。
     */
    private fun vibrancyFilter(strength: Float): ColorMatrixColorFilter {
        val matrix = ColorMatrix().apply { setSaturation(1f + (SATURATION - 1f) * strength) }
        val array = matrix.array
        val lift = BRIGHTNESS_LIFT * strength
        array[4] += lift
        array[9] += lift
        array[14] += lift
        return ColorMatrixColorFilter(matrix)
    }

    /** 叠加层激活中（启用且背景图可用）。 */
    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, false)

    fun blurEnabled(): Boolean = prefs.getBoolean(KEY_BLUR, true)

    /** 默认 8：全分辨率轻糊，背景隐约可见——毛玻璃要有，壁纸也得认得出来。 */
    fun blurRadius(): Int = prefs.getInt(KEY_BLUR_RADIUS, 8)

    /** 默认值按 iPhone 磨砂背板定的：图要透得出来，暗化只做一点点压对比。 */
    fun dimPercent(): Int = prefs.getInt(KEY_DIM, 15)
    fun keyOpacity(): Int = prefs.getInt(KEY_OPACITY, 55)
    fun imageSourcePath(): String? = prefs.getString(KEY_IMAGE, null)?.takeIf { File(it).isFile }
    fun processedPath(): String? = prefs.getString("processed", null)?.takeIf { File(it).isFile }

    fun setEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, value).apply()
    }

    fun setBlurEnabled(value: Boolean) {
        prefs.edit().putBoolean(KEY_BLUR, value).apply()
    }

    fun setBlurRadius(value: Int) {
        prefs.edit().putInt(KEY_BLUR_RADIUS, value.coerceIn(1, 40)).apply()
    }

    fun setDimPercent(value: Int) {
        prefs.edit().putInt(KEY_DIM, value.coerceIn(0, 60)).apply()
    }

    fun setKeyOpacity(value: Int) {
        prefs.edit().putInt(KEY_OPACITY, value.coerceIn(20, 100)).apply()
    }

    /** 记录用户选中的原图（已拷贝到应用私有目录），返回是否生效。 */
    fun setSourceImage(path: String): Boolean {
        prefs.edit().putString(KEY_IMAGE, path).putBoolean(KEY_ENABLED, true).apply()
        return isEnabled()
    }

    /** 历史背景按「新在前」排列；文件已经不在了就不算历史。 */
    fun historyPaths(): List<String> = (prefs.getString(KEY_HISTORY, null) ?: "")
        .split('\n')
        .filter { it.isNotEmpty() && File(it).isFile }

    /**
     * 收下相册选中的一张图：复制进历史目录、设为当前背景，超出 [HISTORY_MAX] 的旧图连文件一起删。
     * 存副本而不是记相册 uri——相册会被清理，历史不能跟着一起坏。
     */
    fun adoptImage(input: InputStream): String? {
        val dir = File(appContext.filesDir, HISTORY_DIR).apply { mkdirs() }
        val copy = File(dir, "bg-${System.currentTimeMillis()}.png")
        val saved =
            runCatching {
                input.use { source -> copy.outputStream().use { sink -> source.copyTo(sink) } }
            }.isSuccess
        if (!saved) return null
        val kept = trimHistory(listOf(copy.absolutePath) + historyPaths(), HISTORY_MAX)
        dir.listFiles()?.forEach { if (it.absolutePath !in kept) it.delete() }
        val current = kept.first()
        prefs.edit()
            .putString(KEY_IMAGE, current)
            .putString(KEY_HISTORY, kept.joinToString("\n"))
            .putBoolean(KEY_ENABLED, true)
            .apply()
        return current
    }

    /** 把当前背景切到历史里的某一张；不在名单里的路径不认。 */
    fun selectFromHistory(path: String): Boolean {
        if (path !in historyPaths()) return false
        return setSourceImage(path)
    }

    /** 新点在前的名单裁到 [max] 张，同一路径只留第一次出现。 */
    fun trimHistory(
        paths: List<String>,
        max: Int,
    ): List<String> = paths.distinct().take(max)

    /**
     * 依据当前参数重生成处理产物（缩放→模糊→暗化），并缓存 processed 路径。
     * 无图或处理失败时清除产物记录，返回最终 processed 路径或 null。
     */
    suspend fun reprocess(): String? = processMutex.withLock {
        val source = imageSourcePath()
        if (source == null) {
            prefs.edit().remove("processed").apply()
            return@withLock null
        }
        val output = runCatching { process(File(source)) }.getOrNull()
        if (output == null) {
            prefs.edit().remove("processed").apply()
            null
        } else {
            prefs.edit().putString("processed", output.absolutePath).apply()
            output.absolutePath
        }
    }

    /**
     * 启动同步时「该烤就烤」，返回是否真跑了（阻塞百毫秒级，只在需要的那一次）。
     *
     * 两个触发条件：配方版本变了（升级后旧成品图观感不对），或者**有原图却没有成品图**——
     * 后者来自恢复数据、手动清缓存、上一次烤失败。不补这一条的话键盘会静默退回纯色底，
     * 用户必须去动一下滑杆才恢复，而"背景图怎么没了"这种事没人能自己想到原因。
     * 挂在启动同步里跑：那时 InputView 还没建，不会有旧图缓存问题。
     */
    fun reprocessOnStartup(): Boolean {
        val source = imageSourcePath()
        if (!shouldReprocessOnStartup(
                recipeMatches = prefs.getInt(KEY_RECIPE_VERSION, 0) == RECIPE_VERSION,
                hasSource = source != null,
                hasProcessed = processedPath() != null,
            )
        ) {
            return false
        }
        prefs.edit().putInt(KEY_RECIPE_VERSION, RECIPE_VERSION).apply()
        if (source == null) return false
        return runBlocking { reprocess() } != null
    }

    /**
     * 颜色叠加钩子。返回 null 表示不干预（走原配色方案解析）。
     * 键盘背景 → 处理后的图片路径；按键/候选栏底色 → 原色追加不透明度。
     */
    fun colorOverride(
        key: String,
        baseColor: String?,
        schemeId: String,
    ): String? {
        if (schemeId !in FROST_SCHEME_IDS) return null
        val darkTint = tintIsDark()
        return when {
            key == "keyboard_background" -> processedPath() ?: frostPanelColor()
            key in FROST_KEY_BG_KEYS -> frostKeyColor()
            key in FROST_INK_KEYS -> if (darkTint) INK_DARK else INK_LIGHT
            key in FROST_SOFT_INK_KEYS -> if (darkTint) INK_DARK_SOFT else INK_LIGHT_SOFT
            // 拼音气泡（preedit）与组句浮层的底色：正文墨色跟着色调走（FROST_INK_KEYS），
            // 底色必须取反，否则深色调时浅字压白气泡、浅色调时深字压深夜间底，拼音直接看不清。
            key == "text_back_color" -> if (darkTint) INK_LIGHT else INK_DARK
            // 选中态走强调色：白纱在浅色 tint 上等于没有选中态，而强调色是用户唯一能点名要的东西。
            // 30% 的档位是照着「墨色文字压上去仍达 AA」定的，深浅两档共用。
            key == "hilited_candidate_back_color" || key == "hilited_back_color" ->
                withAlpha(accent(), HIGHLIGHT_OPACITY)
            // 长按预览的气泡与整层底色相反，正文再与气泡相反。
            key == "preview_back_color" -> if (darkTint) INK_DARK else INK_LIGHT
            key == "preview_text_color" -> if (darkTint) INK_LIGHT else INK_DARK
            else -> null
        }
    }

    /** 毛玻璃面板底色（可调色调与不透明度）。 */
    fun frostPanelColor(): String = withAlpha(prefs.getString(KEY_TINT, null) ?: DEFAULT_TINT, panelOpacity())

    /**
     * 毛玻璃按键底色（同色调），透明度完全交给 [keyOpacity]。
     * 原先这里夹了 `maxOf(70, …)` 下限，滑杆低段全被顶掉、按键永远八成实色，背景图就透不出来。
     * 按键文字色走配色方案、不追加 alpha，所以调低底色不影响可读。
     */
    fun frostKeyColor(): String = withAlpha(prefs.getString(KEY_TINT, null) ?: DEFAULT_TINT, keyOpacity())

    fun setFrostTint(colorHex: String) {
        prefs.edit().putString(KEY_TINT, colorHex).apply()
    }

    fun frostTint(): String = prefs.getString(KEY_TINT, null) ?: DEFAULT_TINT

    /** 玻璃方案是否生效：材质分层（高光、内描边、统一圆角）只在这两档下叠加。 */
    fun isFrostScheme(schemeId: String): Boolean = schemeId in FROST_SCHEME_IDS

    /** 下面四个量都是 0-100 百分比（圆角是 dp），0 表示那一层不画。 */
    private const val DEFAULT_PANEL_OPACITY = 16
    private const val DEFAULT_SPECULAR = 30
    private const val DEFAULT_HAIRLINE = 22
    private const val DEFAULT_CORNER_DP = 14

    /** 强调色压在选中格上的不透明度（百分比）。再高会把候选字压得读不清。 */
    private const val HIGHLIGHT_OPACITY = 30

    fun panelOpacity(): Int = prefs.getInt(KEY_PANEL_OPACITY, DEFAULT_PANEL_OPACITY)

    fun specularPercent(): Int = prefs.getInt(KEY_SPECULAR, DEFAULT_SPECULAR)

    fun hairlinePercent(): Int = prefs.getInt(KEY_HAIRLINE, DEFAULT_HAIRLINE)

    /** 统一圆角：候选格、面板、气泡共用，让「一套圆角体系」真的只有一套。 */
    fun cornerDp(): Int = prefs.getInt(KEY_CORNER_DP, DEFAULT_CORNER_DP)

    fun accent(): String = prefs.getString(KEY_ACCENT, null) ?: DEFAULT_ACCENT

    fun setPanelOpacity(value: Int) = putPercent(KEY_PANEL_OPACITY, value)

    fun setSpecularPercent(value: Int) = putPercent(KEY_SPECULAR, value)

    fun setHairlinePercent(value: Int) = putPercent(KEY_HAIRLINE, value)

    fun setCornerDp(value: Int) {
        prefs.edit().putInt(KEY_CORNER_DP, value.coerceIn(0, 28)).apply()
    }

    fun setAccent(colorHex: String) {
        prefs.edit().putString(KEY_ACCENT, colorHex).apply()
    }

    private fun putPercent(key: String, value: Int) {
        prefs.edit().putInt(key, value.coerceIn(0, 100)).apply()
    }

    /** 解析 0xRRGGBB / 0xAARRGGBB 的 RGB 三分量，解析不出来返回 null。 */
    private fun rgbOf(colorHex: String): IntArray? {
        val digits = colorHex.removePrefix("0x").removePrefix("0X")
        val rgb =
            when (digits.length) {
                8 -> digits.substring(2)
                6 -> digits
                else -> return null
            }
        if (rgb.length != 6 || rgb.any { Character.digit(it, 16) < 0 }) return null
        return IntArray(3) { rgb.substring(it * 2, it * 2 + 2).toInt(16) }
    }

    /**
     * 这个颜色是否偏暗（ITU-R BT.601 感知亮度）。
     * 这是「换外观不该影响可读性」的判据：色调一旦偏暗，配色方案里那套深墨就得整体换成浅墨，
     * 否则按键文字、候选正文、译词全是深字压深底，看起来像主题把功能弄坏了。
     */
    fun isDarkColor(colorHex: String): Boolean {
        val rgb = rgbOf(colorHex) ?: return false
        return 0.299 * rgb[0] + 0.587 * rgb[1] + 0.114 * rgb[2] < 140
    }

    fun tintIsDark(): Boolean = isDarkColor(frostTint())

    /**
     * 取景状态：原图归一化坐标（0f-1f）里的取景框中心与放大倍数。
     * 存中心加倍数而不是四个边，是因为平移和缩放都落在这两个量上，手势代码不必反解矩形。
     */
    data class Framing(
        val centerX: Float = 0.5f,
        val centerY: Float = 0.5f,
        val zoom: Float = 1f,
    )

    private val DEFAULT_FRAMING = Framing()

    fun framing(): Framing {
        val parts = prefs.getString(KEY_FOCUS, null)?.split(',')?.mapNotNull { it.trim().toFloatOrNull() }
        return if (parts?.size == 3) Framing(parts[0], parts[1], parts[2]) else DEFAULT_FRAMING
    }

    fun setFraming(value: Framing) {
        if (value == DEFAULT_FRAMING) {
            prefs.edit().remove(KEY_FOCUS).apply()
            return
        }
        prefs.edit()
            .putString(
                KEY_FOCUS,
                "%.4f,%.4f,%.2f".format(value.centerX, value.centerY, value.zoom),
            )
            .apply()
    }

    /**
     * 取景框在原图归一化坐标里的位置。
     * 单独一个类而不是 android.graphics.RectF：这套算法要能在 JVM 单测里直接算，
     * 换 RectF 就得拖上 Robolectric，而裁切那边只需要四个数。
     */
    data class FramingRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) / 2
        val centerY: Float get() = (top + bottom) / 2
    }

    /**
     * 取景框在原图归一化坐标里的位置。
     * zoom=1 是能容进这张图的、宽高比等于 [targetAspect] 的最大框；中心靠近边缘时整框往里推，
     * 宁可让框贴边也不让取景跑到图外——跑出去就是纯色，键盘上会看到一条没有内容的边。
     */
    fun framingRect(
        imageAspect: Float,
        targetAspect: Float,
        framing: Framing,
    ): FramingRect {
        if (imageAspect <= 0f || targetAspect <= 0f) return FramingRect(0f, 0f, 1f, 1f)
        // 框的像素宽高比 = (框宽比例 / 框高比例) * 图的宽高比，要等于 targetAspect
        val ratio = targetAspect / imageAspect
        val baseWidth: Float
        val baseHeight: Float
        if (ratio >= 1f) {
            baseWidth = 1f
            baseHeight = 1f / ratio
        } else {
            baseWidth = ratio
            baseHeight = 1f
        }
        val zoom = framing.zoom.coerceIn(1f, FRAMING_MAX_ZOOM)
        val width = baseWidth / zoom
        val height = baseHeight / zoom
        val centerX = framing.centerX.coerceIn(width / 2, 1f - width / 2)
        val centerY = framing.centerY.coerceIn(height / 2, 1f - height / 2)
        return FramingRect(centerX - width / 2, centerY - height / 2, centerX + width / 2, centerY + height / 2)
    }

    /** 当前取景在这张图上的位置。 */
    fun framingRectFor(
        imageWidth: Int,
        imageHeight: Int,
    ): FramingRect = framingRect(imageWidth.toFloat() / imageHeight, FRAMING_ASPECT, framing())

    /**
     * 把取景状态收拾干净：倍数夹在 1 到 [FRAMING_MAX_ZOOM]，中心夹回图内。
     * 中心由 [framingRect] 算，而 [framingRect] 吃的就是传进来的这个值——
     * 谁在自己的字段上「夹一遍」就等于把改动丢掉，拖动会一点反应都没有。
     */
    fun clampFraming(
        imageAspect: Float,
        framing: Framing,
    ): Framing {
        val rect = framingRect(imageAspect, FRAMING_ASPECT, framing)
        return framing.copy(
            centerX = rect.centerX,
            centerY = rect.centerY,
            zoom = framing.zoom.coerceIn(1f, FRAMING_MAX_ZOOM),
        )
    }

    /** 把 0xRRGGBB / 0xAARRGGBB 颜色串替换为指定不透明度（百分比 0-100）的 0xAARRGGBB。 */
    fun withAlpha(colorHex: String, opacityPercent: Int): String {
        val digits = colorHex.removePrefix("0x").removePrefix("0X")
        val rgb =
            when (digits.length) {
                8 -> digits.substring(2)
                6 -> digits
                else -> return colorHex
            }
        if (rgb.length != 6 || rgb.any { Character.digit(it, 16) < 0 }) return colorHex
        val alpha = (max(0, min(100, opacityPercent)) * 255) / 100
        return "0x%02X%s".format(alpha, rgb.uppercase())
    }

    /** 把 [withAlpha] 那类颜色串换成 Android 的 ARGB 整数，供画布直接用；解析不出来按不透明白。 */
    fun colorInt(colorHex: String): Int {
        val digits = colorHex.removePrefix("0x").removePrefix("0X")
        val value = digits.toLongOrNull(16) ?: return Color.WHITE
        return when (digits.length) {
            8 -> value.toInt()
            6 -> value.toInt() or 0xFF000000.toInt()
            else -> Color.WHITE
        }
    }

    /** [colorInt] 的反向：把 ARGB 整数写回偏好里那串 0xAARRGGBB。存取两头只这一处格式约定。 */
    fun colorHex(argb: Int): String = "0x%08X".format(argb)

    private fun process(source: File): File {
        val decoded = decodeScaled(source)
        val framed = cropToFraming(decoded)
        if (framed !== decoded) decoded.recycle()
        val layered =
            if (blurEnabled() && blurRadius() >= 1) {
                frostLayer(framed)
            } else {
                // 不糊就没有洗色，原样输出（画一遍恒等滤镜纯属浪费）
                framed
            }
        if (layered !== framed) framed.recycle()
        if (dimPercent() > 0) {
            val canvas = Canvas(layered)
            canvas.drawColor(Color.argb(dimPercent() * 255 / 100, 0, 0, 0), android.graphics.PorterDuff.Mode.SRC_OVER)
        }
        val output = File(appContext.filesDir, PROCESSED_NAME)
        output.outputStream().use { layered.compress(Bitmap.CompressFormat.PNG, 90, it) }
        layered.recycle()
        return output
    }

    /**
     * 按取景框裁出键盘要显示的那一块。裁完这张图的宽高比就等于键盘的，
     * InputView 的 CENTER_CROP 不再二次裁切，预览和真机上看到的才是同一块画面。
     */
    private fun cropToFraming(source: Bitmap): Bitmap {
        val rect = framingRectFor(source.width, source.height)
        val left = (rect.left * source.width).roundToInt().coerceIn(0, source.width - 1)
        val top = (rect.top * source.height).roundToInt().coerceIn(0, source.height - 1)
        val width =
            (rect.width * source.width)
                .roundToInt()
                .coerceAtLeast(1)
                .coerceAtMost(source.width - left)
        val height =
            (rect.height * source.height)
                .roundToInt()
                .coerceAtLeast(1)
                .coerceAtMost(source.height - top)
        if (left == 0 && top == 0 && width == source.width && height == source.height) return source
        return Bitmap.createBitmap(source, left, top, width, height)
    }

    /**
     * 磨砂本体：缩到 1/shrink → 在小图上做真模糊 → 补色 → 双线性放大回原尺寸。
     * 先缩小再模糊，半径的等效覆盖范围放大同倍数，算的像素却少平方倍；
     * 放大这一步必须由我们带 filter 做，否则绘制时按最近邻展开会糊成色块马赛克。
     */
    private fun frostLayer(source: Bitmap): Bitmap {
        val shrink = blurShrink(blurRadius())
        val smallWidth = max(1, source.width / shrink)
        val smallHeight = max(1, source.height / shrink)
        val small = Bitmap.createScaledBitmap(source, smallWidth, smallHeight, true)
        val pixels = IntArray(smallWidth * smallHeight)
        small.getPixels(pixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)
        stackBlur(pixels, smallWidth, smallHeight, blurRadius())
        small.setPixels(pixels, 0, smallWidth, 0, 0, smallWidth, smallHeight)
        val boosted = colorBoost(small, vibrancyStrength(shrink))
        if (small !== source) small.recycle()
        if (boosted.width == source.width && boosted.height == source.height) return boosted
        val scaled = Bitmap.createScaledBitmap(boosted, source.width, source.height, true)
        if (scaled !== boosted) boosted.recycle()
        return scaled
    }

    /** 用补色滤镜把图画进新位图；模糊洗掉的色彩在这一步按 [strength] 补回来。 */
    private fun colorBoost(
        source: Bitmap,
        strength: Float,
    ): Bitmap {
        val output = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            isFilterBitmap = true
            colorFilter = vibrancyFilter(strength)
        }
        Canvas(output).drawBitmap(source, null, Rect(0, 0, source.width, source.height), paint)
        return output
    }

    /** 限制解码尺寸：长边压到 [DECODE_MAX_EDGE]，模糊成本与内存都可控。 */
    private fun decodeScaled(source: File): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, DECODE_MAX_EDGE)
            }
        return BitmapFactory.decodeFile(source.absolutePath, options)
            ?: Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
    }

    /** 按 2 的幂降采样到长边不超过 [target]；本来够小就返回 1。 */
    fun sampleSizeFor(
        width: Int,
        height: Int,
        target: Int,
    ): Int {
        var sample = 1
        while (max(width, height) / (sample * 2) >= target) sample *= 2
        return sample
    }

    /** 缩略图：只解到「认得出是哪张图」的量级；调用方别在主线程解大图。 */
    fun thumbnail(
        path: String,
        targetPx: Int,
    ): Drawable? = previewBitmap(path, targetPx)?.let { BitmapDrawable(appContext.resources, it) }

    /** 取景预览要的是位图本体（要按取景框裁着画），解法与缩略图同一套。 */
    fun previewBitmap(
        path: String,
        targetPx: Int,
    ): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val options =
            BitmapFactory.Options().apply {
                inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetPx)
            }
        return BitmapFactory.decodeFile(path, options)
    }

    /** 供诊断/预览使用。 */
    fun processedDrawable(): Drawable? {
        val path = processedPath() ?: return null
        val bitmap = BitmapFactory.decodeFile(path) ?: return null
        return BitmapDrawable(appContext.resources, bitmap)
    }
}

/**
 * 启动时要不要重烤背景。纯判据，偏好读数由调用方给，这样"产物丢了要自己烤回来"这条能直接测。
 *
 * 没图的时候永远不烤：那时键盘走纯色底，本来就不需要产物。
 */
internal fun shouldReprocessOnStartup(
    recipeMatches: Boolean,
    hasSource: Boolean,
    hasProcessed: Boolean,
): Boolean = !recipeMatches || (hasSource && !hasProcessed)
