/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import com.osfans.trime.R
import com.osfans.trime.data.prefs.PreferenceDelegateEnum
import com.osfans.trime.ime.candidates.bilingual.isSingleLatinWord

enum class CompactCandidateMode(
    override val stringRes: Int,
) : PreferenceDelegateEnum {
    NEVER_FILL(R.string.horizontal_candidate_never_fill),
    AUTO_FILL(R.string.horizontal_candidate_auto_fill),
    ALWAYS_FILL(R.string.horizontal_candidate_always_fill),
}

internal const val COMPACT_ADAPTIVE_TRANSLATION_MAX_WIDTH_DP = 160

enum class CompactTranslationMode(
    override val stringRes: Int,
) : PreferenceDelegateEnum {
    WORD(R.string.compact_translation_mode_word),
    ADAPTIVE(R.string.compact_translation_mode_adaptive),
    SENTENCE_FIRST(R.string.compact_translation_mode_sentence),
}

internal val DEFAULT_COMPACT_TRANSLATION_MODE = CompactTranslationMode.SENTENCE_FIRST

internal data class CompactTranslationHint(
    val text: String,
    val requiredWidth: Int,
)

// 单一拉丁词：西语含 ñ/á 等带音标字母，日语表虽然全是假名（走整句模式），
// 但统一用 isSingleLatinWord 判断比按语言分支更简单，也不会漏掉未来的新语言。
internal fun isCompactSingleWord(translation: String): Boolean = isSingleLatinWord(translation)

internal fun compactTranslationHint(
    mode: CompactTranslationMode,
    translation: String?,
    requiredWidth: Int,
    adaptiveMaximumWidth: Int,
): CompactTranslationHint? {
    val text = translation?.takeIf(String::isNotBlank) ?: return null
    if (mode == CompactTranslationMode.WORD && !isCompactSingleWord(text)) return null
    if (mode == CompactTranslationMode.ADAPTIVE && requiredWidth > adaptiveMaximumWidth) return null
    return CompactTranslationHint(text, requiredWidth.coerceAtLeast(1))
}

/**
 * 格子里要显示的译文。以前译词比格子宽就返回 null（整条译文凭空消失），
 * 现在由排版端把格子加宽到译词的自然宽，所以这里只负责"有没有译文"，不再管宽度。
 */
internal fun compactTranslationTextForCell(hint: CompactTranslationHint?): String? = hint?.text
