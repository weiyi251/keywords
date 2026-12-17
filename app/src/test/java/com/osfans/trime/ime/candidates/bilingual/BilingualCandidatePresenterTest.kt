// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.candidates.bilingual

import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.translation.splitTranslationPos
import com.osfans.trime.ime.candidates.compact.COMPACT_ADAPTIVE_TRANSLATION_MAX_WIDTH_DP
import com.osfans.trime.ime.candidates.compact.COMPACT_CANDIDATE_HORIZONTAL_PADDING_DP
import com.osfans.trime.ime.candidates.compact.COMPACT_CANDIDATE_MAX_WIDTH_DP
import com.osfans.trime.ime.candidates.compact.COMPACT_CANDIDATE_MIN_WIDTH_DP
import com.osfans.trime.ime.candidates.compact.CompactCellWidthMetrics
import com.osfans.trime.ime.candidates.compact.CompactTranslationHint
import com.osfans.trime.ime.candidates.compact.CompactTranslationMode
import com.osfans.trime.ime.candidates.compact.CompactTranslationWidthLimits
import com.osfans.trime.ime.candidates.compact.DEFAULT_COMPACT_TRANSLATION_MODE
import com.osfans.trime.ime.candidates.compact.compactCandidateAvailableWidth
import com.osfans.trime.ime.candidates.compact.compactCandidateCellWidth
import com.osfans.trime.ime.candidates.compact.compactTranslationHint
import com.osfans.trime.ime.candidates.compact.compactTranslationTextForCell
import com.osfans.trime.ime.candidates.compact.fitCompactCandidateRow
import com.osfans.trime.ime.candidates.compact.toCompactCandidateItems
import com.osfans.trime.ime.candidates.unrolled.UnrolledCandidateItem
import com.osfans.trime.ime.candidates.unrolled.sentenceCandidateSpanSize
import com.osfans.trime.ime.candidates.unrolled.toDisplayableUnrolledCandidates
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 一格宽度的唯一算式（CompactCandidateCellWidth.kt）所需的量具，按 dp 原值给：
 * 48 下限 / 候选字上限 / 160 译词上限，三个上限都直接引用生产常量，避免改了常量后测试
 * 还拿旧值自说自话（曾经的 112 上限就是这么脱钩的）。
 * 两种内边距都取 10，等于历史上排版端用的那个 horizontalPadding。
 */
private val cellMetrics = CompactCellWidthMetrics(
    minimumWidth = COMPACT_CANDIDATE_MIN_WIDTH_DP,
    contentMaximumWidth = COMPACT_CANDIDATE_MAX_WIDTH_DP,
    translationMaximumWidth = CANDIDATE_TRANSLATION_MAX_WIDTH_DP,
    contentPadding = 10,
    translationPadding = 10,
)

class BilingualCandidatePresenterTest :
    StringSpec({
        "enabled presenter adds a translation without changing the Rime candidate" {
            val repository = CandidateTranslationRepository {
                if (it == "你好") CandidateTranslationEntry("hello", "/h\u0259\u02c8\u026bo\u028a/") else null
            }
            val candidate = CandidateProto(text = "你好", comment = "nǐ hǎo", label = "1")

            val presentation = BilingualCandidatePresenter(repository) { true }.present(candidate)

            presentation.candidate shouldBe candidate
            presentation.translation shouldBe "hello"
            presentation.phonetic shouldBe null
            candidate.comment shouldBe "nǐ hǎo"
            candidate.label shouldBe "1"
        }

        "disabled presenter does not query or expose translations" {
            var lookupCount = 0
            val repository = CandidateTranslationRepository {
                lookupCount += 1
                CandidateTranslationEntry("unused", "/unused/")
            }
            val candidate = CandidateProto(text = "中国", comment = "", label = "2")

            val presentation = BilingualCandidatePresenter(repository) { false }.present(candidate)

            presentation.translation shouldBe null
            lookupCount shouldBe 0
        }

        "unmapped candidates keep an empty translation" {
            val repository = CandidateTranslationRepository {
                if (it == "你好") CandidateTranslationEntry("hello", null) else null
            }

            val presentation =
                BilingualCandidatePresenter(repository) { true }
                    .present(CandidateProto(text = "未收录", comment = "original", label = "3"))

            presentation.translation shouldBe null
            presentation.candidate.comment shouldBe "original"
        }

        "phonetic display is opt-in and shares the translation lookup" {
            var lookupCount = 0
            val repository = CandidateTranslationRepository {
                lookupCount += 1
                CandidateTranslationEntry("hello", "/h\u0259\u02c8\u026bo\u028a/")
            }
            val candidate = CandidateProto(text = "你好", comment = "", label = "")

            val hidden = BilingualCandidatePresenter(repository, isPhoneticEnabled = { false }) { true }
                .present(candidate)
            val visible = BilingualCandidatePresenter(repository, isPhoneticEnabled = { true }) { true }
                .present(candidate)

            hidden.phonetic shouldBe null
            hidden.reservePhoneticLine shouldBe false
            visible.phonetic shouldBe "/h\u0259\u02c8\u026bo\u028a/"
            visible.reservePhoneticLine shouldBe true
            lookupCount shouldBe 2
        }

        "enabled translation always reserves its line while missing entries stay empty" {
            val presentation = BilingualCandidatePresenter(CandidateTranslationRepository { null }) { true }
                .present(CandidateProto(text = "未收录", comment = "", label = ""))

            presentation.translation shouldBe null
            presentation.reserveTranslationLine shouldBe true
        }

        "translation typography stays just below candidate size" {
            val textSize = bilingualTranslationTextSize(candidateTextSize = 22f, commentTextSize = 10f)

            textSize shouldBe 19.8f
            // 24 是文字本身的一行，再加 10dp 下方留白：译文贴着候选字，富余留给键盘那一侧
            bilingualTranslationLineHeight(textSize, configuredHeight = 12) shouldBe 34
        }

        "候选行高有下限时取字号高，不带上限那 4dp 余量" {
            candidateSourceRowHeight(configuredHeight = 30, textSizeSp = 20f, fontScale = 1f) shouldBe 30
            candidateSourceRowHeight(configuredHeight = 20, textSizeSp = 20f, fontScale = 1f) shouldBe 30
        }

        "keyboard candidate surfaces share the explicit compact typography" {
            resolveCandidateTypography(
                candidateTextSize = 16f,
                commentTextSize = 12f,
                compactCandidateTextSize = 16f,
                compactTranslationTextSize = 12f,
                compactPhoneticTextSize = 10f,
            ) shouldBe CandidateTypography(16f, 12f, 10f)

            resolveCandidateTypography(
                candidateTextSize = 16f,
                commentTextSize = 12f,
            ) shouldBe CandidateTypography(16f, 14.4f, 11.52f)

            maxOf(30 + bilingualTranslationLineHeight(12f, 12), 48) shouldBe 55
            maxOf(
                30 + bilingualTranslationLineHeight(12f, 12) + bilingualPhoneticLineHeight(10f),
                48,
            ) shouldBe 67
        }

        "expanded candidate layout uses a dense three-column grid" {
            UNROLLED_CANDIDATE_COLUMNS shouldBe 3
            UNROLLED_CANDIDATE_MIN_HEIGHT_DP shouldBe 72
            UNROLLED_CANDIDATE_PHONETIC_HEIGHT_DP shouldBe 90
            UNROLLED_CANDIDATE_ACTION_RAIL_WIDTH_DP shouldBe 60
            UNROLLED_CANDIDATE_ACTION_HEIGHT_DP shouldBe 64
            UNROLLED_CANDIDATE_ACTION_GAP_DP shouldBe 6
            UNROLLED_CANDIDATE_START_INDEX shouldBe 0
            CANDIDATE_TRANSLATION_MAX_WIDTH_DP shouldBe 160
        }

        "expanded candidate filtering preserves original Rime indexes" {
            val rareExtensionCharacter = String(Character.toChars(0x2B500))
            val candidates = arrayOf(
                CandidateProto(text = "炼", comment = "", label = ""),
                CandidateProto(text = rareExtensionCharacter, comment = "", label = ""),
                CandidateProto(text = "恋", comment = "", label = ""),
            )

            val visible =
                candidates.toDisplayableUnrolledCandidates(
                    startIndex = 12,
                    presentationVersion = 37,
                )

            visible.map { it.candidate.text } shouldBe listOf("炼", "恋")
            visible.map { it.globalIndex } shouldBe listOf(12, 14)
            visible.map { it.presentationVersion } shouldBe listOf(37L, 37L)
        }

        "compact candidates prioritize complete phrases for explicit pinyin syllables" {
            val candidates = arrayOf(
                CandidateProto(text = "你好", comment = "", label = ""),
                CandidateProto(text = "妳好", comment = "", label = ""),
                CandidateProto(text = "你", comment = "", label = ""),
                CandidateProto(text = "拟", comment = "", label = ""),
                CandidateProto(text = "逆号", comment = "", label = ""),
                CandidateProto(text = "拟好", comment = "", label = ""),
                CandidateProto(text = "你号", comment = "", label = ""),
            )

            val visible = candidates.toCompactCandidateItems(preedit = "ni hao\u2038")

            visible.map { it.candidate.text } shouldBe listOf("你好", "妳好", "逆号", "拟好", "你号", "你", "拟")
            visible.map { it.globalIndex } shouldBe listOf(0, 1, 4, 5, 6, 2, 3)
        }

        "compact phrase priority supports apostrophes and keeps fallback order" {
            val candidates = arrayOf(
                CandidateProto(text = "先", comment = "", label = ""),
                CandidateProto(text = "西安", comment = "", label = ""),
                CandidateProto(text = "现", comment = "", label = ""),
            )

            candidates.toCompactCandidateItems(preedit = "xi'an")
                .map { it.candidate.text } shouldBe listOf("西安", "先", "现")
        }

        "compact candidates prioritize fang zi phrases before single characters" {
            val candidates = arrayOf(
                CandidateProto(text = "房子", comment = "", label = ""),
                CandidateProto(text = "方", comment = "", label = ""),
                CandidateProto(text = "坊子", comment = "", label = ""),
                CandidateProto(text = "房", comment = "", label = ""),
            )

            candidates.toCompactCandidateItems(preedit = "fang zi")
                .map { it.candidate.text } shouldBe listOf("房子", "坊子", "方", "房")
        }

        "compact candidates keep Rime order for one syllable or uncertain input" {
            val candidates = arrayOf(
                CandidateProto(text = "是", comment = "", label = ""),
                CandidateProto(text = "时", comment = "", label = ""),
                CandidateProto(text = "世界", comment = "", label = ""),
            )

            candidates.toCompactCandidateItems(preedit = "shi")
                .map { it.candidate.text } shouldBe listOf("是", "时", "世界")
            candidates.toCompactCandidateItems(preedit = "ni-hao")
                .map { it.candidate.text } shouldBe listOf("是", "时", "世界")
        }

        "compact candidate width is driven by the primary row and clamped" {
            COMPACT_CANDIDATE_MIN_WIDTH_DP shouldBe 48
            COMPACT_CANDIDATE_MAX_WIDTH_DP shouldBe 200
            COMPACT_CANDIDATE_HORIZONTAL_PADDING_DP shouldBe 10

            // 无译词（translationRequiredWidth = 0）时就是旧的那条「自然宽夹进上下限」
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 10,
                translationRequiredWidth = 0,
                primary = false,
            ) shouldBe 48
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = 0,
                primary = false,
            ) shouldBe 64
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 400,
                translationRequiredWidth = 0,
                primary = false,
            ) shouldBe COMPACT_CANDIDATE_MAX_WIDTH_DP
        }

        "三档模式的格子量宽完全一样，只有取哪条译文不同" {
            // 整句优先以前不给普通格让宽（译文挂在整句条上），统一成格内译文后三档共用一套排版
            // 旧的 maximumWidth 参数同时夹候选字和译词，所以这一组两个上限都填 112
            val sharedCapMetrics = cellMetrics.copy(contentMaximumWidth = 112, translationMaximumWidth = 112)
            val hint = CompactTranslationHint("hello world", 150)

            compactCandidateCellWidth(
                metrics = sharedCapMetrics,
                contentWidth = 44,
                translationRequiredWidth = hint.requiredWidth,
                primary = false,
            ) shouldBe 112
            compactCandidateCellWidth(
                metrics = sharedCapMetrics,
                contentWidth = 44,
                translationRequiredWidth = hint.requiredWidth,
                primary = true,
            ) shouldBe 150
            compactCandidateCellWidth(
                metrics = sharedCapMetrics,
                contentWidth = 44,
                translationRequiredWidth = 0,
                primary = false,
            ) shouldBe 64
        }

        "超长首格夹到栏宽：不再比候选栏宽而被右边缘裁掉半截字" {
            val source = "我爱你明天晚上我们一起去吃饭然后去公园散步".repeat(8)
            val candidates = arrayOf(
                CandidateProto(text = source, comment = "", label = ""),
                CandidateProto(text = "我爱你", comment = "", label = ""),
                CandidateProto(text = "我", comment = "", label = ""),
            ).toCompactCandidateItems()
            val cells = fitCompactCandidateRow(candidates, availableWidth = 300) {
                it.candidate.text.length * 20 + 20
            }
            // 2026-12-13：首格自然宽远超栏宽时夹到栏宽；候选字由 Proportional 缩字号兜底，
            // 不再让 RecyclerView 在右边缘把末尾汉字裁掉（用户报「第一个候选词汉字显示不全」）。
            // 后面的格子塞不进剩余空间就留给追加批次（滑到行尾时补上），不丢。
            cells.map { it.width } shouldBe listOf(300)
            cells.first().item.candidate.text shouldBe source
            cells.sumOf { it.width } shouldBe 300
        }

        "译词显示只判一次：排版端给什么就显示什么，展开视图用词典那条" {
            val dictionary = CandidatePresentation(
                pos = "n.",
                candidate = CandidateProto(text = "环境", comment = "", label = ""),
                translation = "environment",
                rawTranslation = "n. environment",
                phonetic = null,
                revealState = CandidateTranslationRevealState.READY,
                reserveTranslationLine = true,
                reservePhoneticLine = false,
            )
            // 展开视图没有排版端参与：高亮与否都显示词典那条（以前高亮格拿到 null，译词整格空着）
            translationDisplay(false, null, dictionary) shouldBe TranslationDisplay("environment", "n.")
            // 排版端给的正是词典那条：词性前缀跟着
            translationDisplay(true, "environment", dictionary) shouldBe TranslationDisplay("environment", "n.")
            // 排版端换成整句译文：没有词性，不能把词典那条的前缀套上去
            translationDisplay(true, "Environmental protection", dictionary) shouldBe
                TranslationDisplay("Environmental protection", null)
            // 排版端判过「这条不显示」（模式过滤掉、或词书还没揭示）→ 视图不许自己再显示一次。
            // 以前宽度依据走另一条判据，会出现格子按译词加宽了、译文却不显示。
            translationDisplay(true, null, dictionary) shouldBe TranslationDisplay(null, null)
        }

        "没有候选或栏宽还没测出来时，不造任何格子" {
            fitCompactCandidateRow(emptyList(), 300) { error("no candidate") } shouldBe emptyList()
            val candidates = arrayOf(CandidateProto(text = "我", comment = "", label = "")).toCompactCandidateItems()
            // 栏宽 0 = RecyclerView 还没测量，这时候排出来的格子必错
            fitCompactCandidateRow(candidates, 0) { error("unmeasured") } shouldBe emptyList()
            fitCompactCandidateRow(candidates, 300) { 48 }.map { it.width } shouldBe listOf(48)
        }

        "source row grows for larger fonts without borrowing the translation lane" {
            candidateSourceRowHeight(48, 22f, 1f) shouldBe 48
            candidateSourceRowHeight(48, 22f, 1.3f) shouldBe 48
            candidateSourceRowHeight(48, 22f, 2f) shouldBe 62
            // 键词主题（30 / 20sp）：字号没放大时不该被下限撑高，多出来的高度就是候选字与译文的空隙
            candidateSourceRowHeight(30, 20f, 1f) shouldBe 30
            candidateSourceRowHeight(30, 20f, 1.5f) shouldBe 43
        }

        "expanded sentence uses a full row only when the first source outgrows a normal cell" {
            sentenceCandidateSpanSize(true, 0, 100, 300, 3) shouldBe 1
            sentenceCandidateSpanSize(true, 0, 101, 300, 3) shouldBe 3
            sentenceCandidateSpanSize(true, 0, 1000, 300, 3) shouldBe 3
            sentenceCandidateSpanSize(true, 0, 101, 900, 3) shouldBe 1
            sentenceCandidateSpanSize(true, 1, 1000, 300, 3) shouldBe 1
            sentenceCandidateSpanSize(false, 0, 1000, 300, 3) shouldBe 1
            sentenceCandidateSpanSize(true, 0, 1000, 0, 3) shouldBe 1
        }

        "compact candidate width excludes the branded and expand controls" {
            compactCandidateAvailableWidth(totalWidth = 360, leadingWidth = 48, trailingWidth = 40) shouldBe 272
            compactCandidateAvailableWidth(totalWidth = 80, leadingWidth = 48, trailingWidth = 40) shouldBe 0
        }

        "译词需要的宽度不改变候选字自然宽的边界" {
            // 窄格：译词 88 把格子撑起来，但候选字那一行的下限 48 没被动过
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 10,
                translationRequiredWidth = 88,
                primary = false,
            ) shouldBe 88
            // 宽格：候选字被夹到上限，比译词的 88 还宽，译词也不反噬自然宽
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 400,
                translationRequiredWidth = 88,
                primary = false,
            ) shouldBe COMPACT_CANDIDATE_MAX_WIDTH_DP
        }

        "候选数由栏宽决定：栏越宽放的格数越多，装不下的那个留给追加批次" {
            val candidates = arrayOf(
                CandidateProto(text = "你好", comment = "", label = ""),
                CandidateProto(text = "妳好", comment = "", label = ""),
                CandidateProto(text = "逆号", comment = "", label = ""),
                CandidateProto(text = "拟好", comment = "", label = ""),
            ).toCompactCandidateItems(preedit = "ni hao")

            // 每格 64：190 宽只放得下 2 格（128），第 3 格要 192 就超了
            fitCompactCandidateRow(candidates, availableWidth = 190) {
                64
            }
                .map { it.item.candidate.text } shouldBe listOf("你好", "妳好")
            // 256 宽正好放满 4 格
            fitCompactCandidateRow(candidates, availableWidth = 256) {
                64
            }
                .map { it.item.candidate.text } shouldBe listOf("你好", "妳好", "逆号", "拟好")
        }

        "行首候选格按自然宽排，但最宽不超过整行" {
            val candidates = arrayOf(
                CandidateProto(text = "这是一个很长的候选词", comment = "", label = ""),
                CandidateProto(text = "你好", comment = "", label = ""),
            ).toCompactCandidateItems()

            // 第一格自然宽 400 超过行宽 260：夹到行宽 260，后面的格子这一屏不再往里塞
            fitCompactCandidateRow(candidates, availableWidth = 260) { item ->
                if (item === candidates.first()) 400 else 64
            }.map { it.width } shouldBe listOf(260)

            // 没超宽时按内容给宽度，不是常驻整行
            fitCompactCandidateRow(candidates, availableWidth = 260) { item ->
                if (item === candidates.first()) 120 else 64
            }.map { it.width } shouldBe listOf(120, 64)
        }

        "栏宽有富余时按译词上限分给首格与次格，排完正好铺满这一行" {
            val candidates = arrayOf(
                CandidateProto(text = "你好", comment = "", label = ""),
                CandidateProto(text = "妳好", comment = "", label = ""),
                CandidateProto(text = "逆号", comment = "", label = ""),
                CandidateProto(text = "拟好", comment = "", label = ""),
                CandidateProto(text = "你号", comment = "", label = ""),
            ).toCompactCandidateItems(preedit = "ni hao")
            val translationLimits = CompactTranslationWidthLimits(
                primaryMinimum = 80,
                primaryMaximum = 100,
                secondaryMaximum = 80,
            )
            val widthOf: (UnrolledCandidateItem) -> Int = { 48 }

            // 150 宽只放得下 3 格（144），剩下的 6 像素补给首格，不留空隙
            val three = fitCompactCandidateRow(candidates, 150, translationLimits, widthOf)
            // 320 宽 5 格全放得下（240），富余 80 先抬首格到 primaryMinimum，再分给次格
            val five = fitCompactCandidateRow(candidates, 320, translationLimits, widthOf)

            three.map { it.width } shouldBe listOf(54, 48, 48)
            five.map { it.width } shouldBe listOf(80, 60, 60, 60, 60)
            three.sumOf { it.width } shouldBe 150
            five.sumOf { it.width } shouldBe 320
        }

        "compact translation pending ready and missing states share preallocated widths" {
            val candidates = arrayOf(
                CandidateProto(text = "鸡", comment = "", label = ""),
                CandidateProto(text = "牛", comment = "", label = ""),
                CandidateProto(text = "扣", comment = "", label = ""),
                CandidateProto(text = "纽", comment = "", label = ""),
            ).toCompactCandidateItems()
            val limits = CompactTranslationWidthLimits(80, 100, 80)
            val widthOf: (UnrolledCandidateItem) -> Int = { 52 }

            val pending = fitCompactCandidateRow(candidates, 320, limits, widthOf)
            val ready = fitCompactCandidateRow(candidates, 320, limits, widthOf)
            val missing = fitCompactCandidateRow(candidates, 320, limits, widthOf)

            pending.map { it.width } shouldBe ready.map { it.width }
            ready.map { it.width } shouldBe missing.map { it.width }
        }

        "compact translation defaults to sentence first while explicit word mode stays lexical" {
            DEFAULT_COMPACT_TRANSLATION_MODE shouldBe CompactTranslationMode.SENTENCE_FIRST

            listOf("chicken", "Computer", "good-looking", "don't", "rock’n’roll").forEach { translation ->
                compactTranslationHint(
                    mode = CompactTranslationMode.WORD,
                    translation = translation,
                    requiredWidth = 88,
                    adaptiveMaximumWidth = 160,
                )?.text shouldBe translation
            }
            listOf("no problem", "input method", "-broken", "broken-").forEach { translation ->
                compactTranslationHint(
                    mode = CompactTranslationMode.WORD,
                    translation = translation,
                    requiredWidth = 88,
                    adaptiveMaximumWidth = 160,
                ) shouldBe null
            }
        }

        "比格子宽的译词不再被藏掉，交给候选格换行显示" {
            val hint = compactTranslationHint(
                mode = CompactTranslationMode.WORD,
                translation = "extraordinary",
                requiredWidth = 116,
                adaptiveMaximumWidth = 160,
            )

            compactTranslationTextForCell(hint) shouldBe "extraordinary"
        }

        "adaptive mode reserves real phrase width and rejects explanations over 160dp" {
            COMPACT_ADAPTIVE_TRANSLATION_MAX_WIDTH_DP shouldBe 160
            val phrase = compactTranslationHint(
                mode = CompactTranslationMode.ADAPTIVE,
                translation = "no problem",
                requiredWidth = 124,
                adaptiveMaximumWidth = 160,
            )
            val tooLong = compactTranslationHint(
                mode = CompactTranslationMode.ADAPTIVE,
                translation = "an explanation that cannot fit",
                requiredWidth = 176,
                adaptiveMaximumWidth = 160,
            )

            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = phrase?.requiredWidth ?: 0,
                primary = false,
            ) shouldBe 124
            tooLong shouldBe null
        }

        "单词模式也先把格子加宽到译词宽度，超过上限才让换行" {
            // 用户要的是「能一行显示全就显示全」：以前只有自适应模式会为译文让宽，
            // 单词模式按固定的 8~10 个字母预算给格子，"n. environment" 这种就被挤成两行。
            val word = compactTranslationHint(
                mode = CompactTranslationMode.WORD,
                translation = "environment",
                requiredWidth = 110,
                adaptiveMaximumWidth = 160,
            )
            val monster = compactTranslationHint(
                mode = CompactTranslationMode.WORD,
                translation = "pneumonoultramicroscopicsilicovolcanoconiosis",
                requiredWidth = 420,
                adaptiveMaximumWidth = 160,
            )

            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = word?.requiredWidth ?: 0,
                primary = false,
            ) shouldBe 110
            // 上限之外不再无限加宽，否则一个长单词就能把整行候选吃掉，剩下的交给两行换行
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = monster?.requiredWidth ?: 0,
                primary = false,
            ) shouldBe 160
        }

        "高亮格为格内译词加宽，整句译文再长也不被 160dp 夹住" {
            // 用户口径：手动翻译后高亮框「和正常翻译的时候一样」先自动变宽，装不下才换行。
            // 160dp 上限是给普通格子的短译词设计的，高亮格交给排版端夹到整行。
            val word = compactTranslationHint(
                mode = CompactTranslationMode.WORD,
                translation = "environment",
                requiredWidth = 110,
                adaptiveMaximumWidth = 160,
            )
            val monster = compactTranslationHint(
                mode = CompactTranslationMode.WORD,
                translation = "pneumonoultramicroscopicsilicovolcanoconiosis",
                requiredWidth = 420,
                adaptiveMaximumWidth = 160,
            )
            val sentence = compactTranslationHint(
                mode = CompactTranslationMode.SENTENCE_FIRST,
                translation = "What a nice day today",
                requiredWidth = 260,
                adaptiveMaximumWidth = 160,
            )

            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = word?.requiredWidth ?: 0,
                primary = true,
            ) shouldBe 110
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = monster?.requiredWidth ?: 0,
                primary = true,
            ) shouldBe 420
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = sentence?.requiredWidth ?: 0,
                primary = true,
            ) shouldBe 260
            // 反例：高亮格没有译词时宽度不动
            compactCandidateCellWidth(
                metrics = cellMetrics,
                contentWidth = 44,
                translationRequiredWidth = 0,
                primary = true,
            ) shouldBe 64
        }

        "自适应短语各取自然宽，globalIndex 不因排版被改动" {
            val candidates = arrayOf(
                CandidateProto(text = "没关系", comment = "", label = ""),
                CandidateProto(text = "输入法", comment = "", label = ""),
                CandidateProto(text = "你好", comment = "", label = ""),
                CandidateProto(text = "中国", comment = "", label = ""),
            ).toCompactCandidateItems()
            val requiredWidths = mapOf(0 to 132, 1 to 128, 2 to 80, 3 to 80)

            val cells = fitCompactCandidateRow(candidates, availableWidth = 420) { item ->
                compactCandidateCellWidth(
                    metrics = cellMetrics,
                    contentWidth = 44,
                    translationRequiredWidth = compactTranslationHint(
                        mode = CompactTranslationMode.ADAPTIVE,
                        translation = "phrase",
                        requiredWidth = requiredWidths.getValue(item.globalIndex),
                        adaptiveMaximumWidth = 160,
                    )?.requiredWidth ?: 0,
                    primary = false,
                )
            }

            // 四格自然宽 132+128+80+80 = 420，栏宽正好装下：每格取自己的自然宽，
            // globalIndex 不被排版过程改动。栏宽不够时从后往前截断，见「候选数由栏宽决定」那一例
            cells.map { it.item.globalIndex } shouldBe listOf(0, 1, 2, 3)
            cells.map { it.width } shouldBe listOf(132, 128, 80, 80)
        }

        "compact monolingual layout does not reserve translation width" {
            val candidates = arrayOf(
                CandidateProto(text = "你好", comment = "", label = ""),
                CandidateProto(text = "妳好", comment = "", label = ""),
                CandidateProto(text = "逆号", comment = "", label = ""),
            ).toCompactCandidateItems()

            fitCompactCandidateRow(candidates, availableWidth = 320) {
                64
            }.map { it.width } shouldBe listOf(64, 64, 64)
        }

        "compact candidates skip invisible rare characters and preserve global indexes" {
            val rareExtensionCharacter = String(Character.toChars(0x2B500))
            val candidates = arrayOf(
                CandidateProto(text = "网页", comment = "", label = ""),
                CandidateProto(text = rareExtensionCharacter, comment = "", label = ""),
                CandidateProto(text = "王爷", comment = "", label = ""),
                CandidateProto(text = "王业", comment = "", label = ""),
            )

            val visible = candidates.toCompactCandidateItems(preedit = "wang ye")

            visible.map { it.candidate.text } shouldBe listOf("网页", "王爷", "王业")
            visible.map { it.globalIndex } shouldBe listOf(0, 2, 3)
        }

        "带词性前缀的译词不能从候选格里消失" {
            // CandidateItemUi 渲染前会拿 presentation.translation（已剥掉词性前缀）和格子文本比对，
            // 两边必须是同一份正文。喂原始串的话 "int. hello" != "hello"，译词被静默丢掉，
            // 而白名单里没有的 "phr." 反而能显示——看起来就像随机丢译词。
            val raw = "int. hello"
            val body = splitTranslationPos(raw).text
            val hint = compactTranslationHint(
                mode = CompactTranslationMode.ADAPTIVE,
                translation = body,
                requiredWidth = 90,
                adaptiveMaximumWidth = 416,
            )
            compactTranslationTextForCell(hint) shouldBe body

            val hintBuilder = File(
                "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt",
            ).readText().between("private fun translationHintFor", "private fun prioritizedPreedit")
            // 宽度依据与显示内容同源：都从 presentation 取。
            // 排版端不再自己查库、也不再自己切词性前缀，两处判据不一致的 bug 就没法回来。
            hintBuilder shouldContain "presentation.rawTranslation?.let(::translationRequiredWidth)"
            hintBuilder shouldContain "translation = presentation.translation"
            hintBuilder shouldNotContain "ConfiguredCandidateTranslationRepository.lookup"
            hintBuilder shouldNotContain "splitTranslationPos"
            // 宽度仍按含前缀的原始串量，因为前缀最终也要占这一行的位置
            hintBuilder shouldContain "translationTextPaint.measureText(raw)"
        }

        "复用候选格要先按本格宽度排版，否则汉字被切掉半个" {
            // candidateContentViewport 是 MATCH_PARENT，测量值永远滞后一轮布局；
            // 只要 bind 顺序反了，本格排版用的就是上一格留下的宽度，文字居中后右边缘被裁。
            val bind = File(
                "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateViewAdapter.kt",
            ).readText().between("override fun onBindViewHolder", "override fun getItemCount")
            val widthAssignedAt = bind.indexOf("holder.ui.root.updateLayoutParams")
            val renderedAt = bind.indexOf("holder.ui.updateCompact(")
            (widthAssignedAt in 0 until renderedAt) shouldBe true

            val viewport = File(
                "src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt",
            ).readText().between("private fun updateCandidateViewport", "val sourceWidth")
            viewport shouldContain "root.layoutParams.width"
            viewport shouldNotContain "val width = candidateContentViewport.width"
        }
    })

private fun String.between(start: String, end: String): String = substringAfter(start).substringBefore(end)
