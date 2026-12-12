/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 「所有设置页与输入设置页统一」的守卫（2026-11-15 第二轮）。
 *
 * 用户要求：翻译与发音、隐私与数据、高级设置这些页都要与输入设置页统一，
 * **要有组间标题**。同时明确「设置首页不用加，都分开就行」——
 * 那 7 行是平级导航入口，不是同一组设置项。
 *
 * 于是规则有两条，彼此不冲突：
 *   · 设置首页（AllSettingsFragment）：每行独立成卡，无组标题
 *   · 其余所有偏好页：连续同组多行合成一张卡，组之间有标题
 *
 * 这条规则的落地靠 `PaddingPreferenceFragment.separateEveryRow` 开关，
 * 首页覆写为 true，其他页用默认值。本测试钉住这两点，并确认各页真的分了组。
 */
private const val MAIN_FRAGMENT = "src/main/java/com/osfans/trime/ui/main/MainFragment.kt"
private const val PADDING_FRAGMENT = "src/main/java/com/osfans/trime/ui/common/PaddingPreferenceFragment.kt"
private const val APP_PREFS = "src/main/java/com/osfans/trime/data/prefs/AppPrefs.kt"

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

/** 取 `class X` 到下一个 `class` 之间的正文。 */
private fun classBody(
    source: String,
    name: String,
): String {
    val start = source.indexOf("class $name")
    if (start < 0) return ""
    val next = Regex("\\nclass \\w+").find(source, start + 1)
    return source.substring(start, next?.range?.first ?: source.length)
}

class SettingsPagesUnifiedTest :
    StringSpec({
        val main = File(MAIN_FRAGMENT).readText()
        val padding = File(PADDING_FRAGMENT).readText()
        val prefs = File(APP_PREFS).readText()

        "基类提供「每行独立成卡」开关，默认关闭" {
            // 默认关闭 = 连续同组多行合成一张卡，这是「设置项」该有的样子。
            padding shouldContain "protected open val separateEveryRow: Boolean = false"
        }

        "设置首页覆写为每行独立成卡，且不加组标题" {
            // 用户原话：「设置首页不用加，都分开就行」。
            val all = classBody(main, "AllSettingsFragment")
            all shouldContain "override val separateEveryRow: Boolean = true"
            all shouldNotContain "addCategory"
            all shouldNotContain "settings_group"
        }

        "首页每个分组判断都走「独立成卡」短路" {
            // 首行/末行判断都要先看开关，否则「独立成卡」时只改了一半，会画出半张卡。
            padding shouldContain "if (separateEveryRow) return true"
            // drawGroupBorders 也要给独立成卡走按行描边的分支
            padding shouldContain "if (separateEveryRow) {"
            // 两处 isGroupStart/isGroupEnd 各一处 + drawGroupBorders 一处
            (padding.countOf("separateEveryRow") >= 3) shouldBe true
        }

        "高级设置只保留常规与表情设置两个入口" {
            // 2026-12-12 用户要求删掉输入方式（方案）、用户词典、配置三个入口。
            val expert = classBody(main, "ExpertSettingsFragment")
            expert shouldContain "R.string.general"
            expert shouldContain "R.string.emoji_settings"
            expert shouldNotContain "NavigationRoute.SchemaList"
            expert shouldNotContain "NavigationRoute.UserDict"
            expert shouldNotContain "NavigationRoute.Profile"
        }

        "常规页不再暴露输入行为开关，候选页只保留表情设置" {
            val general = classBody(prefs, "General")
            general shouldNotContain "R.string.inline_preedit_mode"
            general shouldNotContain "R.string.ascii_switch_tips"
            general shouldNotContain "R.string.inline_suggestions"
            general shouldNotContain "R.string.association_suggestion"
            val candidates = classBody(prefs, "Candidates")
            candidates shouldContain "R.string.emoji_settings"
            candidates shouldContain "emojiCandidateCount"
            candidates shouldNotContain "R.string.show_candidates_window"
            candidates shouldNotContain "R.string.candidates_layout"
            candidates shouldNotContain "R.string.candidates_window_position"
        }

        "隐私与数据页分成「隐私」「数据与内容」两组" {
            val privacy = classBody(main, "PrivacyDataFragment")
            privacy shouldContain "addCategory(R.string.settings_group_privacy)"
            privacy shouldContain "addCategory(R.string.settings_group_data_manage)"
            for (route in
                listOf(
                    "NavigationRoute.PrivacyPolicy",
                    "NavigationRoute.Clipboard",
                    "NavigationRoute.CommonPhrases",
                )) {
                privacy shouldContain route
            }
        }

        "偏好框架里项数多的页都有组标记" {
            // 这些页不需要改写布局，只要在分区里插 group() 就会自动分组。
            // Candidates 只剩表情设置一项，不再需要组标题；其余页仍有分组。
            for (name in listOf("Keyboard", "General", "Clipboard", "Handwriting")) {
                val body = classBody(prefs, name)
                (body.countOf("init { group(R.string.settings_group_") > 0) shouldBe true
            }
        }

        "组标题字符串在三种语言里都有，且默认 values 不是中文" {
            val keys =
                Regex("settings_group_\\w+")
                    .findAll(main + prefs).map { it.value }.toSet()
            (keys.isNotEmpty()) shouldBe true
            for (dir in listOf("values", "values-zh-rCN", "values-zh-rTW")) {
                val strings = File("src/main/res/$dir/strings.xml").readText()
                for (key in keys) {
                    strings shouldContain """<string name="$key">"""
                }
            }
            val defaultStrings = File("src/main/res/values/strings.xml").readText()
            for (key in keys) {
                val line = defaultStrings.substringAfter("""<string name="$key">""").substringBefore("</string>")
                Regex("[\\u4e00-\\u9fff]").containsMatchIn(line) shouldBe false
            }
        }
    })