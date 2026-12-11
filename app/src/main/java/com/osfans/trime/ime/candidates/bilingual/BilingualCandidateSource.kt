/*
 * SPDX-FileCopyrightText: 2025 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.bilingual

import com.osfans.trime.R
import com.osfans.trime.data.prefs.PreferenceDelegateEnum

/**
 * 候选译词的来源。
 *
 * 每种来源对应一个随包资产，文件名由 [assetName] 给出。切换来源会重新 mmap 词典，
 * 因此词典在进程内按来源缓存，切换只做一次映射，不重复读盘。
 *
 * CC_CEDICT 是原版随包的中→英词典；QINGJIAN_EN 来自
 * `app/dictionary/qingjian-glossary/glossary-en.tsv`（LLM 生成，词性前缀按原文留在
 * 译文字段里，由展示层拆分），由 `tools/glossary_to_hhdict.py` 转成同一份 `.hhdict` 容器。
 * 西语/日语两档已按需求删除（云翻译也只支持中英）。
 */
enum class BilingualCandidateSource(
    override val stringRes: Int,
    val assetName: String,
) : PreferenceDelegateEnum {
    /** 青简英语：23.2 万条，含动词短语；对随包万象词表的加权覆盖率约 47%，高于 CC-CEDICT 的 35%。 */
    QINGJIAN_EN(R.string.bilingual_source_qingjian_en, "bilingual_qingjian_en.hhdict"),

    /** 原版 CC-CEDICT：12.5 万条，词典释义，无词频概念。 */
    CC_CEDICT(R.string.bilingual_source_cc_cedict, "bilingual_zh_en.hhdict"),
}

internal val DEFAULT_BILINGUAL_SOURCE = BilingualCandidateSource.QINGJIAN_EN

/**
 * 判断译词是否为「单一拉丁词」。
 *
 * 候选栏用这个决定译词能否内嵌在中文格子里，放不下就退回整句译词条。
 * 青简数据里 31% 是单词、69% 是短语，所以短语必须能走整句模式，
 * 否则 over ten thousand 这类常用短语会挤坏候选栏排版。
 */
private val SINGLE_LATIN_WORD = Regex("[A-Za-zÀ-ÿĀ-ſ]+(?:['’-][A-Za-zÀ-ÿĀ-ſ]+)*")

internal fun isSingleLatinWord(translation: String): Boolean = SINGLE_LATIN_WORD.matches(translation)
