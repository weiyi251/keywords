/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.content.Context
import timber.log.Timber
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * 汉字→拼音查找（手写候选注释用）。
 *
 * 数据 `assets/keywords/hanzi_pinyin.txt`：由 tools/gen_hanzi_pinyin.py 从
 * luna_pinyin.dict.yaml（朙月拼音单字表）生成，每行 `字\t拼音`（无调号，多音字
 * 取使用频率最高的一条），按 Unicode 码点排序，约 2.7 万字 / 240KB。
 *
 * 二分查找 + 128 条 LRU 缓存；数据缺失或格式异常时静默返回 null——拼音只是
 * 辅助注释，缺了不该影响手写本身。单字返回无调拼音；多字词查不到（手写是
 * 单字模式，用不到），同样返回 null。
 */
object HanziPinyin {
    private const val ASSET_PATH = "keywords/hanzi_pinyin.txt"

    @Volatile
    private var keys: CharArray = CharArray(0)

    @Volatile
    private var pinyins: Array<String> = emptyArray()

    private val cache = object : LinkedHashMap<String, String?>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String?>): Boolean = size > 128
    }

    /** 首次调用时加载；失败只记日志，拼音功能静默关闭。 */
    fun ensureLoaded(context: Context) {
        if (keys.isNotEmpty()) return
        synchronized(this) {
            if (keys.isNotEmpty()) return
            runCatching {
                val lines = context.assets.open(ASSET_PATH).use { input ->
                    BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readLines()
                }
                loadFromLines(lines)
            }.onFailure { Timber.w(it, "Hanzi pinyin table load failed") }
        }
    }

    /**
     * 从表行加载（`字\t拼音`）。生产路径走 [ensureLoaded]，测试直接喂文件内容，
     * 不依赖 Android assets。供 [of] 之前调用；空表时 [of] 恒返回 null。
     */
    @JvmOverloads
    fun loadFromLines(
        lines: List<String>,
        resetCache: Boolean = false,
    ) {
        synchronized(this) {
            val loadedKeys = ArrayList<Char>(1 shl 15)
            val loadedValues = ArrayList<String>(1 shl 15)
            for (line in lines) {
                val tab = line.indexOf('\t')
                if (tab != 1 || line.isEmpty()) continue
                loadedKeys.add(line[0])
                loadedValues.add(line.substring(tab + 1))
            }
            check(loadedKeys.isNotEmpty()) { "Empty pinyin table" }
            keys = loadedKeys.toCharArray()
            pinyins = loadedValues.toTypedArray()
            if (resetCache) cache.clear()
        }
    }

    /** 单字的拼音（无调号），查不到返回 null。 */
    fun of(text: String): String? {
        if (text.isEmpty()) return null
        if (text.codePointCount(0, text.length) != 1) return null
        val ch = text[0]
        if (ch.isHighSurrogate() || ch.isLowSurrogate()) return null
        val key = ch.toString()
        synchronized(cache) { if (cache.containsKey(key)) return cache[key] }
        val k = keys
        if (k.isEmpty()) return null
        var low = 0
        var high = k.size - 1
        var found: String? = null
        while (low <= high) {
            val mid = (low + high).ushr(1)
            when {
                k[mid] < ch -> low = mid + 1
                k[mid] > ch -> high = mid - 1
                else -> {
                    found = pinyins[mid]
                    break
                }
            }
        }
        synchronized(cache) { cache[key] = found }
        return found
    }
}
