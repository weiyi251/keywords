/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

/**
 * 统计详情「打过的字词」里的一条：词与它在所选区间内的次数。
 *
 * 次数直接取 `input_footprints.useCount`——那张表本来就在记「遇见词」的次数，
 * 这里只是把它按区间筛出来展示，不另起一张表、不存全量输入内容。
 */
internal data class TypedWord(
    val text: String,
    val count: Int,
)

/**
 * 从「遇见词」表里挑出某区间打过的具体字词，供统计详情页展示（2026-11-16）。
 *
 * 为什么用 [InputFootprintEntity] 而不是 [TypingDayEntity]：后者只按日累加字数、
 * 不存具体词；前者是本项目唯一记录「打过哪个词、几次、何时」的表。区间判据与
 * `typing_days` 同源（[learningDay] + [lastDays]），跨零点不会出现两套日期串。
 *
 * 排序：次数降序 → 同次数按最近使用降序 → 再按词字典序。统计页要的是
 * 「这段时间最常打的词」，而不是单纯最近打的词。
 *
 * 不碰 Room、不碰 Android，纯函数，可直接单测。调用方拿到的是 [recent] 的一批
 * 候选（按最近时间截断），本函数只做筛选与排序。
 */
internal fun typedWordsForRange(
    records: List<InputFootprintEntity>,
    range: TypingRange,
    today: String,
    zone: java.util.TimeZone = java.util.TimeZone.getDefault(),
    limit: Int = TYPED_WORD_LIMIT,
): List<TypedWord> {
    if (limit <= 0) return emptyList()
    val dates: Set<String>? =
        when (range) {
            TypingRange.TODAY -> setOf(today)
            TypingRange.WEEK -> lastDays(today, WEEK_WINDOW_DAYS).toSet()
            TypingRange.MONTH -> lastDays(today, MONTH_WINDOW_DAYS).toSet()
            TypingRange.TOTAL -> null
        }
    return records
        .asSequence()
        .filter { it.lastUsedAt != null }
        .filter { dates == null || learningDay(it.lastUsedAt!!, zone) in dates }
        .filter { it.useCount > 0 }
        .sortedWith(
            compareByDescending<InputFootprintEntity> { it.useCount }
                .thenByDescending { it.lastUsedAt }
                .thenBy { it.text },
        )
        .take(limit)
        .map { TypedWord(it.text, it.useCount) }
        .toList()
}

/** 统计详情页一次最多展示多少个字词：再多就抢了柱状图的视觉重心。 */
internal const val TYPED_WORD_LIMIT = 30
