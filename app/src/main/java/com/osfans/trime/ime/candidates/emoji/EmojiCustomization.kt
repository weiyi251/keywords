/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import android.content.Context
import android.content.SharedPreferences

/**
 * 用户自定义的「词 → emoji」覆盖表（2026-12-12）。
 *
 * 内置表 `assets/keywords/emoji-zh.tsv` 的顺序是生成端定的，用户无法改
 * （例如「哭」第一个是 😢，想要 😭 在前只能自己指定）。这里存一份覆盖：
 * 命中的词直接按用户给的顺序显示，没命中的继续用内置表。
 *
 * 存储用 SharedPreferences + 行式文本（每行 `词\t表情1 表情2`），不引入数据库或
 * `org.json`（Android 的 org.json 在 JVM 单测里没实现，会抛 not mocked，无法单测）。
 * 顺序就是列表/候选栏里的显示顺序；`word` 重复时后者覆盖前者。
 *
 * 读写都在输入法进程内（全应用单进程），所以内存缓存与 SharedPreferences
 * 始终一致；[save] 会同时更新缓存，候选栏下一次渲染就能看到新顺序，不用重启。
 */
internal object EmojiCustomization {
    private const val PREFS_NAME = "keywords_emoji_customization"
    private const val KEY = "overrides"

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var overrides: Map<String, List<String>> = emptyMap()

    /** 首次使用（或换进程）时读一次；重复调用是幂等的。 */
    fun ensureLoaded(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = p
            overrides = decodeOverrides(p.getString(KEY, null)).toOrderedMap()
        }
    }

    /** 编辑页用：按用户保存的先后顺序返回全部覆盖。 */
    fun load(): List<Pair<String, List<String>>> =
        synchronized(this) { overrides.entries.map { it.key to it.value } }

    /** 命中则返回用户指定的 emoji 列表（可能为空列表以外的值）；没命中返回 null。 */
    fun overrideFor(word: String): List<String>? =
        if (word.isEmpty()) {
            null
        } else {
            synchronized(this) { overrides[word] }
        }

    /** 整表替换并落盘。传进来的列表顺序就是编辑页与候选栏的顺序。 */
    fun save(entries: List<Pair<String, List<String>>>) {
        val sanitized = sanitizeOverrides(entries)
        synchronized(this) {
            overrides = sanitized.toOrderedMap()
            prefs?.edit()?.putString(KEY, encodeOverrides(sanitized))?.apply()
        }
    }

    fun setForWord(
        word: String,
        emojis: List<String>,
    ) {
        val current = load().toMutableList()
        val normalizedWord = word.trim()
        val index = current.indexOfFirst { it.first == normalizedWord }
        if (index >= 0) {
            current[index] = normalizedWord to emojis
        } else {
            current.add(normalizedWord to emojis)
        }
        save(current)
    }

    fun remove(word: String) {
        save(load().filterNot { it.first == word })
    }

    /** 上移/下移一项；越界时原样返回。 */
    fun move(
        word: String,
        delta: Int,
    ) {
        val current = load().toMutableList()
        val index = current.indexOfFirst { it.first == word }
        val target = index + delta
        if (index < 0 || target !in current.indices) return
        val item = current.removeAt(index)
        current.add(target, item)
        save(current)
    }

    internal fun installForTest(map: Map<String, List<String>>) {
        synchronized(this) { overrides = map }
    }

    internal fun resetForTest() {
        synchronized(this) {
            prefs = null
            overrides = emptyMap()
        }
    }
}

/**
 * 行式编码：每行 `词\t表情1 表情2 ...`。纯函数，不碰 Android，便于 JVM 单测。
 * 词与表情里不会出现制表符/换行，空格是表情分隔符，够用且可人工检查。
 */
internal fun encodeOverrides(entries: List<Pair<String, List<String>>>): String =
    entries
        .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
        .joinToString("\n") { (word, emojis) -> "$word\t${emojis.joinToString(" ")}" }

/** 行式解码。坏行跳过，不整表作废；空/损坏输入返回空列表。 */
internal fun decodeOverrides(raw: String?): List<Pair<String, List<String>>> {
    if (raw.isNullOrBlank()) return emptyList()
    val result = ArrayList<Pair<String, List<String>>>()
    for (line in raw.lineSequence()) {
        if (line.isBlank()) continue
        val tab = line.indexOf('\t')
        if (tab <= 0) continue
        val word = line.substring(0, tab).trim()
        if (word.isEmpty()) continue
        val emojis = line.substring(tab + 1).split(' ').map { it.trim() }.filter { it.isNotEmpty() }
        if (emojis.isEmpty()) continue
        result.add(word to emojis)
    }
    return result
}

/** 去空白、去重词、去重表情，保持首次出现的顺序。 */
internal fun sanitizeOverrides(entries: List<Pair<String, List<String>>>): List<Pair<String, List<String>>> {
    val seenWords = HashSet<String>()
    val result = ArrayList<Pair<String, List<String>>>(entries.size)
    for ((rawWord, rawEmojis) in entries) {
        val word = rawWord.trim()
        if (word.isEmpty() || !seenWords.add(word)) continue
        val emojis = rawEmojis.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (emojis.isEmpty()) continue
        result.add(word to emojis)
    }
    return result
}

private fun List<Pair<String, List<String>>>.toOrderedMap(): Map<String, List<String>> =
    LinkedHashMap<String, List<String>>(size).apply {
        for ((word, emojis) in this@toOrderedMap) put(word, emojis)
    }
