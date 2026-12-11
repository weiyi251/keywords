/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.data.prefs

import androidx.annotation.StringRes
import androidx.preference.PreferenceScreen
import com.osfans.trime.util.WeakHashSet

abstract class PreferenceDelegateProvider {
    private val _preferenceDelegates: MutableMap<String, PreferenceDelegate<*>> = mutableMapOf()

    private val _preferenceDelegatesUi: MutableList<PreferenceDelegateUi<*>> = mutableListOf()

    /**
     * 分组标题的登记点：记录「第几项开始属于 [titleRes] 这一组」。
     *
     * 2026-11-15 新增。此前 [createUi] 把分区内所有项依次 `addPreference` 到同一屏，
     * 没有任何分组办法——键盘分区 40 项因此挤成一屏长列表（显示开关、震动三连、
     * 7 个快捷键钩子、5 个超时参数全在同级）。
     *
     * 为什么不用「给每个工厂方法加组参数」：那要改 40 个调用点，还要动 6 个工厂方法签名。
     * 为什么不用 `group(title) { ... }` 块：块内声明的 `val` 会变成 lambda 的局部变量，
     * 拿不到类成员，`AppPrefs.Keyboard.heightMode` 这类引用全部会断。
     * 所以改成**顺序标记**——在两条声明之间插一句 `group(R.string.xxx)` 即可，
     * 属性仍是类成员，声明顺序就是显示顺序。
     *
     * 小页（Candidates / Handwriting / Advanced 等 3~4 项）不调用 `group()`，
     * 仍然是不分组的一屏，行为与改动前完全一致。
     */
    private data class GroupMark(
        val titleRes: Int,
        val position: Int,
    )

    private val _groupMarks: MutableList<GroupMark> = mutableListOf()

    val preferenceDelegates: Map<String, PreferenceDelegate<*>>
        get() = _preferenceDelegates

    val preferenceDelegatesUi: List<PreferenceDelegateUi<*>>
        get() = _preferenceDelegatesUi

    /**
     * 声明「从这里开始的偏好项归入 [titleRes] 这一组」。
     *
     * 必须在分区对象**构造期**调用（即写在 `val` 声明之间），且顺序与声明顺序一致；
     * 构造完成后再调用不会生效于已注册的项。
     */
    protected fun group(
        @StringRes titleRes: Int,
    ) {
        _groupMarks.add(GroupMark(titleRes, _preferenceDelegatesUi.size))
    }

    /**
     * 按登记顺序返回 `组标题资源 to 该组内的项`；未分组时返回单个 `null to 全部项`。
     *
     * 相邻两个标记之间没有注册任何项时，该组不会出现在结果里（不留空标题）。
     */
    internal fun groupedDelegatesUi(): List<Pair<Int?, List<PreferenceDelegateUi<*>>>> {
        if (_groupMarks.isEmpty()) {
            return listOf(null to _preferenceDelegatesUi)
        }
        val result = mutableListOf<Pair<Int?, List<PreferenceDelegateUi<*>>>>()
        // 第一个标记之前登记的项自成一组（无标题）
        val firstMarkAt = _groupMarks.first().position
        if (firstMarkAt > 0) {
            result.add(null to _preferenceDelegatesUi.subList(0, firstMarkAt).toList())
        }
        _groupMarks.forEachIndexed { index, mark ->
            val end = _groupMarks.getOrNull(index + 1)?.position ?: _preferenceDelegatesUi.size
            if (mark.position < end) {
                result.add(mark.titleRes to _preferenceDelegatesUi.subList(mark.position, end).toList())
            }
        }
        return result
    }

    open fun createUi(screen: PreferenceScreen) {
    }

    fun interface OnChangeListener {
        fun onChange(key: String)
    }

    private val onChangeListeners = WeakHashSet<OnChangeListener>()

    fun registerOnChangeListener(listener: OnChangeListener) {
        onChangeListeners.add(listener)
    }

    fun unregisterOnChangeListener(listener: OnChangeListener) {
        onChangeListeners.remove(listener)
    }

    fun notifyChange(key: String) {
        val preference = _preferenceDelegates[key] ?: return
        onChangeListeners.forEach { it.onChange(key) }
        preference.notifyChange()
    }

    fun PreferenceDelegateUi<*>.registerUi() {
        _preferenceDelegatesUi.add(this)
    }

    fun PreferenceDelegate<*>.register() {
        _preferenceDelegates[key] = this
    }
}
