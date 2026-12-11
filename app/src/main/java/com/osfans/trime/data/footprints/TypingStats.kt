/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

/**
 * 一次上屏该怎么算字数。
 *
 * 用户要的是「今日打字数与英文词」，参考青简的首页统计卡
 * （[青简文档](https://qingjian.app/docs/platforms/android-settings)：
 * 「首页上方是今日字数（附英文词数）」）。这里定三条规则：
 *
 * 1. **汉字按个算**：一段上屏文本里有几个汉字就算几个字。
 * 2. **英文按词算**：连续的拉丁字母算一个词（`hello world` 是 2 个词），
 *    不是按字母数——按字母数会让打一行英文看起来像打了 60 个字，与中文不可比。
 * 3. **标点、数字、空白都不算**：它们不是「打字量」。
 *
 * 纯函数，不碰 Room、不碰 Android，所以能直接单测。
 */
internal fun countTyped(
    text: String,
    result: TypingCount = TypingCount(),
): TypingCount {
    if (text.isEmpty()) return result
    var hanzi = result.hanzi
    var words = result.words
    var inWord = false
    // 不用 String.codePoints()：minSdk 23 且未开 desugaring（HANDOFF 踩坑：
    // AssociationModel 就是因为这个自己写了码点遍历）。
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        i += Character.charCount(cp)
        when {
            isHan(cp) -> {
                hanzi++
                inWord = false
            }
            isLatinLetter(cp) -> {
                // 连续字母才开始一个新词，`ab` 只算 1 个，不是 2 个。
                if (!inWord) {
                    words++
                    inWord = true
                }
            }
            else -> inWord = false
        }
    }
    return TypingCount(hanzi = hanzi, words = words)
}

/** 一次统计的累加结果。字段可变是为了让 [countTyped] 能原地累加，避免每键建对象。 */
internal data class TypingCount(
    val hanzi: Int = 0,
    val words: Int = 0,
) {
    operator fun plus(other: TypingCount): TypingCount = TypingCount(hanzi + other.hanzi, words + other.words)
}

/**
 * 汉字判定。只认基本区 + 扩展 A + 兼容区：
 * 扩展 B 之后的罕用字打出来的概率极低，而那些码点范围判错会把 emoji 算成汉字。
 */
internal fun isHan(codePoint: Int): Boolean =
    codePoint in 0x4E00..0x9FFF ||
        codePoint in 0x3400..0x4DBF ||
        codePoint in 0xF900..0xFAFF

/** 拉丁字母（含重音扩展，`café` 里的 é 不该断开词）。 */
internal fun isLatinLetter(codePoint: Int): Boolean =
    codePoint in 'a'.code..'z'.code ||
        codePoint in 'A'.code..'Z'.code ||
        codePoint in 0x00C0..0x024F

/**
 * 这次上屏要不要计入打字统计。
 *
 * 与「遇见词」那套（[InputFootprintPolicy]）**刻意分开**：那套要求词有译词才记，
 * 而这套是纯字数统计，不认识的字也要算——否则用户打了一天没命中词典的字，
 * 首页仍然显示 0。
 *
 * 但密码框与 `IME_FLAG_NO_PERSONALIZED_LEARNING` 一律不记，这条与既有口径一致。
 */
internal fun shouldCountTyping(
    inputType: Int,
    imeOptions: Int,
): Boolean = InputFootprintPolicy.canRecord(inputType, imeOptions)
