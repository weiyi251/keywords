/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 首页结构（2026-11-15 重做）。
 *
 * 这次改动的三条要求全是「删掉什么」和「加进什么」，而删漏一处、加漏一处
 * 都不会报错——首页少一张卡照样能跑，只是内容不对。所以按源码字面量守。
 */
private val HOME = File("src/main/java/com/osfans/trime/ui/main/KeyWordsHomeFragment.kt")

private val HOME_STRINGS = listOf(
    File("src/main/res/values/keywords_product_strings.xml"),
    File("src/main/res/values-zh/keywords_product_strings.xml"),
    File("src/main/res/values-zh-rCN/strings.xml"),
    File("src/main/res/values-zh-rTW/strings.xml"),
)

class HomePageStructureTest :
    StringSpec({
        "品牌大卡整块删掉，标语与试用键盘按钮都不在了" {
            val source = HOME.readText()
            // 用户要求「当前的首页的试用键盘那个栏整个删去」，选的是整块删掉，
            // 不是只把按钮拿掉。整块包括：深色底、标语文案、右下角装饰图。
            source shouldNotContain "keywords_brand_header"
            source shouldNotContain "keyword_foreground"
            source shouldNotContain "R.string.home_slogan"
            // 「试用键盘」这个入口本身也不该在首页上了：试打框直接铺在页面上
            source shouldNotContain "R.string.home_try\n"
            source shouldNotContain "showTestInputPanel"
        }

        "打字统计卡在页面上，且排在学习入口前面" {
            val source = HOME.readText()
            source shouldContain "HomeStatsCard"
            source shouldContain "R.string.home_stats_title"
            // 2026-11-16：数据源从「按日复习记录」换成「按日打字量」——
            // 用户要的是「今日打字数」，而 word_review_days 只记背词且要求命中译词，
            // 拿它显示打字量会严重偏小。
            source shouldContain "typingDayDao()"
            source shouldContain "buildTypingSummary"
            source shouldNotContain "observeReviewDays()"
            val stats = source.indexOf("HomeStatsCard")
            val quick = source.indexOf("R.string.home_input_preferences")
            (stats in 0 until quick) shouldBe true
        }

        "统计卡显示今日字数与英文词，整卡可点进详情" {
            val source = HOME.readText()
            // 主数字是今日汉字数，副文案给英文词数（青简首页的口径）
            source shouldContain "summary.todayHanzi"
            source shouldContain "R.string.home_stats_today_words"
            source shouldContain "R.string.home_stats_unit_hanzi"
            // 近 7 天放在右侧（原来是连续天数）
            source shouldContain "R.string.home_stats_week_hanzi"
            // 30 天柱图是自绘 View：拿不到数据时要能和「全都是 0」区分开
            source shouldContain "class StatsBars"
            source shouldContain "peak <= 0"
            // 整卡可点：青简的首页统计卡点一下进统计详情
            source shouldContain "onOpenDetail"
            source shouldContain "NavigationRoute.TypingStats"
        }

        "试打框是页内 EditText，不再靠浮层按钮调起" {
            val source = HOME.readText()
            source shouldContain "class TryInputField"
            source shouldContain "EditText"
            // 试打框要和普通应用输入框一样参与联想与学习，不能再带隐私/全屏标记
            source shouldNotContain "IME_FLAG_NO_PERSONALIZED_LEARNING"
            source shouldNotContain "IME_FLAG_NO_EXTRACT_UI"
        }

        "首页不再自己选配色，配色只在主题页改" {
            // 首页原来是「点一下当场换配色」，但设置进程里 ThemeManager 可能没初始化，
            // 那套逻辑失败了不吭声（就是「配色预设选不了」那个 bug 的一处）。
            // 现在首页只保留跳转到主题页，换配色只有一条路。
            val source = HOME.readText()
            source shouldNotContain "ColorManager.setColorScheme"
            source shouldNotContain "PaletteRow"
        }

        "首页去掉右上角设置按钮与重复的我的单词入口，保留并补齐独立快捷入口" {
            val source = HOME.readText()
            source shouldNotContain "ic_keywords_more_vert_24"
            source shouldNotContain "NavigationRoute.AllSettings"
            source shouldNotContain "NavigationRoute.InputFootprints"
            source shouldContain "NavigationRoute.Appearance"
            source shouldContain "NavigationRoute.CommonPhrases"
            source shouldContain "ImeStatusPill"
        }

        "三处语言都有首页统计卡与弹窗要用的字符串" {
            listOf(
                "home_stats_title",
                "home_stats_today_detail",
                "home_stats_streak",
                "home_stats_streak_days",
                "home_stats_empty",
                "home_stats_range",
                "home_try_inline",
                "home_try_hint",
                "home_try_clear",
                "home_ime_active",
                "home_ime_switch",
                "home_ime_enable",
                "home_stats_detail_action",
                "home_stats_empty_caption",
                "home_wordbook_summary",
                "home_theme_summary",
                "home_section_shortcuts",
                "home_input_short_summary",
                "home_translation_short_summary",
                "home_phrases_short_summary",
                "keywords_dialog_close",
            ).forEach { key ->
                HOME_STRINGS.forEach { file ->
                    file.readText() shouldContain "name=\"$key\""
                }
            }
        }
    })
