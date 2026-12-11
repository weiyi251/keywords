/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.bilingual

import com.osfans.trime.core.CandidateProto
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.translation.ConfiguredCandidateTranslationRepository
import com.osfans.trime.data.translation.splitTranslationPos
import com.osfans.trime.ime.dependency.InputDependencyManager
import org.kodein.di.instance
import kotlin.math.ceil

private const val TRANSLATION_TEXT_SIZE_RATIO = 0.9f
private const val TRANSLATION_LINE_HEIGHT_RATIO = 1.2f
private const val PHONETIC_TEXT_SIZE_RATIO = 0.72f
private const val PHONETIC_LINE_HEIGHT_RATIO = 1.2f
internal const val UNROLLED_CANDIDATE_COLUMNS = 3
internal const val UNROLLED_CANDIDATE_MIN_HEIGHT_DP = 72
internal const val UNROLLED_CANDIDATE_PHONETIC_HEIGHT_DP = 90
internal const val UNROLLED_CANDIDATE_ACTION_RAIL_WIDTH_DP = 60
internal const val UNROLLED_CANDIDATE_ACTION_HEIGHT_DP = 64
internal const val UNROLLED_CANDIDATE_ACTION_GAP_DP = 6
internal const val UNROLLED_CANDIDATE_START_INDEX = 0
internal const val CANDIDATE_TRANSLATION_MAX_WIDTH_DP = 160

internal fun bilingualTranslationTextSize(
    candidateTextSize: Float,
    commentTextSize: Float,
): Float = maxOf(commentTextSize, candidateTextSize * TRANSLATION_TEXT_SIZE_RATIO)

/**
 * 译文条下方的留白。译文要贴着候选字排，所以富余不能留在它上方，只能留给键盘那一侧。
 */
private const val TRANSLATION_LANE_BOTTOM_GAP_DP = 10

internal fun bilingualTranslationLineHeight(
    textSize: Float,
    configuredHeight: Int,
): Int = maxOf(configuredHeight, ceil(textSize * TRANSLATION_LINE_HEIGHT_RATIO).toInt()) + TRANSLATION_LANE_BOTTOM_GAP_DP

internal fun bilingualPhoneticTextSize(candidateTextSize: Float): Float = candidateTextSize * PHONETIC_TEXT_SIZE_RATIO

internal fun bilingualPhoneticLineHeight(textSize: Float): Int = ceil(textSize * PHONETIC_LINE_HEIGHT_RATIO).toInt()

internal data class CandidateTypography(
    val candidateTextSize: Float,
    val translationTextSize: Float,
    val phoneticTextSize: Float,
)

/**
 * Grow the source lane for accessibility; translation never borrows its height.
 * 余量只留 4dp：这一行多出来的高度全变成候选字与译文之间的空白，8dp 时 20sp 字号会被撑到 34dp。
 */
internal fun candidateSourceRowHeight(configuredHeight: Int, textSizeSp: Float, fontScale: Float): Int = maxOf(configuredHeight, ceil(textSizeSp * fontScale * 1.3f).toInt() + 4)

internal fun resolveCandidateTypography(
    candidateTextSize: Float,
    commentTextSize: Float,
    compactCandidateTextSize: Float? = null,
    compactTranslationTextSize: Float? = null,
    compactPhoneticTextSize: Float? = null,
): CandidateTypography {
    val resolvedCandidateSize = compactCandidateTextSize ?: candidateTextSize
    return CandidateTypography(
        candidateTextSize = resolvedCandidateSize,
        translationTextSize = compactTranslationTextSize
            ?: bilingualTranslationTextSize(resolvedCandidateSize, commentTextSize),
        phoneticTextSize = compactPhoneticTextSize
            ?: bilingualPhoneticTextSize(resolvedCandidateSize),
    )
}

internal data class CandidatePresentation(
    val pos: String?,
    val candidate: CandidateProto,
    val translation: String?,
    /** 没剥词性前缀的原始串。量宽度要用它，因为前缀最终也占这一行的位置。 */
    val rawTranslation: String?,
    val phonetic: String?,
    val revealState: CandidateTranslationRevealState,
    val reserveTranslationLine: Boolean,
    val reservePhoneticLine: Boolean,
)

/**
 * 这一格译词位显示什么：正文 + 词性前缀。
 * 排版端（compact）已经把「取哪一条、要不要因模式藏掉、词书有没有揭示」都判完了，
 * 视图不再自己查第二次库；展开视图没有排版端参与，才直接用词典那条。
 * 词性前缀只配词典那条：整句译文（手动或整句优先）没有词性，不能把上一条的词性套上去。
 */
internal data class TranslationDisplay(val text: String?, val pos: String?)

internal fun translationDisplay(
    fromLayout: Boolean,
    layoutTranslation: String?,
    presentation: CandidatePresentation,
): TranslationDisplay {
    val text = if (fromLayout) layoutTranslation else presentation.translation
    return TranslationDisplay(
        text = text,
        pos = presentation.pos.takeIf { text != null && text == presentation.translation },
    )
}

internal class BilingualCandidatePresenter(
    private val repository: CandidateTranslationRepository,
    private val revealState: () -> CandidateTranslationRevealState = {
        CandidateTranslationRevealState.READY
    },
    private val isPhoneticEnabled: () -> Boolean = { false },
    private val isEnabled: () -> Boolean,
) {
    fun present(candidate: CandidateProto): CandidatePresentation {
        val translationEnabled = isEnabled()
        val phoneticEnabled = translationEnabled && isPhoneticEnabled()
        val state = if (translationEnabled) revealState() else CandidateTranslationRevealState.HIDDEN
        val entry =
            if (state == CandidateTranslationRevealState.READY) {
                repository.lookup(candidate.text)
            } else {
                null
            }
        val parts = entry?.translation?.let { splitTranslationPos(it) }
        return CandidatePresentation(
            candidate = candidate,
            pos = parts?.pos,
            translation = parts?.text,
            rawTranslation = entry?.translation,
            phonetic = entry?.phonetic.takeIf { phoneticEnabled },
            revealState = state,
            reserveTranslationLine = translationEnabled,
            reservePhoneticLine = phoneticEnabled,
        )
    }
}

private fun currentTranslationRevealState(): CandidateTranslationRevealState {
    val controller: CandidateTranslationRevealController by
        InputDependencyManager.getInstance().di.instance()
    return controller.state
}

internal val defaultBilingualCandidatePresenter by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
    BilingualCandidatePresenter(
        repository = ConfiguredCandidateTranslationRepository,
        isEnabled = { AppPrefs.defaultInstance().candidates.bilingualTranslation.getValue() },
        isPhoneticEnabled = { AppPrefs.defaultInstance().candidates.bilingualPhonetic.getValue() },
        revealState = ::currentTranslationRevealState,
    )
}
