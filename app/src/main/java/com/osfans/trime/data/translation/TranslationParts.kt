/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.translation

/**
 * 青简释义表允许译词携带词性前缀（如 "v. chew"），词典容器按原文保留。
 * 展示层负责拆分：词性单独渲染在译词左侧，不带前缀的文本照常参与校验与朗读。
 */
data class TranslationParts(
    val pos: String?,
    val text: String,
)

/** 与 tools/glossary_to_hhdict.py 的 PART_OF_SPEECH 保持一致的词性写法。 */
private val TRANSLATION_POS_PREFIX = Regex("^([a-z]{1,6}\\.)\\s+(.+)$")

/**
 * 白名单，避免把 "e.g. …" 这类正常文本误判成词性。
 * phr / m / part 是青简表里实际出现的写法（短语、阳性名词、助词），
 * 漏掉会让约 7.9 万条译词把前缀粘在正文里，既显示不对也匹配不上词书。
 */
private val TRANSLATION_POS_WORDS =
    setOf("n", "v", "vi", "vt", "adj", "adv", "prep", "conj", "pron", "int", "num", "art", "aux", "det", "abbr", "phr", "m", "part")

fun splitTranslationPos(translation: String): TranslationParts {
    val match = TRANSLATION_POS_PREFIX.find(translation) ?: return TranslationParts(null, translation)
    val word = match.groupValues[1].removeSuffix(".")
    if (word !in TRANSLATION_POS_WORDS) return TranslationParts(null, translation)
    val text = match.groupValues[2].trim()
    if (text.isEmpty()) return TranslationParts(null, translation)
    return TranslationParts(match.groupValues[1], text)
}

/** 去掉词性前缀，用于朗读、保存词本等只接受纯英文文本的场合。 */
fun stripTranslationPos(translation: String): String = splitTranslationPos(translation).text

/**
 * 候选格下滑时要替用户填进编辑框的文本：这一格显示的那条译词正文，不带词性。
 * 没有译词、或剥掉前缀后只剩空白时返回 null，调用方据此什么都不做。
 */
fun candidateSwipeCommitText(displayed: String?): String? = displayed?.let { stripTranslationPos(it).trim() }?.takeIf { it.isNotEmpty() }
