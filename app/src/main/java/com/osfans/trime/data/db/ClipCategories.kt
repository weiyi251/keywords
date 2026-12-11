/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import com.osfans.trime.data.prefs.AppPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 分类名清洗：去首尾空白，空或超长返回 null（不落库、不进清单）。 */
internal fun normalizeClipCategory(name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() && it.codePointCount(0, it.length) <= MAX_CLIP_CATEGORY_CODE_POINTS }

/** 清单里的分类名不允许带换行——存储格式按行切分。 */
internal fun isValidClipCategoryName(name: String): Boolean = normalizeClipCategory(name) == name && '\n' !in name

internal fun parseClipCategories(raw: String): List<String> = raw.split('\n').mapNotNull { normalizeClipCategory(it) }.distinct()

internal fun joinClipCategories(categories: List<String>): String = categories.joinToString("\n")

/** 纯函数清单操作：重名视为无效（返回原清单）。 */
internal fun addClipCategory(categories: List<String>, name: String): List<String>? = name.takeIf { it !in categories }?.let { categories + it }

internal fun renameClipCategory(categories: List<String>, oldName: String, newName: String): List<String>? {
    val index = categories.indexOf(oldName).takeIf { it >= 0 } ?: return null
    if (newName == oldName) return categories
    if (newName in categories) return null
    return categories.toMutableList().also { it[index] = newName }
}

internal fun removeClipCategory(categories: List<String>, name: String): List<String>? = categories.takeIf { name in it }?.minus(name)

private const val MAX_CLIP_CATEGORY_CODE_POINTS = 20

/**
 * 用户自定义分类清单（常用语专用；剪贴板的分类已于 2026-10-15 移除），存在偏好里按行切分；
 * 条目归属存在 collection.db 的 category 列。
 *
 * 改名/删除只动常用语库。历史上两库共用分类，所以这里的 SQL 曾同时写两个库——剪贴板不再有
 * 分类概念之后，再写它只会把值写进一个用户看不见的列。
 */
object ClipCategories {
    private val pref = AppPrefs.defaultInstance().clipboard.clipCategories

    fun list(): List<String> = parseClipCategories(pref.getValue())

    /** @return 新名字；null 表示名字非法或与现有分类重名。 */
    suspend fun add(name: String): String? = withContext(Dispatchers.IO) {
        val clean = normalizeClipCategory(name)?.takeIf { isValidClipCategoryName(it) } ?: return@withContext null
        val current = list()
        val next = addClipCategory(current, clean) ?: return@withContext null
        pref.setValue(joinClipCategories(next))
        clean
    }

    /** @return 是否成功；重名或旧名不存在返回 false。 */
    suspend fun rename(oldName: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        val clean = normalizeClipCategory(newName)?.takeIf { isValidClipCategoryName(it) } ?: return@withContext false
        val next = renameClipCategory(list(), oldName, clean) ?: return@withContext false
        if (oldName == clean) return@withContext true
        pref.setValue(joinClipCategories(next))
        CollectionHelper.renameCategory(oldName, clean)
        true
    }

    /** 删除分类：清单去掉，常用语库里该分类的条目退回未分类。 */
    suspend fun remove(name: String): Boolean = withContext(Dispatchers.IO) {
        val next = removeClipCategory(list(), name) ?: return@withContext false
        pref.setValue(joinClipCategories(next))
        CollectionHelper.clearCategory(name)
        true
    }
}

/**
 * 剪贴板分类移除的一次性收尾（2026-10-15）：把 clipboard.db 里所有条目的 category 清空。
 *
 * 之所以不在 [Database.MIGRATION_5_6] 里做：两个库共用同一个 Database 类，迁移里的 SQL
 * 会连常用语的分类一起清掉。偏好标记保证只跑一次，不必每次启动都扫一遍表。
 *
 * @return 本次是否真的执行了清理
 */
suspend fun clearLegacyClipboardCategoriesOnce(): Boolean = withContext(Dispatchers.IO) {
    val internal = AppPrefs.defaultInstance().internal
    if (internal.clipboardCategoriesCleared.getValue()) return@withContext false
    if (ClipboardHelper.isAvailable) {
        ClipboardHelper.clearAllCategories()
    }
    internal.clipboardCategoriesCleared.setValue(true)
    true
}
