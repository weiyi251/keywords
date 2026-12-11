/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

/**
 * 缺省在候选旁挂几个 emoji。
 *
 * 2026-12-08 从 3 下调到 2：用户反馈「表情太多导致候选词显示就少了」。
 * 候选栏一行就那么宽，emoji 每多一格就挤掉一个真正的中文候选；
 * 2 个仍能覆盖最常见的「哭 → 😢 😭」，又给候选词留出位置。
 * 青简缺省是 3，但它的候选条是位图渲染、格子可以任意伸缩，与本项目不同。
 *
 * 0 表示关闭。放在这里而不是 `AppPrefs`，是为了让 `AppPrefs` 只依赖候选包，
 * 与 `DEFAULT_COMPACT_TRANSLATION_MODE` 同一套路。
 */
const val DEFAULT_EMOJI_CANDIDATE_COUNT = 2

/**
 * 只看前几个候选。青简取 5。
 *
 * 为什么不是「所有可见候选」：候选栏一屏能放 8~10 格，后几个词用户要滑动才看得到，
 * 在那里挂 emoji 只会让「滑动之后突然多出一排表情」，而且把真正的中文候选挤出去。
 */
internal const val EMOJI_LOOKAHEAD_CANDIDATES = 5

/**
 * 一个候选词最多挂几个 emoji。
 *
 * 2026-12-12 从 1 改回 3（= 设置项最大值）：之前每词只取 1 个，
 * 「候选旁的 emoji」调到 3 也只显示表里第一个（哭 → 😢，😭/😿 永远出不来），
 * 用户反馈「数量调整没作用 / 之前的哭现在没有了」。现在每个词最多可取 3 个，
 * 默认整栏上限仍是 2（只出 😢😭，不会挤掉候选词），用户主动调到 3 才出满三个。
 *
 * 与 [DEFAULT_EMOJI_CANDIDATE_COUNT]（整栏上限）是两个不同的闸：
 * 只有整栏上限时，第一个词就会把名额全吃掉，后面几个词一个都挂不上。
 */
internal const val EMOJI_MAX_PER_WORD = 3

/**
 * 一条要插进候选栏的 emoji。
 *
 * [afterIndex] 是「挂在第几个候选之后」，注意它不是最终候选栏里的位置——
 * 插入若干条之后下标会整体右移，调用方负责换算（见 `EmojiCandidateSlot`）。
 *
 * [sourceWord] 是被挂的那个候选词，用于上屏时不记学习、以及长按菜单能说清
 * 「这个 emoji 是从哪个词来的」。
 */
internal data class EmojiCandidate(
    val emoji: String,
    val afterIndex: Int,
    val sourceWord: String,
)

/**
 * 算出该给哪些候选挂 emoji。
 *
 * 规则与取舍照青简的候选窗口设计（`docs/design/candidate-ui.md`）：
 *
 * - **只看前 [lookahead] 个候选**。青简取 5。再往后的词用户翻页才看得到，
 *   在那里挂 emoji 只会让候选栏莫名其妙变长。
 * - **每个词最多 [maxEmojiPerWord] 个**，**整栏最多 [maxTotal] 个**。
 *   两个上限都要，因为只有前者时，前 5 个词都能挂 3 个 = 15 条 emoji，
 *   会把真正的中文候选挤出可视区。
 * - **查表失败按「没这个词」处理**。emoji 是锦上添花，不能因为它让整栏候选消失
 *   ——这与项目里「词典读失败降级成空字典、不崩溃」的既有口径一致。
 *
 * 纯函数：不碰 Android、不碰 Rime、没有状态，所以能直接单测。
 */
internal fun buildEmojiCandidates(
    candidates: List<String>,
    lookup: (String) -> List<String>,
    maxEmojiPerWord: Int,
    maxTotal: Int,
    lookahead: Int,
): List<EmojiCandidate> {
    if (maxEmojiPerWord <= 0 || maxTotal <= 0) return emptyList()
    if (candidates.isEmpty()) return emptyList()

    val result = ArrayList<EmojiCandidate>()
    val limit = minOf(lookahead, candidates.size)
    for (index in 0 until limit) {
        if (result.size >= maxTotal) break
        val word = candidates[index]
        if (word.isEmpty()) continue
        // emoji 是可选装饰：查表抛异常、表损坏都只是「这个词没有 emoji」。
        val emojis = runCatching { lookup(word) }.getOrElse { emptyList() }
        if (emojis.isEmpty()) continue
        var added = 0
        for (emoji in emojis) {
            if (added >= maxEmojiPerWord) break
            if (result.size >= maxTotal) break
            if (emoji.isEmpty()) continue
            result.add(EmojiCandidate(emoji = emoji, afterIndex = index, sourceWord = word))
            added++
        }
    }
    return result
}
