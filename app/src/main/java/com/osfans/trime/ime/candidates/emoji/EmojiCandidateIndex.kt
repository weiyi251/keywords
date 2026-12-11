/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import android.content.Context
import timber.log.Timber
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 词 → emoji 的查表（候选旁 emoji 用）。
 *
 * 数据 `assets/keywords/emoji-<lang>.tsv`：由 `tools/emoji_to_tsv.py` 从 Unicode
 * CLDR 的 emoji 注释表生成。格式两列 `词\temoji`，**同一个词可以有多行**，
 * 一行一个 emoji，按优先级从高到低（生成端已经排好）。
 *
 * 中文表约 5309 个触发词 / 7986 条映射 / 114 KB，英文表 962 词 / 2220 条 / 24 KB。
 *
 * 与 [HanziPinyin] 同一套取舍：首次调用时加载、失败只记日志并静默关闭
 * （emoji 只是候选栏装饰，缺了不该影响打字），带 LRU 缓存。
 * 加载比较轻：整个文件一次读进 `HashMap<String, List<String>>`，
 * 不像拼音表那样需要二分（emoji 查询是按候选词整词命中，不是按字）。
 */
internal object EmojiCandidateIndex {
    private const val CACHE_SIZE = 256

    @Volatile
    private var table: Map<String, List<String>> = emptyMap()

    @Volatile
    private var loadedLanguage: String? = null

    private val cache =
        object : LinkedHashMap<String, List<String>>(CACHE_SIZE, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>): Boolean = size > CACHE_SIZE
        }

    /** 首次调用（或换语言）时加载；失败只记日志，emoji 功能静默关闭。 */
    fun ensureLoaded(
        context: Context,
        language: String = "zh",
    ) {
        // 用户自定义覆盖是独立的小表，先初始化；读失败不影响内置表。
        EmojiCustomization.ensureLoaded(context)
        if (loadedLanguage == language && table.isNotEmpty()) return
        synchronized(this) {
            if (loadedLanguage == language && table.isNotEmpty()) return
            runCatching {
                val lines =
                    context.assets.open("keywords/emoji-$language.tsv").use { input ->
                        BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readLines()
                    }
                loadFromLines(lines, language)
            }.onFailure { Timber.w(it, "Emoji table load failed: $language") }
        }
    }

    /**
     * 从表行加载。生产路径走 [ensureLoaded]，测试直接喂文件内容，不依赖 Android assets。
     *
     * 空输入不算错误——只是「没有 emoji」，[of] 恒返回空列表。
     * 格式坏的行（缺 tab、词或 emoji 为空）跳过，不整表作废：
     * 生成脚本产出几千行，坏一行不该让全部 emoji 消失。
     */
    @JvmOverloads
    fun loadFromLines(
        lines: List<String>,
        language: String = "zh",
    ) {
        synchronized(this) {
            val loaded = HashMap<String, MutableList<String>>()
            for (line in lines) {
                if (line.isEmpty()) continue
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab == line.length - 1) continue
                val word = line.substring(0, tab)
                val emoji = line.substring(tab + 1)
                // 保留生成端的顺序：同一个词的多行按出现顺序追加。
                loaded.getOrPut(word) { ArrayList(2) }.add(emoji)
            }
            table = loaded
            loadedLanguage = language
            cache.clear()
        }
    }

    /**
     * 这个词能挂的 emoji，按优先级排好；没有则空列表。
     *
     * 2026-12-12：用户自定义覆盖优先——命中的词直接按用户给的顺序返回，
     * 不再进内置表的 LRU 缓存（否则改了顺序会被旧缓存冻住）。
     */
    fun of(word: String): List<String> {
        if (word.isEmpty()) return emptyList()
        val custom = EmojiCustomization.overrideFor(word)
        if (!custom.isNullOrEmpty()) return custom
        val hit = cache[word]
        if (hit != null) return hit
        val result = table[word].orEmpty()
        cache[word] = result
        return result
    }

    /**
     * 纯函数版优先级解析：自定义非空先用自定义，否则用内置。便于 JVM 单测，
     * 生产路径由 [of] 直接调用同样的规则。
     */
    internal fun resolve(
        word: String,
        custom: Map<String, List<String>>,
        builtin: Map<String, List<String>>,
    ): List<String> {
        custom[word]?.takeIf { it.isNotEmpty() }?.let { return it }
        return builtin[word].orEmpty()
    }

    /** 测试用：清掉已加载的表与缓存，回到未加载状态。 */
    internal fun resetForTest() {
        synchronized(this) {
            table = emptyMap()
            loadedLanguage = null
            cache.clear()
        }
    }
}
