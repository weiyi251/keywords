/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 弹窗外壳统一 + 配色预设能真的选上（2026-11-15）。
 *
 * 这里守两件在真机上「错了也不报错」的事：
 * 1. 系统 AlertDialog 又会悄悄长回来。它的直角白底跟应用内任何一页都不一样，
 *    但不报错、不崩，只是「看着不像一个应用」。
 * 2. 配色预设点了没反应。`ThemeManager` 在设置进程里没初始化时，
 *    原来那句 `?.let { setColorScheme(it) }` 会静默跳过——点了跟没点一样。
 */
private val MAIN_ACTIVITY = File("src/main/java/com/osfans/trime/ui/main/MainActivity.kt")
private val THEME_MANAGER = File("src/main/java/com/osfans/trime/data/theme/ThemeManager.kt")
private val DIALOG_LAYOUT = File("src/main/res/layout/keywords_dialog.xml")
private val DIALOG_SURFACE = File("src/main/res/drawable/keywords_dialog_surface.xml")
private val SEEK_BAR_PREF = File("src/main/java/com/osfans/trime/ui/main/settings/DialogSeekBarPreference.kt")
private val COLOR_FIELD = File("src/main/java/com/osfans/trime/ui/main/ColorFieldDialog.kt")
private val THEME_FRAGMENTS = File("src/main/java/com/osfans/trime/ui/main/ThemeFragments.kt")
private val CLIPBOARD_WINDOW = File("src/main/java/com/osfans/trime/ime/clipboard/ClipboardWindow.kt")
private val TOOLBOX_WINDOW = File("src/main/java/com/osfans/trime/ime/keywords/KeyWordsToolboxWindow.kt")
private val KEY_LISTENER = File("src/main/java/com/osfans/trime/ime/keyboard/CommonKeyboardActionListener.kt")
private val COMMON_PHRASES = File("src/main/java/com/osfans/trime/ui/main/CommonPhrasesFragment.kt")
private val APP_DIALOG = File("src/main/java/com/osfans/trime/ui/main/AppDialog.kt")
private val DIALOG_INPUT = File("src/main/res/drawable/keywords_dialog_input.xml")
private val DIALOG_INPUT_HELPER = File("src/main/java/com/osfans/trime/ui/common/DialogInput.kt")

class AppDialogUnificationTest :
    StringSpec({
        "设置进程启动时把主题加载起来，否则配色页拿不到任何配色" {
            // ThemeManager 原来只在输入法服务里 init，设置页是另一个进程，
            // 于是 activeThemeOrNull 为 null → 四套配色全渲染成同一个兜底色、
            // 点了也没有任何反应（用户反馈「配色预设选择不了」）
            THEME_MANAGER.readText() shouldContain "fun ensureLoadedForSettings"
            MAIN_ACTIVITY.readText() shouldContain "ThemeManager.ensureLoadedForSettings"
        }

        "取不到配色时要出声，不能静默失败" {
            val source = THEME_FRAGMENTS.readText()
            source shouldContain "R.string.theme_unavailable"
            // 原来那句 ?.let 是静默跳过，复现的就是「点了没反应」
            source shouldNotContain "?.let { ColorManager.setColorScheme(it) }"
        }

        "参数弹窗与取色弹窗都走统一的 AppDialog 外壳" {
            SEEK_BAR_PREF.readText() shouldContain "AppDialog.build"
            COLOR_FIELD.readText() shouldContain "AppDialog.build"
            // 这两个文件里不该再有裸 AlertDialog
            SEEK_BAR_PREF.readText() shouldNotContain "AlertDialog\n"
            COLOR_FIELD.readText() shouldNotContain "AlertDialog.Builder"
        }

        "统一弹窗的外壳：圆角卡、标题、两个胶囊按钮" {
            DIALOG_LAYOUT.readText() shouldContain "@drawable/keywords_dialog_surface"
            DIALOG_LAYOUT.readText() shouldContain "@+id/dialog_title"
            DIALOG_LAYOUT.readText() shouldContain "@+id/dialog_body"
            DIALOG_LAYOUT.readText() shouldContain "@+id/dialog_positive"
            DIALOG_LAYOUT.readText() shouldContain "@+id/dialog_negative"
            // 圆角要是画在直角白底上就等于没有：窗口背景必须置透明
            File("src/main/java/com/osfans/trime/ui/main/AppDialog.kt").readText() shouldContain "ColorDrawable(Color.TRANSPARENT)"
            DIALOG_SURFACE.readText() shouldContain "keywords_card_stroke"
        }

        "滑杆弹窗保留三个动作：确定、恢复默认、取消" {
            val source = SEEK_BAR_PREF.readText()
            // 「恢复默认」这条最容易在改写外壳时丢掉：它原来挂在系统 neutral 按钮上，
            // 而新外壳底部只有取消/确定两个位置。丢了用户就再也点不回默认值，
            // 而且不会报错——只是那个按钮凭空消失。
            source shouldContain "onReset("
            source shouldContain "R.string.default_"
            source shouldContain "onPositive"
            source shouldContain "callChangeListener"
        }

        "弹窗外壳不能用 ?attr 背景：输入法 context 解析不到会直接崩" {
            // 2026-12-11 实测：输入法里点「＋新增分类」时 AppDialog inflate 崩在
            // keywords_dialog.xml 的 ?attr/selectableItemBackgroundBorderless
            // （Theme.DeviceDefault.InputMethod 没有这个 attr）。改显式 drawable 后必须锁住。
            val layout = DIALOG_LAYOUT.readText()
            layout shouldNotContain "?attr/"
            layout shouldContain "@drawable/keywords_dialog_tappable"
            // 第二个坑：androidx.appcompat.app.AlertDialog 要 AppCompat 主题，
            // 输入法 service context 是 DeviceDefault.InputMethod，show() 时崩
            // "You need to use a Theme.AppCompat theme"。统一用平台 AlertDialog。
            APP_DIALOG.readText() shouldContain "import android.app.AlertDialog"
            APP_DIALOG.readText() shouldNotContain "androidx.appcompat.app.AlertDialog"
        }

        "输入法里的弹窗也用统一外壳，不再是系统直角对话框" {
            // 标签/分类名、工具栏、快捷设置、云翻译授权这几类弹窗原来全是系统 AlertDialog：
            // 深灰半透明底下套一个直角白卡，跟应用内圆角卡片不是一个设计语言。
            listOf(CLIPBOARD_WINDOW, TOOLBOX_WINDOW, KEY_LISTENER, COMMON_PHRASES).forEach { file ->
                file.readText() shouldContain "AppDialog.build"
                file.readText() shouldNotContain "AlertDialog.Builder"
            }
            // 标签/分类名要在输入框打字，弹窗顶部对齐才不会压住候选栏。
            val clipboard = CLIPBOARD_WINDOW.readText()
            clipboard shouldContain "topAligned = true"
            APP_DIALOG.readText() shouldContain "Gravity.TOP"
            APP_DIALOG.readText() shouldContain "attrs.y"
        }

        "弹窗输入框与工具栏行用紧凑样式" {
            DIALOG_INPUT.readText() shouldContain "keywords_segment_surface"
            DIALOG_INPUT.readText() shouldContain "keywords_honey"
            DIALOG_INPUT_HELPER.readText() shouldContain "textSize = 16f"
            DIALOG_INPUT_HELPER.readText() shouldContain "isSingleLine = true"

            val toolbox = TOOLBOX_WINDOW.readText()
            // 旧版 8 行各 48dp 箭头、20dp 内边距，撑满整屏；现在只给选中项排箭头，
            // 并把弹窗内容限制在 340dp 高的滚动区里。
            toolbox shouldContain "if (isSelected)"
            toolbox shouldContain "LayoutParams(dp(34), dp(40))"
            toolbox shouldContain "dp(340)"
            toolbox shouldContain "\${index + 1}. \${label(action)}"
        }
    })
