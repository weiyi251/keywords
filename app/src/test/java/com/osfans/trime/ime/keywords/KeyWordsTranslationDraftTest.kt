/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords

import android.view.KeyEvent
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val TRANSLATION_WINDOW = "src/main/java/com/osfans/trime/ime/keywords/KeyWordsTranslationWindow.kt"

class KeyWordsTranslationDraftTest :
    StringSpec({
        "translation leaves delete and enter with the active pinyin composition" {
            for (key in listOf(KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER)) {
                handlesTranslationDraftKey(true, true, key) shouldBe false
                handlesTranslationDraftKey(true, false, key) shouldBe true
                handlesTranslationDraftKey(false, false, key) shouldBe false
            }
            handlesTranslationDraftKey(true, true, KeyEvent.KEYCODE_BACK) shouldBe true
            handlesTranslationDraftKey(true, false, KeyEvent.KEYCODE_A) shouldBe false
        }

        "translation preview retains the complete English sentence without duplicating Chinese" {
            val english = "I love you, and I hope we can spend more time together tomorrow. ".repeat(6)
            val state = KeyWordsTranslationState(true, "我爱你", english, KeyWordsTranslationStatus.READY)
            translationPreviewText(state) shouldBe english
            translationPreviewText(state.copy(status = KeyWordsTranslationStatus.WAITING, translation = null)) shouldBe "我爱你"
            translationPreviewText(KeyWordsTranslationState(active = true)) shouldBe "Chinese → English"
            KEYWORDS_TRANSLATION_BAR_HEIGHT_DP shouldBe 48
        }
        "draft limit counts unicode code points" {
            appendTranslationDraft("你好", "😀", maximumCodePoints = 3) shouldBe "你好😀"
            appendTranslationDraft("你好😀", "啊", maximumCodePoints = 3).shouldBeNull()
        }

        "delete removes a whole supplementary code point" {
            removeLastTranslationCodePoint("你好😀") shouldBe "你好"
            removeLastTranslationCodePoint("") shouldBe ""
        }

        "new request invalidates previous result" {
            val generation = TranslationRequestGeneration()
            val first = generation.next()
            val second = generation.next()

            generation.isCurrent(first) shouldBe false
            generation.isCurrent(second) shouldBe true

            generation.invalidate()
            generation.isCurrent(second) shouldBe false
        }

        "source language is detected from the text content" {
            translationSourceLanguage("你好世界") shouldBe "zh"
            translationSourceLanguage("nǐ hǎo") shouldBe "en"
            translationSourceLanguage("hello 世界") shouldBe "zh"
            translationSourceLanguage("") shouldBe "en"
            translationTargetLanguage("zh") shouldBe "en"
            translationTargetLanguage("en") shouldBe "zh"
            translationLanguageDisplayName("zh") shouldBe "Chinese"
            translationLanguageDisplayName("en") shouldBe "English"
            translationDirectionLabel("zh") shouldBe "中→EN"
            translationDirectionLabel("en") shouldBe "EN→中"
        }

        "source text is trimmed from the tail by code points" {
            trimTranslationSource("  你好  ") shouldBe "你好"
            trimTranslationSource("") shouldBe ""
            trimTranslationSource("   ") shouldBe ""
            // 超限从尾部截断，保留最后 N 个码点：替换时光标前删掉的字符数就是返回值的 length。
            trimTranslationSource("abcdef", maximumCodePoints = 3) shouldBe "def"
            val emoji = "😀😀😀"
            // 😀😀😀ab 共 5 个码点，保留最后 3 个：😀、a、b。
            trimTranslationSource(emoji + "ab", maximumCodePoints = 3) shouldBe "😀ab"
            trimTranslationSource(emoji, maximumCodePoints = 3) shouldBe emoji
            trimTranslationSource("你好", maximumCodePoints = 10) shouldBe "你好"
        }

        // 翻译条是运行期 new 出来的视图，没有 Robolectric 就摸不到控件，只能用源码不变量钉住观感：
        // 右侧三个键必须是图标键，条上不许再出现英文文字按钮，星标键去掉后收藏只能走长按菜单。
        "translation bar actions are keyboard-styled icon buttons without the star" {
            val window = File(TRANSLATION_WINDOW).readText()
            window shouldContain "private fun actionButton(icon: Int, label: Int, action: () -> Unit): ImageButton"
            window shouldContain "R.drawable.ic_baseline_content_copy_24"
            window shouldContain "R.drawable.ic_baseline_check_circle_24"
            window shouldContain "R.drawable.ic_outline_cancel_24"
            // 涟漪跟键盘同一套（12dp 圆角 + 高亮色），不再铺 keywords_segment_background 的方块底
            window shouldContain "roundedRippleDrawable(accentColor"
            window shouldNotContain "keywords_segment_background"
            window shouldNotContain "android.widget.Button"
            window shouldNotContain "saveAction"
            // 星标键去掉后，收藏句子进长按菜单
            window shouldContain "MENU_SAVE_SENTENCE"
            window shouldContain "R.string.sentences_save"
            // 栏高固定 48dp，加键减键都不能把这一条撑高
            KEYWORDS_TRANSLATION_BAR_HEIGHT_DP shouldBe 48
        }

        "短词判据分语言：中文按码点、英文按字母数（2026-10-26 英译汉进不去详情页的根因）" {
            // 中文：仍按 3 码点（详情页是单词语义，长句进去没意义）
            isSingleChineseWord("你") shouldBe true
            isSingleChineseWord("你好啊") shouldBe true
            isSingleChineseWord("你好啊的") shouldBe false
            isSingleChineseWord("hello") shouldBe false
            isSingleChineseWord("  ") shouldBe false
            isSingleChineseWord("你\n好") shouldBe false
            KEYWORDS_TRANSLATION_WORD_MAX_CODE_POINTS shouldBe 3

            // 英文：按字母数，不再套中文的 3 码点上限。
            // 这正是用户报障的形态——hello / translation 旧判据全部拒绝。
            isSingleEnglishWord("hello") shouldBe true
            isSingleEnglishWord("translation") shouldBe true
            isSingleEnglishWord("internationalization") shouldBe true
            isSingleEnglishWord("give up") shouldBe true
            isSingleEnglishWord("single-minded") shouldBe true
            isSingleEnglishWord("don't") shouldBe true
            isSingleEnglishWord("") shouldBe false
            isSingleEnglishWord("   ") shouldBe false
            isSingleEnglishWord("你好") shouldBe false
            // 超长（> 32 字母）与超词数（> 4 词）仍挡在详情页外
            isSingleEnglishWord("a".repeat(33)) shouldBe false
            isSingleEnglishWord("one two three four five") shouldBe false
            isSingleEnglishWord("hello, world") shouldBe false
            KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_LETTERS shouldBe 32
            KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_TOKENS shouldBe 4

            // 统一入口：按内容分派，中英各自走各的判据
            isShortTranslatableWord("你好") shouldBe true
            isShortTranslatableWord("hello") shouldBe true
            isShortTranslatableWord("你好世界，今天天气不错") shouldBe false
            isShortTranslatableWord("this is a rather long english sentence") shouldBe false
        }

        "两个方向归一到同一个详情页词对（英译汉/汉译英同一个界面）" {
            // 中→英：原文中文当词条、译文英文当释义
            val zhToEn = KeyWordsTranslationState(
                active = true,
                draft = "你好",
                translation = "hello",
                status = KeyWordsTranslationStatus.READY,
                sourceLanguage = "zh",
            )
            meaningEntryQuery(zhToEn) shouldBe MeaningEntryQuery("你好", "hello", sourceIsChinese = true)

            // 英→中：原文英文、译文中文。词条仍是中文、释义仍是英文——
            // 与上面落地到**完全相同的词对**，这就是「同一个界面」的判据。
            val enToZh = KeyWordsTranslationState(
                active = true,
                draft = "hello",
                translation = "你好",
                status = KeyWordsTranslationStatus.READY,
                sourceLanguage = "en",
            )
            meaningEntryQuery(enToZh) shouldBe MeaningEntryQuery("你好", "hello", sourceIsChinese = false)
            meaningEntryQuery(enToZh)!!.chinese shouldBe meaningEntryQuery(zhToEn)!!.chinese
            meaningEntryQuery(enToZh)!!.english shouldBe meaningEntryQuery(zhToEn)!!.english

            // 译文带词性前缀（本地词典 value 的形态）也要能进，且释义剥掉前缀
            val withPos = enToZh.copy(translation = "int. 你好")
            meaningEntryQuery(withPos)?.english shouldBe "hello"
            val enSourceWithPos = enToZh.copy(draft = "int. hello")
            meaningEntryQuery(enSourceWithPos)?.english shouldBe "hello"

            // 非 READY、译文空、任一侧不是「词」都不给详情页
            meaningEntryQuery(enToZh.copy(status = KeyWordsTranslationStatus.WAITING)) shouldBe null
            meaningEntryQuery(enToZh.copy(translation = "")) shouldBe null
            meaningEntryQuery(enToZh.copy(translation = null)) shouldBe null
            meaningEntryQuery(enToZh.copy(translation = "这是一整句中文译文，不该进详情页")) shouldBe null
            meaningEntryQuery(enToZh.copy(draft = "this is a rather long english sentence")) shouldBe null
        }

        "手动翻译的短词能进单词详情页（2026-10-15 用户报障）" {
            val window = File(TRANSLATION_WINDOW).readText()
            // 菜单里要有「查看释义」，启用条件与 openMeaning 共用同一支判据
            window shouldContain "menu.add(0, MENU_OPEN_MEANING, 1, R.string.words_detail)"
            window shouldContain "isEnabled = meaningEntryQuery(state) != null"
            // 控制器入口：两个方向都能进详情页、进完收起翻译条
            window shouldContain "fun openMeaning()"
            window shouldContain "WordLearningActivity.openMeaning("
            window shouldContain "deactivate()"
        }

        "英→中手动翻译也能进单词详情页（2026-10-26 用户报障）" {
            val window = File(TRANSLATION_WINDOW).readText()
            // openMeaning 不再自己判方向/长度，而是走归一函数：
            // 这样「菜单能点」与「点下去真能进」永远是同一套判据。
            window shouldContain "val query = meaningEntryQuery(state) ?: return"
            window shouldContain "query.chinese"
            window shouldContain "query.english"
            // 词典只补音标词性；释义以用户看到的译词为准（共享同一界面）
            window shouldContain "val meaning = query.english"
            // 旧的双分支写法必须彻底消失，否则两个方向还是会落到不同的词对
            window shouldNotContain "headword = chineseWord"
            window shouldNotContain "headword = englishWord"
            window shouldNotContain "if (isZhToEn) \"offline\" else \"cloud\""
        }
    })
