/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

import com.osfans.trime.ime.keywords.isPasswordInputType

/**
 * 自动联想（下一词预测）的纯逻辑层。
 *
 * 数据来自用户自己的上屏历史：每上屏一次就记下「前一个词 → 这次上屏的词」这一对，
 * 下次再打同一个前词时，按**用户自己**的搭配频次给出后继。
 * 全程离线、不读剪贴板、不上传，符合产品「离线优先」的定位。
 *
 * 这个文件刻意不碰 Android 与数据库，全部是纯函数，方便直接单测。
 *
 * ⚠️ 本项目 minSdk = 21 且未开 core library desugaring，所以 `String.codePoints()`（API 24）
 * 与 `java.util.function` 系列都不可用，码点遍历一律走 [codePointsOf] 这个自实现。
 */

/** 一次可点击的联想建议。 */
internal data class AssociationSuggestion(
    val text: String,
    /** 来源标记：用户自己的历史搭配、内置常用搭配、静态词表，或英文词条补全。 */
    val kind: Kind = Kind.HISTORY,
    /**
     * 补全型建议要替换掉的前缀；null 表示「追加型」，直接把 [text] 接在光标后。
     *
     * 中文联想天然是追加（打「天」补「气」）；英文补全必须是替换（打 `git` 出 `GitHub`，
     * 选中后是 `GitHub` 而不是 `gitGitHub`）。两种语义差别只在点击上屏这一步。
     */
    val completionPrefix: String? = null,
) {
    enum class Kind {
        HISTORY,
        BUILTIN,
        COMPLETION,
    }
}

/**
 * 可以单独充当联想键的符号（打完它就该给出后继）。
 *
 * 常规规则把标点、符号一律当句读边界（见 [isPunctuationOrSymbol]），但 `@` 本身就是
 * 用户想接着补全的对象：打完 `@` 期待 `qq.com`、`163.com`。这里只放 `@`——
 * 逗号、句号、问号仍然打断上下文，中文句读的语义不能被这条特例改掉。
 */
internal val ASSOCIATION_SYMBOL_KEYS: Set<String> = setOf("@")

/**
 * 单个上屏词的归一化上限（码点）。
 *
 * 超过这个长度的上屏内容（整句、粘贴的长文本、网址）不参与统计：它们既不是「词」，
 * 又会把词表撑爆。取 12 是因为常见中文词最长 4 字，留出「一个短语」的余量。
 */
internal const val ASSOCIATION_MAX_TOKEN_CODE_POINTS = 12

/** 同一前词最多留几条后继，防止单个高频词把自己的搭配挤满整张表。 */
internal const val ASSOCIATION_MAX_SUCCESSORS_PER_PREFIX = 8

/** 一张联想表最多保留多少条「前词 → 后继」记录，超出按最久未用淘汰。 */
internal const val ASSOCIATION_MAX_PAIR_ROWS = 2000

/**
 * 联想候选最多同时给几条。
 *
 * 2026-12-09 从 3 调到 5：改成候选栏内联展示后，一栏本来就能放下更多格；
 * 静态词表也保证了常见前词有足够候选，少一条反而像「联想没出来」。
 * 同日再调到 8：中文词表覆盖到近五万前缀后，5 条常常只露出最常见的几个虚词搭配，
 * 用户感知仍是「联想太少」；栏本身可横向滑动，多给几条不挤掉正常候选。
 */
internal const val ASSOCIATION_SUGGESTION_LIMIT = 8

/**
 * 取光标前多少字符作为联想上下文。
 *
 * 取长一点是为了能正确取出「最后一个词」，但有上限——`getTextBeforeCursor` 传超大值
 * 在大文本编辑器里会明显卡顿，而联想只需要末尾一个词。
 */
internal const val ASSOCIATION_CONTEXT_CHARS = 32

/**
 * 把字符串拆成码点，供 minSdk 21 使用（`String.codePoints()` 要 API 24）。
 *
 * 用 `codePointAt` 逐位前进，代理对会被正确合并成一个码点。
 */
internal fun codePointsOf(text: String): IntArray {
    val out = ArrayList<Int>(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        out.add(cp)
        i += Character.charCount(cp)
    }
    return out.toIntArray()
}

/** 字符数按码点算（不是 UTF-16 长度），emoji 与生僻字才不会被算成两个。 */
internal fun codePointCountOf(text: String): Int {
    var count = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        i += Character.charCount(cp)
        count++
    }
    return count
}

/**
 * 是不是「标点或符号」——即不该单独当作一个词的东西。
 *
 * 判据用 [Character.getType] 的标准 Unicode 分类，覆盖中英文标点、货币符号、
 * 数学符号、emoji（SURROGATE/OTHER_SYMBOL）等，比枚举字符集可靠。
 */
internal fun isPunctuationOrSymbol(codePoint: Int): Boolean = when (Character.getType(codePoint)) {
    Character.CONNECTOR_PUNCTUATION.toInt(),
    Character.DASH_PUNCTUATION.toInt(),
    Character.START_PUNCTUATION.toInt(),
    Character.END_PUNCTUATION.toInt(),
    Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
    Character.FINAL_QUOTE_PUNCTUATION.toInt(),
    Character.OTHER_PUNCTUATION.toInt(),
    Character.MATH_SYMBOL.toInt(),
    Character.CURRENCY_SYMBOL.toInt(),
    Character.MODIFIER_SYMBOL.toInt(),
    Character.OTHER_SYMBOL.toInt(),
    -> true
    else -> false
}

/**
 * 判断一段上屏文本能不能作为统计用的「词」。
 *
 * 拒绝：空白、含控制字符（换行/制表）、超长、以及**只有标点**的内容。
 * 标点单独判，是因为 `，`、`。` 这类上屏极频繁，学它们只会让联想条全是标点。
 */
internal fun isAssociatableToken(text: String): Boolean {
    if (text.isEmpty()) return false
    if (text.isBlank()) return false
    if (text.any { it.isISOControl() }) return false
    // `@` 这类符号单独上屏后要能当联想键查表（见 [ASSOCIATION_SYMBOL_KEYS]）
    if (text in ASSOCIATION_SYMBOL_KEYS) return true
    val codePoints = codePointsOf(text)
    if (codePoints.size > ASSOCIATION_MAX_TOKEN_CODE_POINTS) return false
    // 至少要有一个非标点字符，纯标点/纯符号不算词
    return codePoints.any { !isPunctuationOrSymbol(it) }
}

/**
 * 上屏文本是否应当**打断**联想上下文。
 *
 * 标点与换行说明一句话结束了，此时把上下文清空，避免跨句乱联想。
 * 返回值 true 表示「这是一个边界，清空前文」。
 */
internal fun breaksAssociationContext(text: String): Boolean {
    if (text.isEmpty()) return true
    if (text.any { it.isISOControl() }) return true
    if (text.isBlank()) return true
    // `@` 是联想键而不是句读：打完 @ 要能接着给域名
    if (text in ASSOCIATION_SYMBOL_KEYS) return false
    // 整段都是标点/符号（`，`、`。`、`！`）即为句读边界
    return codePointsOf(text).none { !isPunctuationOrSymbol(it) }
}

/**
 * 词与词之间的边界：标点或空白。
 *
 * 两者都算边界，所以「明天，」的末尾词是「明天」、「明天 天气」的末尾词是「天气」。
 * 句读要不要**清空**联想上下文是另一回事，见 [breaksAssociationContext]。
 */
internal fun isTokenBoundary(codePoint: Int): Boolean = isPunctuationOrSymbol(codePoint) || Character.isWhitespace(codePoint)

/**
 * 从一段已上屏的文本里取出「末尾那个词」，用作查询键。
 *
 * 语义是**末尾最长的一段非边界字符**：先跳过结尾的标点/空白，再往前走到上一个边界。
 * 所以「今天天气不错」整段返回（这一段是连续非边界字符），「明天，」返回「明天」。
 *
 * ⚠️ 它不做中文分词——分词要词典，本项目没有，也不该为联想引入一个。
 * 真正的主力查询键是 [AssociationStore] 记下的「上一次上屏的词」，
 * 本函数只作为**进程重启后**（内存里的前缀已丢）从编辑器文本里恢复上下文的兜底。
 */
internal fun trailingTokenOf(text: String): String {
    if (text.isEmpty()) return ""
    // `@` 本身就是一个联想键。它仍然是「词边界」（`你好@` 的末尾词不是 `你好@`），
    // 但当它正好落在末尾时，要能取出来去查域名表。
    val last = String(Character.toChars(text.codePointBefore(text.length)))
    if (last in ASSOCIATION_SYMBOL_KEYS) return last
    var end = text.length
    // 从末尾往前跳过边界；按码点退格，避免把代理对切成两半
    while (end > 0) {
        val cp = text.codePointBefore(end)
        if (!isTokenBoundary(cp)) break
        end -= Character.charCount(cp)
    }
    var start = end
    while (start > 0) {
        val cp = text.codePointBefore(start)
        if (isTokenBoundary(cp)) break
        start -= Character.charCount(cp)
    }
    if (start >= end) return ""
    val token = text.substring(start, end)
    return if (isAssociatableToken(token)) token else ""
}

/** 汉字基本区（与生成器 `is_han` 的口径一致，不含扩展区）。 */
private fun isHanCodePoint(codePoint: Int): Boolean = codePoint in 0x4E00..0x9FFF

/**
 * 从整段上屏文本里取「可能是最后一个词」的末尾后缀（2~[maxLength] 个字），长的在前。
 *
 * 用户常常一次上屏一整句（Rime 会把整句候选一起提交），此时 `lastPrefix` 是整段文本，
 * 几乎不可能命中静态词表——实测 3~6 字的上屏文本全量命中率为 **0%**。中文词多为 2~4 字，
 * 于是退而用末尾后缀去查；具体采用哪一个由 [AssociationStore][com.osfans.trime.ime.keywords.association.AssociationStore]
 * 用「哪个后缀真的查得到后继」决定，本函数只负责按长度穷举。
 *
 * 刻意不做中文分词（要词典），也刻意只处理全汉字文本：英文/混排/emoji 直接返回空，
 * 避免把 `git` 拆成 `it`。
 */
internal fun trailingHanSuffixes(text: String, maxLength: Int = 4): List<String> {
    if (text.isEmpty() || maxLength < 2) return emptyList()
    val codePoints = codePointsOf(text)
    if (codePoints.isEmpty() || codePoints.any { !isHanCodePoint(it) }) return emptyList()
    // 只取「比整段更短」的后缀：整段本身由调用方先试过。
    val longest = minOf(maxLength, codePoints.size - 1)
    if (longest < 2) return emptyList()
    val out = ArrayList<String>(longest - 1)
    for (length in longest downTo 2) {
        val builder = StringBuilder(length)
        for (index in codePoints.size - length until codePoints.size) {
            builder.appendCodePoint(codePoints[index])
        }
        out += builder.toString()
    }
    return out
}

/**
 * 按「用户自己的搭配频次」给后继词排序。
 *
 * 排序规则（全部可测，不含随机与时序依赖）：
 * 1. 频次高的在前；
 * 2. 频次相同，最近用过的在前；
 * 3. 再相同，按文本字典序，保证结果稳定可复现。
 */
internal fun rankSuccessors(
    candidates: List<SuccessorStat>,
    limit: Int,
): List<AssociationSuggestion> {
    if (limit <= 0) return emptyList()
    return candidates
        .asSequence()
        .filter { it.count > 0 }
        .filter { isAssociatableToken(it.text) }
        .distinctBy { it.text }
        .sortedWith(
            compareByDescending<SuccessorStat> { it.count }
                .thenByDescending { it.lastUsedAt }
                .thenBy { it.text },
        )
        .take(limit)
        .map { AssociationSuggestion(it.text) }
        .toList()
}

/** 一条「前词 → 后继词」的统计记录。 */
internal data class SuccessorStat(
    val text: String,
    val count: Int,
    val lastUsedAt: Long,
)

/**
 * 界面层拿到建议后的最终过滤：**当前已经打出来的内容不能出现在建议里**。
 *
 * 例如已上屏「天气」，而历史里「天气 → 天气」存在（用户确实连打过两次），
 * 联想条再提示「天气」就是噪音。
 */
internal fun filterSuggestionsForContext(
    suggestions: List<AssociationSuggestion>,
    context: String,
): List<AssociationSuggestion> = suggestions.filter { it.text != context }

/**
 * 联想条该不该显示。
 *
 * 与剪贴板建议条同样的口径：开关打开 + 有建议 + 编辑器不是密码框。
 * 密码框判断复用键盘那套 [isPasswordInputType]，避免把密码学进历史。
 */
internal fun shouldShowAssociation(
    enabled: Boolean,
    suggestions: List<AssociationSuggestion>,
    inputType: Int?,
): Boolean {
    if (!enabled) return false
    if (suggestions.isEmpty()) return false
    if (inputType != null && isPasswordInputType(inputType)) return false
    return true
}
