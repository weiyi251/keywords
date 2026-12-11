/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

/**
 * 把 emoji 织进候选序列：每个 emoji 紧跟在它对应的候选词之后。
 *
 * ## 为什么是「织入格子」而不是「改候选列表」
 *
 * 候选列表（`Candidates.Bulk`）里的下标同时被**点选**和**分页**消费，见
 * [EmojiCandidateSlot] 的注释。emoji 一旦混进那个数组，`loadMoreStartIndex`
 * 就会算错下一批起点——表现是「翻页时候选漏词或重复」，而且**不报错**。
 *
 * 所以这里只在**渲染层**织：候选列表原封不动，emoji 作为额外格子插在中间，
 * 各自带负数下标。点选时负数下标走「直接上屏 emoji」的分支。
 *
 * ## 为什么 emoji 排在对应词**后面**
 *
 * 青简的口径（`candidate-ui.md`）是「emoji 紧跟在那个词后面，右侧标注对应的词」。
 * 放前面会把第一个候选（用户最常选的那个）挤到第二格，改变肌肉记忆——这在本项目
 * 属于不可接受的回归（`PRODUCT.md`：保留顺畅的中文输入）。
 *
 * 纯函数，输入输出都是不可变列表，直接单测。
 */
internal fun <T> weaveEmojiCandidates(
    candidates: List<T>,
    emojis: List<EmojiCandidate>,
    emojiItem: (EmojiCandidate, slot: Int) -> T,
): List<T> {
    if (emojis.isEmpty() || candidates.isEmpty()) return candidates
    // 按 afterIndex 分组，保持 emojis 自身的顺序（生成端已定优先级）。
    val byAnchor = emojis.groupBy { it.afterIndex }
    val result = ArrayList<T>(candidates.size + emojis.size)
    var slotPosition = 0
    candidates.forEachIndexed { index, candidate ->
        result += candidate
        val attached = byAnchor[index] ?: return@forEachIndexed
        for (emoji in attached) {
            result += emojiItem(emoji, emojiIndexFor(slotPosition))
            slotPosition++
        }
    }
    return result
}

/**
 * 这一屏的 emoji 是否该显示。
 *
 * 三条都要满足，缺一条就会出现「用户没打过中文却在候选栏看到表情」：
 * - 有候选（`candidates` 非空）——没候选时栏里是工具栏，塞 emoji 无处可挂；
 * - 不在英文直通态——英文词表命中时挂 emoji 会把英文候选挤走；
 * - 上面已经组过句（`composing`）——这是青简的口径：emoji 属于「打中文时顺便」，
 *   不是在空编辑器里刷表情。
 */
internal fun shouldOfferEmojiCandidates(
    candidates: List<Any>,
    composing: Boolean,
): Boolean = candidates.isNotEmpty() && composing
