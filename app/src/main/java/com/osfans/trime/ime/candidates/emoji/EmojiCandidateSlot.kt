/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

/**
 * emoji 格子的哨兵下标。
 *
 * ## 为什么需要哨兵而不是真下标
 *
 * 候选栏的 `globalIndex` 有两个消费方，都不允许被 emoji 顶歪：
 *
 * 1. **点选**：`selectCandidateFromPresentation(globalIndex)` 直接把它交给 Rime 的
 *    `selectCandidate(idx)`。emoji 不是 Rime 的候选，传任何真实下标进去都会选错词。
 * 2. **分页**：`loadMoreStartIndex()` 用 `base.maxOf { globalIndex } + 1` 算下一批起点。
 *    若 emoji 占用了真实下标，下一批会从错误的位置开始，**候选会漏词或重复**。
 *
 * 所以 emoji 格子一律带负数下标：它天然小于任何真实候选下标，`maxOf` 不会被抬高，
 * 而点选路径一看到负数就知道「这是 emoji，直接上屏，别问 Rime」。
 *
 * ## 为什么不是 -1 起步
 *
 * `CandidateViewHolder.idx` 的默认值就是 `-1`，用它当哨兵会和「还没绑定的格子」
 * 撞车。这里从 [EMOJI_INDEX_BASE] 往下减，与那个默认值明确分开。
 */
internal const val EMOJI_INDEX_BASE = -1000

/** 这个下标是不是 emoji 格子。点选与长按都靠它分流。 */
internal fun isEmojiCandidateIndex(globalIndex: Int): Boolean = globalIndex <= EMOJI_INDEX_BASE

/**
 * 把一个 [EmojiCandidate] 编成唯一的下标。
 *
 * 同一帧内 [EmojiCandidate] 的顺序是稳定的（由 [buildEmojiCandidates] 决定），
 * 所以「第几条 emoji」本身就是稳定标识。反解见 [emojiPositionFromIndex]。
 */
internal fun emojiIndexFor(position: Int): Int = EMOJI_INDEX_BASE - position

/** 从哨兵下标反解「这是第几条 emoji」，非 emoji 下标返回 -1。 */
internal fun emojiPositionFromIndex(globalIndex: Int): Int = if (isEmojiCandidateIndex(globalIndex)) EMOJI_INDEX_BASE - globalIndex else -1
