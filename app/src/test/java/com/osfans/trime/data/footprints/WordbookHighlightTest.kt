/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import com.osfans.trime.R
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeFalse
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 「单词本 → 键盘高亮词书」这条链的判定规则（2026-10-06）。
 * 命中与否完全由 [matchesTranslation] 决定，所以这里能脱离 Android 测干净；
 * 词集怎么从内置书／Room 里取出来那部分要设备上下文，留给真机截图验证。
 */
class WordbookHighlightTest :
    StringSpec({
        val cet4 = setOf("apple", "achieve", "see you")

        "选择值只认 book: 前缀，旧的 catalog: 折算成内置词本" {
            parseHighlightSelection("") shouldBe HighlightSelection.None
            // 内置词书已经落库成 builtin-<id> 那本，旧偏好值不能读成"关闭"
            parseHighlightSelection("catalog:cet4") shouldBe HighlightSelection.Book("builtin-cet4")
            parseHighlightSelection("book:uuid-1") shouldBe HighlightSelection.Book("uuid-1")
            // 手改偏好或旧数据留下的裸 id 一律当关闭，不能误开高亮
            parseHighlightSelection("cet4") shouldBe HighlightSelection.None
        }

        "命中忽略大小写与多余空格" {
            cet4.matchesTranslation("Apple").shouldBeTrue()
            cet4.matchesTranslation("  apple ").shouldBeTrue()
            cet4.matchesTranslation("SEE  YOU").shouldBeTrue()
        }

        "只有整条译词都在词书里才命中" {
            // 短语按整条比对：按单词拆开命中会把几乎所有短语都染上色。
            cet4.matchesTranslation("apple pie").shouldBeFalse()
            cet4.matchesTranslation("application").shouldBeFalse()
        }

        "非英文与带词性的串不命中" {
            // present() 已经把词性前缀拆走；带前缀的原始串在这里必须判不命中。
            cet4.matchesTranslation("苹果").shouldBeFalse()
            cet4.matchesTranslation("n. apple").shouldBeFalse()
            cet4.matchesTranslation(null).shouldBeFalse()
            cet4.matchesTranslation("").shouldBeFalse()
        }

        "没选词书时永远不命中" {
            emptySet<String>().matchesTranslation("apple").shouldBeFalse()
        }

        "高亮颜色只有 5 档，越界或脏值退回默认色" {
            // 选色那一行按 count 画色块，键盘按 colorRes 取色，两边必须数同一套。
            WordbookHighlightColors.count shouldBe 5
            WordbookHighlightColors.colorRes(0) shouldBe R.color.keywords_wordbook_highlight
            WordbookHighlightColors.colorRes(4) shouldBe R.color.keywords_wordbook_highlight_4
            WordbookHighlightColors.colorRes(9) shouldBe R.color.keywords_wordbook_highlight
            WordbookHighlightColors.colorRes(-1) shouldBe R.color.keywords_wordbook_highlight
        }

        "主页入口改词本，词本首页只剩三块" {
            val home = File("src/main/java/com/osfans/trime/ui/main/KeyWordsHomeFragment.kt").readText()
            home shouldContain "R.string.home_wordbook"
            home shouldNotContain "WordLearningActivity.openReview"
            val source = File("src/main/java/com/osfans/trime/ui/main/footprints/WordbookActivity.kt").readText()
            source shouldContain "private suspend fun home()"
            val screen = source.substringAfter("private suspend fun home()").substringBefore("private suspend fun highlightName")
            screen shouldContain "wordbooks_highlight_action"
            screen shouldContain "R.string.wordbooks_import_book"
            screen shouldContain "R.string.wordbooks_existing_title"
            // 复习、未分组、新建词本、内置目录、返回学习首页都不该再占首页一行
            screen shouldNotContain "study_review_label"
            screen shouldNotContain "wordbooks_ungrouped"
            screen shouldNotContain "wordbooks_create"
            screen shouldNotContain "wordbooks_catalog"
            screen shouldNotContain "wordbooks_home"
        }
    })
