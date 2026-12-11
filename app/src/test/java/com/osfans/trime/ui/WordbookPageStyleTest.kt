/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.booleans.shouldBeTrue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 「单词本」两页的结构约束（2026-10-06）：详情页只剩搜索＋词表＋添加／删除单词，
 * 内置词书是可点开的只读列表，两页都走设置页那套白卡。
 * 这里读源码断言，是因为项目没有 Robolectric，视图装配只能靠这类不变量守。
 */
class WordbookPageStyleTest :
    StringSpec({
        val activity = File("src/main/java/com/osfans/trime/ui/main/footprints/WordbookActivity.kt").readText()
        val store = File("src/main/java/com/osfans/trime/data/footprints/Wordbooks.kt").readText()

        "详情页只剩搜索、词表与添加／删除单词" {
            val book = activity.sliceOf("private suspend fun book()")
            book shouldContain "R.string.wordbooks_word_add"
            book shouldContain "R.string.wordbooks_word_delete"
            book shouldContain "searchRow()"
            activity.sliceOf("private fun searchRow()") shouldContain "R.string.wordbooks_search_action"
            book shouldContain "WordLearningActivity.openMeaning"
            // 选词与学习／整理那批入口全部退出这一页
            for (
            gone in listOf(
                "wordbooks_select_page",
                "wordbooks_clear_selection",
                "wordbooks_selected",
                "wordbooks_finish_selection",
                "wordbooks_manage",
                "wordbooks_learn",
                "wordbooks_pause",
                "wordbooks_copy",
                "wordbooks_move",
                "wordbooks_remove",
                "wordbooks_plan",
                "wordbooks_select_start",
            )
            ) {
                book shouldNotContain gone
            }
        }

        "添加删除单词排在词表上方" {
            val book = activity.sliceOf("private suspend fun book()")
            val add = book.indexOf("wordbooks_word_add")
            val firstRow = book.indexOf("wordRow(")
            (add in 0 until firstRow).shouldBeTrue()
            (firstRow < book.indexOf("pager(")).shouldBeTrue()
        }

        "现有词书一律同一版式，每行都带重命名与删除" {
            val row = activity.sliceOf("private fun bookRow(")
            row shouldContain "text(column, name, 16f"
            row shouldContain "text(column, summary, 13f"
            val home = activity.sliceOf("private suspend fun home()")
            // 内置词书排在前，其余按创建时间
            home shouldContain "store.dao.books().sortedWith(compareBy({ !it.id.startsWith(BUILTIN_BOOK_PREFIX) }, { it.createdAt })).forEach"
            home shouldContain "show(\"book\", book.id)"
            home shouldContain "R.string.wordbooks_rename"
            home shouldContain "R.string.wordbooks_delete"
            (Regex("bookRow\\(").findAll(home).count() shouldBe 1)
        }

        "内置词书落库成词本，只播一次且不再有词表页" {
            val seed = activity.sliceOf("private suspend fun seedBuiltinWordbooks()")
            seed shouldContain "if (store.dao.find(id) == null)"
            seed shouldContain "store.importWords(id, catalog.entries(book)"
            seed shouldContain "builtinWordbooksSeededGeneration.setValue(InputFootprints.store.learning.generation)"
            // 播种走 task{}，首次进这一页有「正在处理」遮罩
            activity shouldContain "task { seedBuiltinWordbooks() }"
            activity shouldNotContain "show(\"builtin\""
            activity shouldNotContain "wordbooks_add_catalog"
            activity shouldNotContain "wordbooks_already_added"
        }

        "删词先摘分组，再由 prune 决定词本身去留" {
            val deleteWord = store.substringAfter("suspend fun deleteWord(")
            deleteWord shouldContain "dao.detach(bookId, chinese, english)"
            deleteWord shouldContain "db.wordLearningDao().prune(chinese, english)"
        }

        "两页都走设置页那套白卡" {
            activity shouldContain "R.drawable.keywords_preference_card"
            activity shouldContain "R.drawable.keywords_row_background"
            // 旧的整宽灰胶囊按钮不再当主控件用，只留给行内小按钮
            activity shouldContain "private fun chip("
            val header = File("src/main/res/layout/fragment_input_footprints.xml").readText()
            header shouldContain "@drawable/keywords_segment_track"
            header shouldContain "Widget.KeyWords.SegmentItem"
            header shouldNotContain "Widget.KeyWords.SegmentButton"
            // 2026-11-16：顶部那块「打开最近遇见或收藏的词…」提示卡整块删掉了
            // （用户要求），它的白卡底与文案一起移除，所以这里不再断言 header 里有
            // keywords_preference_card —— 页面上还有别的卡，但那块不再存在。
            header shouldNotContain "footprint_summary"
            header shouldNotContain "input_footprints_privacy"
            val item = File("src/main/res/layout/item_input_footprint.xml").readText()
            item shouldContain "@drawable/keywords_preference_card_selectable"
            item shouldNotContain "keywords_divider"
        }

        "新文案默认与中文两边都齐" {
            val en = Regex("name=\"([^\"]+)\"").findAll(File("src/main/res/values/wordbook_strings.xml").readText()).map { it.groupValues[1] }.toSet()
            val zh = Regex("name=\"([^\"]+)\"").findAll(File("src/main/res/values-zh/wordbook_strings.xml").readText()).map { it.groupValues[1] }.toSet()
            (zh subtract en) shouldBe emptySet()
            for (
            key in listOf(
                "wordbooks_word_add",
                "wordbooks_word_delete",
                "wordbooks_word_delete_cancel",
                "wordbooks_word_delete_note",
                "wordbooks_new_english",
                "wordbooks_new_chinese",
                "wordbooks_new_phonetic",
                "wordbooks_word_invalid",
                "wordbooks_row_counts",
            )
            ) {
                (key in en && key in zh).shouldBeTrue()
            }
        }
    })

/** 取一个成员函数的函数体：从签名到下一个 private 成员为止。 */
private fun String.sliceOf(signature: String): String = substringAfter(signature).substringBefore("\n    private ")
