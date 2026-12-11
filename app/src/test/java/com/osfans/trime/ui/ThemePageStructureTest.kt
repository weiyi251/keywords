/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 「主题」单页两组的守护（2026-11-15 合并）。
 *
 * 合并前是三层：主题页（界面主题弹窗 + 键盘主题跳转）→ 键盘主题页（立体键帽 + 四套配色 +
 * 自定义主题跳转）→ 自定义主题页。用户要求「界面主题不要弹窗设置，直接放到页面内，
 * 键盘主题也放到页面内，主题预设、自定义主题、立体键帽」，三层压成一层。
 *
 * 页面靠代码拼 Preference，XML 里没有任何线索，所以只能读源码；
 * 少一行、组序颠倒、漏一个语言的译文都不会让构建报错。
 */
private val THEME_SOURCE = File("src/main/java/com/osfans/trime/ui/main/ThemeFragments.kt")

private val CUSTOM_SOURCE = File("src/main/java/com/osfans/trime/ui/main/CustomAppearanceSection.kt")

private val FRAMER_SOURCE = File("src/main/java/com/osfans/trime/ui/main/KeyboardFramerView.kt")

private val COLOR_MANAGER_SOURCE = File("src/main/java/com/osfans/trime/data/theme/ColorManager.kt")

private val STRING_ENTRY = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

private fun String.between(
    start: String,
    end: String,
): String = substringAfter(start).substringBefore(end)

private fun stringsOf(valuesDir: String): Map<String, String> = File("src/main/res/$valuesDir").listFiles { file -> file.extension == "xml" }!!.flatMap { file ->
    STRING_ENTRY.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] }
}.toMap()

class ThemePageStructureTest :
    StringSpec({
        "从属行的缩进必须与父行标题对齐，并带竖引导线" {
            // 这条守的是**数字**，不是写法：层级问题被退回两次，两次都是「看着像同级」。
            // 父行（普通偏好行）标题文字起点 = 列表边距 16 + 行内 16 + 图标 28 + 图标后间隔 12
            val normal = File("src/main/res/layout/keywords_preference.xml").readText()
            val nested = File("src/main/res/layout/keywords_preference_nested.xml").readText()

            fun int(attr: String, xml: String): Int =
                Regex("""android:$attr="(\d+)dp"""").find(xml)!!.groupValues[1].toInt()

            // 父行：行内 paddingStart(16) + 图标(28) + 图标后间隔(12)
            val parentTitle = int("paddingStart", normal) + 28 + 12
            // 子项：paddingStart(42) + 竖线(2) + 竖线右间隔(12)
            val childTitle = int("paddingStart", nested) +
                Regex("""android:layout_width="(\d+)dp"""").find(nested)!!.groupValues[1].toInt() +
                Regex("""android:layout_marginEnd="(\d+)dp"""").find(nested)!!.groupValues[1].toInt()

            childTitle shouldBe parentTitle

            // 光靠缩进是弱信号（深色下一排左对齐的文字读不出从属关系），必须有竖引导线
            nested shouldContain "keywords_divider"
            // 线要贯穿整行高度，否则相邻行之间会断开成一串短横
            nested shouldContain "android:layout_marginTop=\"-8dp\""
            nested shouldContain "android:layout_marginBottom=\"-8dp\""
        }

        "主题只有一页两组：界面主题、键盘主题，没有任何二级跳转" {
            val source = THEME_SOURCE.readText()
            // 组标题只有这两条：用户明确要求「组标题只有界面主题和键盘主题」
            Regex("""addCategory\(R\.string\.(\w+)""").findAll(source).map { it.groupValues[1] }.toList() shouldBe
                listOf("theme_screen", "home_theme")
            // 旧的三层已经压平：二级页与它们的路由都必须消失，否则用户还能从别处点进去
            source shouldNotContain "NavigationRoute.KeyboardTheme"
            source shouldNotContain "NavigationRoute.CustomTheme"
            source shouldNotContain "class KeyboardThemeFragment"
            source shouldNotContain "class CustomThemeFragment"
            val routes = File("src/main/java/com/osfans/trime/ui/main/NavigationRoute.kt").readText()
            routes shouldNotContain "KeyboardTheme"
            routes shouldNotContain "CustomTheme"
            File("src/main/java/com/osfans/trime/ui/main/CustomThemeFragment.kt").exists() shouldBe false
        }

        "界面主题不再弹窗：三段式就地选择，点哪段存哪段" {
            val source = THEME_SOURCE.readText()
            // ListPreference 就是那个弹窗，它不能在本页复活
            source shouldNotContain "ListPreference"
            source shouldNotContain "setDialogTitle"
            // 分段控件按枚举顺序生成，不在页面里再抄一遍顺序
            source shouldContain "AppPrefs.Advanced.UiMode.entries.forEach"
            source shouldContain "button.isSelected = mode == selected"
            source shouldContain "applyUiMode"
            // 偏好键沿用旧名：它是 SharedPreferences 里的键，改名等于丢用户选择
            source shouldContain "advanced.uiMode.setValue(mode)"
            source shouldContain "AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM"
        }

        "键盘主题那一组里，立体键帽、四套预设、自定义主题按序排好" {
            val keyboard = THEME_SOURCE.readText().substringAfter("组二：键盘主题")
            val keycap = keyboard.indexOf("R.string.keycap_style_raised")
            val preset = keyboard.indexOf("SOLID_APPEARANCE_KINDS.forEach")
            val custom = keyboard.indexOf("R.string.custom_appearance_title")
            (keycap >= 0) shouldBe true
            (preset >= 0) shouldBe true
            (custom >= 0) shouldBe true
            // 顺序：立体键帽 → 配色行（PaletteRow 实例化）→ 自定义主题行
            (keyboard.indexOf("PaletteRow(ctx)") in keycap until custom) shouldBe true
            // 自定义主题的参数紧跟在它那一行后面，同一组内
            (custom >= 0) shouldBe true
            (keyboard.indexOf("section.attachTo") > custom) shouldBe true
            // 配色 id 清单只能来自 SOLID_APPEARANCE_KINDS：在页面里再抄一遍，两处就会不同步
            keyboard shouldNotContain "\"keywords_mist\""
            keyboard shouldNotContain "\"keywords_apricot\""
            keyboard shouldNotContain "\"keywords_graphite\""
            keyboard shouldNotContain "\"default\" to"
        }

        "长摘要行用两行入口卡，标题不会被摘要挤成省略号" {
            // 2026-12-12：全局偏好行改单行「标题左 + 值右」后，「立体」与「自定义主题」
            // 的摘要是整句，wrap_content 的摘要把标题压成 0dp，截图里只剩一个省略号。
            // 这两行必须走两行入口卡（标题在上、描述在下）。
            val source = THEME_SOURCE.readText()
            source.substringAfter("keycapRow =").substringBefore("}.also") shouldContain
                "R.layout.keywords_preference_entry"
            source.substringAfter("customRow =").substringBefore("}.also") shouldContain
                "R.layout.keywords_preference_entry"
        }

        "自定义主题默认收起高级参数，图片相关行没图时不占位" {
            // 2026-12-12 用户反馈「自定义主题太乱」：原来 13 行滑杆全铺在页面上。
            // 现在默认只显示常用项；高级 5 行挂在折叠项下，图片相关行没图时隐藏。
            val source = CUSTOM_SOURCE.readText()
            source shouldContain "advancedExpanded"
            source shouldContain "advancedRows.forEach { it.isVisible = advancedExpanded }"
            source shouldContain "it.isVisible = hasImage"
            // 折叠项本身必须能点，否则永远打不开
            source shouldContain "advancedExpanded = !advancedExpanded"
        }

        "滑块是页内滑杆，点了不弹窗" {
            val source = CUSTOM_SOURCE.readText()
            // androidx 的 SeekBarPreference 布局不走 preferenceStyle：一卡一组里缩进对不上、
            // 行高也不一样（2026-11-15 装机截图里它整行往左贴边）
            source shouldNotContain "androidx.preference.SeekBarPreference"
            // 用户要求「改成页内滑杆，直接拖、不弹窗」（2026-11-15），
            // 所以这里连项目自己的弹窗滑杆也不该出现——拖一下弹一次框太碎。
            source shouldNotContain "DialogSeekBarPreference"
            source shouldContain "SliderRow("
            // 这些参数真身在 CustomAppearance 而不是 SharedPreferences
            source shouldContain "isPersistent = false"
        }

        "拖滑杆分两档回调：拖动只管预览，抬手才算落地" {
            val source = CUSTOM_SOURCE.readText()
            // 合成一个回调的话，一次拖动会触发几十次模糊重算，预览肉眼可见地卡成幻灯片
            source shouldContain "onValueChanged = {"
            source shouldContain "onValueCommitted = {"
            val changed = source.indexOf("onValueChanged = {")
            val committed = source.indexOf("onValueCommitted = {")
            (changed >= 0 && committed > changed) shouldBe true
        }

        "当前背景图与历史缩略图都看得见，点历史当场切换" {
            val source = CUSTOM_SOURCE.readText()
            // 当前那张挂在「键盘背景图片」行的图标位上
            source shouldContain "pickRow?.icon = currentIcon"
            source shouldContain "historyRow?.show(thumbs, current)"
            source shouldContain "layoutResource = R.layout.item_background_history"
            val row = source.substringAfter("private class HistoryRow")
            row shouldContain "setTitle(R.string.custom_appearance_history)"
            row shouldContain "R.id.background_history_strip"
            // 点历史要跑完整处理链，只改偏好项的话键盘上还是旧图
            source.between("private fun selectBackground", "fun loadThumbs") shouldContain "CustomAppearance.reprocess()"
            // 缩略图在 IO 线程解好再传进行：onBindViewHolder 是主线程
            source.between("fun loadThumbs", "private fun refresh") shouldContain "Dispatchers.IO"
        }

        "缩略图加载放 onViewCreated，放回 onCreatePreferences 会一点就崩" {
            // PreferenceFragmentCompat 的 onCreatePreferences 跑在 onCreate 阶段，
            // 那时 viewLifecycleOwner 还不存在；真机上表现是「进主题页就退出」
            val source = THEME_SOURCE.readText()
            source.between("override fun onViewCreated", "override fun onResume") shouldContain "custom?.loadThumbs()"
            source.between("override fun onCreatePreferences", "override fun onViewCreated") shouldNotContain "loadThumbs()"
            // 参数段自己也不许在建参数时解图：它没有 viewLifecycleOwner
            CUSTOM_SOURCE.readText().between("fun attachTo", "fun refreshFromState") shouldNotContain "loadThumbs()"
        }

        "换背景图当场换掉键盘，不用等输入法进程重启" {
            // InputView 在构造时就把 keyboard_background 解析成 drawable 挂在 ImageView 上，
            // 只 evictAll 位图缓存没人再去取图；真机上表现是「换了图键盘上还是旧的那张」
            val invalidate =
                COLOR_MANAGER_SOURCE.readText().between("fun invalidateImageCache", "fun switchTheme")
            invalidate shouldContain "evictAll()"
            invalidate shouldContain "fireChange()"
            // 配色监听器注册在输入法上，theme 还没 init 就广播会抛 UninitializedPropertyAccessException
            invalidate shouldContain "this::theme.isInitialized"
        }

        "主题相关字符串三种语言齐全，旧的「外观」入口名已彻底移除" {
            val added =
                listOf(
                    "product_theme",
                    "product_theme_summary",
                    "theme_screen",
                    "home_theme",
                    "custom_appearance_title",
                    "custom_appearance_preview",
                    "custom_appearance_framer_hint",
                    "custom_appearance_frost_summary",
                    "custom_appearance_history",
                    "custom_appearance_panel_opacity",
                    "custom_appearance_specular",
                    "custom_appearance_hairline",
                    "custom_appearance_corner",
                    "custom_appearance_accent",
                    "custom_group_background",
                    "custom_group_frost",
                    "custom_group_glass",
                    "custom_group_keyboard",
                    "custom_appearance_advanced",
                    "custom_appearance_advanced_summary",
                )
            // 这四个是卡内小节标题（不是组标题），仍然需要
            val removed = listOf("product_appearance", "product_appearance_summary", "product_more_themes", "appearance_kind_title")
            // 产品字符串只走 values / zh-rCN / zh-rTW 三份；values-zh 只有词库文案，故只查残留
            listOf("values", "values-zh-rCN", "values-zh-rTW").forEach { dir ->
                val strings = stringsOf(dir)
                added.forEach { key -> strings[key].isNullOrBlank() shouldBe false }
                removed.forEach { key -> (key in strings.keys) shouldBe false }
            }
            listOf("values", "values-zh", "values-zh-rCN", "values-zh-rTW").forEach { dir ->
                val keys = stringsOf(dir).keys
                removed.forEach { key -> (key in keys) shouldBe false }
            }
        }

        "毛玻璃方案对用户的叫法是自定义主题" {
            val naming =
                File("src/main/java/com/osfans/trime/ui/main/KeyWordsHomeFragment.kt")
                    .readText()
                    .substringAfter("internal fun keyboardThemeName")
            naming shouldContain "FROST_SCHEME_ID"
            naming shouldContain "custom_appearance_title"
        }

        "拼音气泡单行显示，长输入掐头而不是折行" {
            val preedit =
                File("src/main/java/com/osfans/trime/ime/composition/PreeditUi.kt")
                    .readText()
                    .between("val preedit =", "override val root")
            // 引擎给的 preedit 末尾带光标符，允许折行时光标会掉到第二行被气泡切掉
            preedit shouldContain "maxLines = 1"
            preedit shouldContain "TextUtils.TruncateAt.START"
        }

        "毛玻璃配色补齐选中态与预览，并带夜间变体" {
            val yaml = File("src/main/assets/shared/keywords.trime.yaml").readText()
            val frost = yaml.between("  keywords_frost:", "  keywords_frost_dark:")
            // text_back_color 曾经是 0x00000000：深色拼音直接叠在宿主的深色输入框上，什么都看不见
            frost shouldNotContain "text_back_color: 0x00000000"
            frost shouldContain "dark_scheme: keywords_frost_dark"
            frost shouldContain "hilited_candidate_text_color"
            frost shouldContain "preview_back_color"
            frost shouldContain "shadow_color"
            val night = yaml.between("  keywords_frost_dark:", "preset_keyboards:")
            night shouldContain "light_scheme: keywords_frost"
            night shouldContain "name: 毛玻璃 · 夜"
        }
    })
