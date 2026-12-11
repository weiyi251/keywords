/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

/**
 * 「这一帧屏幕上挂着哪几条 emoji」——按下标取回。
 *
 * ## 为什么要单独存一份
 *
 * emoji 格子带的是哨兵下标（[emojiIndexFor]），点选时只能从下标反解出
 * 「这是第几条 emoji」，拿不到 emoji 本身。候选栏渲染时算出这一帧的
 * [EmojiCandidate] 列表，必须记下来，点选时才能对上号。
 *
 * 这里刻意用**单槽快照**而不是队列：候选栏每次重排都会覆盖它，
 * 一帧只对应一份。若用队列，快速打字时会攒下过期快照，
 * 用户点到的 emoji 可能是上一帧的——那是静默上屏错内容的 bug。
 *
 * 与候选渲染同线程写、点选时读，两边都在主线程/同一个 rime 任务里，
 * 用 `@Volatile` + 整体替换（不原地修改）保证读到的是完整的一份。
 */
internal object EmojiCandidateRegistry {
    @Volatile
    private var current: List<EmojiCandidate> = emptyList()

    /** 渲染一帧时调用，覆盖上一帧。空列表等同清空。 */
    fun update(candidates: List<EmojiCandidate>) {
        current = candidates
    }

    /** 当前这一帧是否挂过 emoji。 */
    fun hasAny(): Boolean = current.isNotEmpty()

    /** 按哨兵下标取 emoji；不是 emoji 下标或已过期时返回 null。 */
    fun emojiAt(globalIndex: Int): String? {
        val position = emojiPositionFromIndex(globalIndex)
        if (position < 0) return null
        return current.getOrNull(position)?.emoji
    }

    /** 清空（清屏、关栏、切换输入法时调用）。 */
    fun clear() {
        current = emptyList()
    }
}
