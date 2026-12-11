/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeExactly
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 设置页视觉层级的守护（2026-10-13）。用户反馈（m05989）：
 * 「翻译与发音界面中许多标题与设置名字由于大小一致，且没有明确的区别，导致看着一样，
 *  分不清是什么，很混乱。好多页面都有这个情况，统一优化设计一下」。
 *
 * 修法是把层级收成三个 style，一处定义多处复用：
 *   · 分组标题 `TextAppearance.KeyWords.GroupTitle`   —— 13sp / normal / 次要色 / 小字距
 *   · 条目名称 `TextAppearance.KeyWords.SettingTitle` —— 16sp / normal / 主色
 *   · 说明与字段标签（仍是散在布局里的 13sp 次要色，本测试不管它）
 * 相邻两层在**字号、颜色**两处不同。2026-12-11 按苹果极简去掉了 GroupTitle 的 bold
 * （原来「更小、更重、更淡」的三重反差太吵），层级靠字号与颜色区分，仍然分得清。
 *
 * 本项目没有 Robolectric，布局渲染跑不了 JVM 单测，沿用其他 *StyleTest 的源码不变量写法。
 * 相对路径的基准是 app 模块（`app/src/test` 的工作目录就是 `app/`）。
 */
private const val STYLES_PATH = "src/main/res/values/styles_keywords.xml"
private const val PREF_ROW_PATH = "src/main/res/layout/keywords_preference.xml"
private const val PREF_CATEGORY_PATH = "src/main/res/layout/keywords_preference_category.xml"
private const val TRANSLATION_PATH = "src/main/res/layout/fragment_cloud_translation_settings.xml"
private const val MAIN_PATH = "src/main/res/layout/fragment_main.xml"

private const val GROUP_TITLE = "TextAppearance.KeyWords.GroupTitle"
private const val SETTING_TITLE = "TextAppearance.KeyWords.SettingTitle"
private const val GROUP_REF = "@style/$GROUP_TITLE"
private const val SETTING_REF = "@style/$SETTING_TITLE"

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

/** 取一个 `<style name="...">` 的样式体，到下一个 `</style>` 为止。 */
private fun String.styleBlock(name: String): String = substringAfter("""<style name="$name"""").substringBefore("</style>")

class SettingsHierarchyTest :
    StringSpec({
        val styles = File(STYLES_PATH).readText()

        "分组标题与条目名称各自只有一个定义" {
            styles shouldContain """<style name="$GROUP_TITLE""""
            styles shouldContain """<style name="$SETTING_TITLE""""
        }

        "分组标题比条目名更小、更淡，且不再加粗" {
            // 用户抱怨的根因就是这两层一模一样；字号/颜色两处差异少任何一处都算回退。
            val group = styles.styleBlock(GROUP_TITLE)
            val item = styles.styleBlock(SETTING_TITLE)
            group shouldContain "<item name=\"android:textSize\">13sp</item>"
            group shouldNotContain "<item name=\"android:textStyle\">bold</item>"
            group shouldContain "<item name=\"android:letterSpacing\">0.02</item>"
            group shouldContain "@color/keywords_cocoa_secondary"
            item shouldContain "<item name=\"android:textSize\">16sp</item>"
            item shouldContain "@color/keywords_cocoa"
            item shouldNotContain "bold"
        }

        "页面级标题另有其人，不拿它当分组标题用" {
            // SectionTitle 是 17sp bold 主色，给空态大标题用；
            // 它和条目名只差 1sp + 字重，拿来当卡片小标题正是「看着一样」的老路。
            val section = styles.styleBlock("TextAppearance.KeyWords.SectionTitle")
            section shouldContain "<item name=\"android:textSize\">17sp</item>"
            section shouldContain "@color/keywords_cocoa"
            section shouldNotContain "13sp"
        }

        "偏好框架的分类头走 GroupTitle，不再自己写死字号" {
            val category = File(PREF_CATEGORY_PATH).readText()
            category shouldContain GROUP_REF
            // 写死就迟早和翻译页漂成两个值，这正是本次要消灭的东西
            category shouldNotContain "android:textSize"
            category shouldNotContain "android:textStyle"
            category shouldNotContain "android:textColor"
        }

        "偏好行的条目名走 SettingTitle" {
            val row = File(PREF_ROW_PATH).readText()
            row shouldContain SETTING_REF
            row shouldNotContain """android:textSize="16sp""""
        }

        "翻译与发音页：三张卡的标题是分组标题，卡内条目名是条目名" {
            val layout = File(TRANSLATION_PATH).readText()
            layout.countOf(GROUP_REF) shouldBeExactly 3
            layout.countOf(SETTING_REF) shouldBeExactly 5
            // 同一张卡里两种层级并存，正是用户截图里「候选译词 / 显示译词」分不清的那张
            layout shouldNotContain "@style/TextAppearance.KeyWords.SectionTitle"
        }

        "手搭的输入设置页：分组标题与条目名并存，各归其位" {
            // 2026-11-15 反转了 2026-10-13 的「保持扁平」决定：用户明确要求「分组加标题」。
            // 扁平的前提是「偏好框架那几页没有组名」，但手搭页一卡一行时卡片也不承担
            // 分组语义、只剩视觉噪音，加回组标题是净收益。这里是新的配比：
            // 5 个组标题（四组 + 2026-11-16 手写组）+ 9 个条目名（原 7 个 + 引擎状态 + 手写入口）。
            val main = File(MAIN_PATH).readText()
            main.countOf(GROUP_REF) shouldBeExactly 5
            main.countOf(SETTING_REF) shouldBeExactly 9
        }
    })
