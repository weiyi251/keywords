/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import com.osfans.trime.core.CandidateProto

/**
 * 把 emoji 织进候选栏的格子列表。
 *
 * ## 为什么需要「按全局下标换算」
 *
 * `afterIndex` 是按**候选页内序号**数的（0 = 第一个候选），而格子里带的
 * `UnrolledCandidateItem.globalIndex` 是**全局**的：首屏是 0、1、2…，
 * 追加批次从 16 起（`CANDIDATE_LOAD_BATCH`）。
 *
 * 两者直接比对会让第 2 批的 emoji 挂空（16 ≠ 0）或挂错词，而且**不报错**。
 * 所以这里统一以「首格的全局下标」为基准做减法——首屏基准是 0，追加批次
 * 基准仍是首屏首格，于是 `afterIndex` 恒落在首屏范围内，追加批次天然不挂 emoji。
 * 这正好是我们要的：emoji 只配前几个候选。
 *
 * 纯函数，`cells` 里只会有真实候选（emoji 格子是本次织入的产物，不会再被喂回来）。
 */
internal fun <T> weaveEmojiCells(
    cells: List<T>,
    emojis: List<EmojiCandidate>,
    globalIndex: (T) -> Int,
    emojiCell: (proto: CandidateProto, slot: Int) -> T,
): List<T> {
    if (emojis.isEmpty() || cells.isEmpty()) return cells
    val base = globalIndex(cells.first())
    val byAnchor = emojis.groupBy { it.afterIndex }
    val result = ArrayList<T>(cells.size + emojis.size)
    var slotPosition = 0
    cells.forEach { cell ->
        result += cell
        val attached = byAnchor[globalIndex(cell) - base] ?: return@forEach
        for (emoji in attached) {
            result +=
                emojiCell(
                    CandidateProto(text = emoji.emoji, comment = "", label = ""),
                    emojiIndexFor(slotPosition),
                )
            slotPosition++
        }
    }
    return result
}
