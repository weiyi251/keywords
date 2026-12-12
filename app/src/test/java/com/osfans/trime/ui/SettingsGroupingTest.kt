/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 偏好设置页的分组守护（2026-11-15）。
 *
 * 背景：`PreferenceDelegateOwner.createUi()` 原先把分区内所有项依次 `addPreference`
 * 到同一屏，没有任何分组办法——键盘分区 40 项因此挤成一屏长列表（显示开关、震动三连、
 * 7 个快捷键钩子、5 个超时参数全在同级），这是用户说的「设置放的地方很混乱」的直接成因。
 *
 * 修法是给 `PreferenceDelegateProvider` 加 `group(R.string.xxx)` 顺序标记：
 * 在两条 `val` 声明之间插一句 `init { group(...) }`，之后注册的项即归入这一组。
 * 小页不调用 `group()`，仍是不分组的单屏，行为与改动前一致。
 *
 * 本项目没有 Robolectric，无法真正实例化 PreferenceScreen，所以这里用源码不变量 +
 * 一条纯 Kotlin 的顺序语义测试（[GroupMarkerOrdering]）来钉住行为。
 * 相对路径基准是 app 模块（`app/src/test` 的工作目录就是 `app/`）。
 */
private const val PREFS_PATH = "src/main/java/com/osfans/trime/data/prefs/AppPrefs.kt"
private const val OWNER_PATH = "src/main/java/com/osfans/trime/data/prefs/PreferenceDelegateOwner.kt"
private const val PROVIDER_PATH = "src/main/java/com/osfans/trime/data/prefs/PreferenceDelegateProvider.kt"

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

/** 取 `class X(` 到下一个同级 `class` 之间的正文。 */
private fun classBody(source: String, name: String): String {
    val start = source.indexOf("\n    class $name(")
    if (start < 0) return ""
    val next = Regex("\n    class \\w+\\(").find(source, start + 1)
    return source.substring(start, next?.range?.first ?: source.length)
}

class SettingsGroupingTest :
    StringSpec({
        val prefs = File(PREFS_PATH).readText()
        val owner = File(OWNER_PATH).readText()
        val provider = File(PROVIDER_PATH).readText()

        "框架层：组标记按注册顺序切段，未分组时不切" {
            // group() 只记录「第几项开始」，不移动任何属性——属性仍是类成员，
            // AppPrefs.Keyboard.heightMode 这类外部引用不会断。
            provider shouldContain "protected fun group("
            provider shouldContain "_groupMarks.add(GroupMark(titleRes, _preferenceDelegatesUi.size))"
            provider shouldContain "internal fun groupedDelegatesUi()"
            // 没有标记时必须原样返回一整段，否则小页会凭空多出空组
            provider shouldContain "if (_groupMarks.isEmpty()) {"
            provider shouldContain "return listOf(null to _preferenceDelegatesUi)"
        }

        "框架层：渲染时给有标题的组插 PreferenceCategory" {
            owner shouldContain "groupedDelegatesUi().forEach"
            owner shouldContain "PreferenceCategory(ctx)"
            // PreferenceCategory 与 PreferenceScreen 是兄弟类型，共同的父类才是 PreferenceGroup；
            // 用 PreferenceScreen 接收会编译不过（2026-11-15 实际踩到）。
            owner shouldContain "val target: PreferenceGroup"
            owner shouldNotContain "val target: PreferenceScreen"
        }

        "键盘页从 40 项平铺拆成五组" {
            val body = classBody(prefs, "Keyboard")
            body.countOf("init { group(R.string.settings_group_") shouldBeExactly 5
            // 五组的标题文案，漏任何一个都会让某一组落进上一组
            for (key in
                listOf(
                    "settings_group_display",
                    "settings_group_size_layout",
                    "settings_group_gestures",
                    "settings_group_feel_feedback",
                    "settings_group_advanced_params",
                )) {
                body shouldContain "init { group(R.string.$key) }" 
            }
        }

        "键盘页的组标记顺序必须是 显示 → 尺寸布局 → 手势 → 手感反馈 → 高级参数" {
            // 顺序错了，项会串到别的组里；这条按出现位置断言。
            val body = classBody(prefs, "Keyboard")
            val order = listOf(
                "settings_group_display",
                "settings_group_size_layout",
                "settings_group_gestures",
                "settings_group_feel_feedback",
                "settings_group_advanced_params",
            ).map { body.indexOf(it) }
            order.forEach { it shouldBeGreaterThan 0 }
            order shouldBe order.sorted()
        }

        "显示类开关归第一组，不与震动、超时参数混在一起" {
            val body = classBody(prefs, "Keyboard")
            val displayAt = body.indexOf("settings_group_display")
            val gestureAt = body.indexOf("settings_group_gestures")
            for (key in listOf("HIDE_INPUT_BAR", "HIDE_KEY_SYMBOL", "HIDE_KEY_HINT", "USE_SOFT_CURSOR")) {
                val at = body.indexOf("$key, ")
                at shouldBeGreaterThan displayAt
                (at < gestureAt) shouldBe true
            }
        }

        "高级参数组收纳 6 个手感微调与 8 个快捷键钩子" {
            val body = classBody(prefs, "Keyboard")
            val advancedAt = body.indexOf("settings_group_advanced_params")
            advancedAt shouldBeGreaterThan 0
            val advancedSection = body.substring(advancedAt)
            for (key in
                listOf(
                    "SWIPE_TRAVEL",
                    "SWIPE_VELOCITY",
                    "LONG_PRESS_TIMEOUT",
                    "REPEAT_INTERVAL",
                    "DOUBLE_TAP_TIMEOUT",
                    "SLIDE_STEP_SIZE",
                    "HOOK_CTRL_A",
                    "HOOK_CTRL_CV",
                    "HOOK_CTRL_LR",
                    "HOOK_CTRL_ZY",
                    "HOOK_SHIFT_SPACE",
                    "HOOK_SHIFT_NUM",
                    "HOOK_SHIFT_SYMBOL",
                    "HOOK_SHIFT_ARROW",
                )) {
                // 这些项必须出现在高级组之后，不再占主列表。
                // 只匹配常量名本身：源码里有的写成单行 `switch(R.string.x, KEY, false)`，
                // 有的把参数拆成多行，跟着逗号断言会误判。
                (advancedSection.contains(key)) shouldBe true
            }
        }

        "其余分区也分了组：通用 1 组、剪贴板 1 组、手写 1 组、候选页不再分组" {
            // 2026-12-12：General 的「输入行为」组整组删除，只剩「输入方式与外观」一组；
            // Candidates 只剩表情设置一项，不再需要组标题。
            classBody(prefs, "General").countOf("init { group(") shouldBeExactly 1
            classBody(prefs, "Clipboard").countOf("init { group(") shouldBeExactly 1
            classBody(prefs, "Handwriting").countOf("init { group(") shouldBeExactly 1
            classBody(prefs, "Candidates").countOf("init { group(") shouldBeExactly 0
        }

        "组标记必须是 init 块里的语句，不能裸调" {
            // Kotlin 类体中函数调用不能作为独立语句（2026-11-15 实际踩到：
            // 裸写 group(...) 会报 "Expecting member declaration"，一次 11 处）。
            val bare = Regex("(?m)^\\s*group\\(R\\.string\\.").findAll(prefs).count()
            bare shouldBe 0
        }

        "每个组标题字符串在三种语言里都有译文" {
            val keys =
                Regex("group\\(R\\.string\\.(settings_group_\\w+)\\)")
                    .findAll(prefs).map { it.groupValues[1] }.toSet()
            keys.size shouldBeGreaterThan 5
            for (dir in listOf("values", "values-zh-rCN", "values-zh-rTW")) {
                val strings = File("src/main/res/$dir/strings.xml").readText()
                for (key in keys) {
                    strings shouldContain """<string name="$key">"""
                }
            }
            // 默认 values 不能写中文，否则其他语言区会看到中文分组标题
            val defaultStrings = File("src/main/res/values/strings.xml").readText()
            for (key in keys) {
                val line = defaultStrings.substringAfter("""<string name="$key">""").substringBefore("</string>")
                Regex("[\\u4e00-\\u9fff]").containsMatchIn(line) shouldBe false
            }
        }

        "小页不许长回去：没分组的页仍是单屏" {
            // Advanced（3 项）与 CloudTranslation 都不该分组，否则每项一个标题很吵。
            classBody(prefs, "Advanced").countOf("init { group(") shouldBe 0
            classBody(prefs, "CloudTranslation").countOf("init { group(") shouldBe 0
        }
    })

/**
 * 纯 Kotlin 复刻 [com.osfans.trime.data.prefs.PreferenceDelegateProvider.groupedDelegatesUi]
 * 的切段语义，用来在 JVM 上验证「标记位置 → 分组结果」而不需要 Android 运行时。
 */
private object GroupMarkerOrdering {
    fun group(marks: MutableList<Pair<Int, Int>>, title: Int, position: Int) = marks.add(title to position)

    fun split(marks: List<Pair<Int, Int>>, total: Int): List<Pair<Int?, IntRange>> {
        if (marks.isEmpty()) return listOf(null to IntRange(0, total - 1))
        val result = mutableListOf<Pair<Int?, IntRange>>()
        if (marks.first().second > 0) result.add(null to IntRange(0, marks.first().second - 1))
        marks.forEachIndexed { i, (title, pos) ->
            val end = marks.getOrNull(i + 1)?.second ?: total
            if (pos < end) result.add(title to IntRange(pos, end - 1))
        }
        return result
    }
}

class SettingsGroupingOrderingTest :
    StringSpec({
        "标记前的项自成无标题组" {
            val marks = mutableListOf<Pair<Int, Int>>()
            GroupMarkerOrdering.group(marks, title = 10, position = 2)
            val groups = GroupMarkerOrdering.split(marks, total = 5)
            groups.size shouldBe 2
            groups[0].first shouldBe null
            groups[0].second shouldBe IntRange(0, 2 - 1)
            groups[1].first shouldBe 10
            groups[1].second shouldBe IntRange(2, 5 - 1)
        }

        "空组不产生标题" {
            val marks = mutableListOf<Pair<Int, Int>>()
            // 两个标记挨在同一个位置 = 中间什么都没有
            GroupMarkerOrdering.group(marks, title = 10, position = 0)
            GroupMarkerOrdering.group(marks, title = 11, position = 0)
            val groups = GroupMarkerOrdering.split(marks, total = 3)
            groups.size shouldBe 1
            groups[0].first shouldBe 11
            groups[0].second shouldBe IntRange(0, 3 - 1)
        }

        "没有标记时整段不切" {
            GroupMarkerOrdering.split(emptyList(), total = 4).also {
                it.size shouldBe 1
                it[0].first shouldBe null
                it[0].second shouldBe IntRange(0, 4 - 1)
            }
        }

        "尾组一直延伸到末尾" {
            val marks = mutableListOf<Pair<Int, Int>>()
            GroupMarkerOrdering.group(marks, title = 10, position = 0)
            GroupMarkerOrdering.group(marks, title = 11, position = 3)
            val groups = GroupMarkerOrdering.split(marks, total = 7)
            groups.map { it.first } shouldBe listOf(10, 11)
            groups[0].second shouldBe IntRange(0, 3 - 1)
            groups[1].second shouldBe IntRange(3, 7 - 1)
        }
    })
