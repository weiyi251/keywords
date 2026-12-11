/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 设置页是一列不带分组标题的入口（2026-10-04 删去「基础／数据／关于」几个字）。
 * 只剩顺序这一件事可守护，所以按路由名断言；行序漂了这里就红。
 * 2026-10-06：常用语行删去——隐私与数据页是它唯一入口。
 * 2026-11-16：我的单词行删去——入口只留在软件首页，设置首页不再重复。
 */
private val SETTINGS_ROUTES = listOf(
    "Appearance",
    "InputPreferences",
    "LanguageSettings",
    "PrivacyData",
    "Expert",
    "About",
)

private val DELETED_KEYS =
    listOf(
        // 2026-10-04 删掉的三组标题：设置首页改成扁平导航后再没长回来过。
        "settings_group_basic",
        "settings_group_data",
        "home_quick_functions",
        // 注意 settings_group_about 不在此列：2026-11-15 它作为「关于」页的组标题重新
        // 引入（语义是「关于这一组」，不是当年那个「关于」分类的复活）。
    )

private val STRING_ENTRY = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

private fun allSettingsSource(): String = File("src/main/java/com/osfans/trime/ui/main/MainFragment.kt")
    .readText()
    .substringAfter("class AllSettingsFragment")
    .substringBefore("class ExpertSettingsFragment")

private fun stringKeys(valuesDir: String): Set<String> = File("src/main/res/$valuesDir").listFiles { file -> file.extension == "xml" }!!
    .flatMap { file -> STRING_ENTRY.findAll(file.readText()).map { it.groupValues[1] } }
    .toSet()

class SettingsPageStructureTest :
    StringSpec({
        "设置页不出现分组标题" {
            val source = allSettingsSource()
            source shouldNotContain "addCategory"
            source shouldNotContain "settings_group"
        }

        "入口按原分组顺序扁平排列" {
            val found =
                Regex("NavigationRoute\\.(\\w+)").findAll(allSettingsSource())
                    .map { it.groupValues[1] }.toList()
            found shouldContainExactly SETTINGS_ROUTES
        }

        "删掉的标题字符串没有留在任何语言目录里" {
            listOf("values", "values-zh", "values-zh-rCN", "values-zh-rTW").forEach { dir ->
                val keys = stringKeys(dir)
                DELETED_KEYS.forEach { key -> (key in keys) shouldBe false }
            }
        }
    })
