/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import com.osfans.trime.core.CandidateProto
import com.osfans.trime.ime.candidates.emoji.EMOJI_INDEX_BASE
import com.osfans.trime.ime.candidates.unrolled.UnrolledCandidateItem

/**
 * 联想词的哨兵下标。
 *
 * 联想词不是 Rime 候选，不能把它的 `globalIndex` 交给 `selectCandidate()`；
 * 它也不能挤进 Rime 分页的续接下标。这里给它一段独立负数区间：
 * `[-100, -999]`，emoji 从 -1000 起，`CandidateViewHolder.idx` 缺省是 -1。
 * 三者在点选与长按时可以一眼分开，互不顶歪。
 */
internal const val ASSOCIATION_INDEX_BASE = -100

internal fun isAssociationCandidateIndex(globalIndex: Int): Boolean =
    globalIndex <= ASSOCIATION_INDEX_BASE && globalIndex > EMOJI_INDEX_BASE

internal fun associationIndexFor(position: Int): Int = ASSOCIATION_INDEX_BASE - position

/** 非联想下标返回 -1，和 emoji 的反解保持同一口径。 */
internal fun associationPositionFromIndex(globalIndex: Int): Int =
    if (isAssociationCandidateIndex(globalIndex)) ASSOCIATION_INDEX_BASE - globalIndex else -1

/**
 * 把联想文本编成和普通候选完全同构的格子。
 *
 * 复用 [UnrolledCandidateItem] 与 [CandidateProto] 是为了让联想词走同一套
 * 宽度测量、译词展示和 CandidateItemUi 渲染，不再另做一个「联想按钮条」。
 */
internal fun associationCandidateItems(
    texts: List<String>,
    presentationVersion: Long = 0L,
): List<UnrolledCandidateItem> = texts.mapIndexed { index, text ->
    UnrolledCandidateItem(
        globalIndex = associationIndexFor(index),
        candidate = CandidateProto(text = text, comment = "", label = ""),
        presentationVersion = presentationVersion,
    )
}
