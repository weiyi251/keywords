/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * 界面语言双模式（跟随系统/中文/English）的前提是默认资源与中文资源各自完整：
 * 默认 values 目录只放英文，中文全部走 values-zh 系列。这里守住这条线，防止新文案再被硬编码回默认资源。
 */
class LocalizedStringsTest :
    StringSpec({
        val valuesDir = File("src/main/res/values")
        val cjk = Regex("[\u4E00-\u9FFF]")

        // 默认资源里不允许出现中文 UI 文案（无豁免；示例文本已随死字符串清理删除）

        "默认资源 values/*.xml 不得出现中文 UI 文案" {
            val offenders =
                valuesDir.listFiles { file -> file.extension == "xml" }.orEmpty().flatMap { file ->
                    Regex("<string\\b([^>]*?)>(.*?)</string>", RegexOption.DOT_MATCHES_ALL)
                        .findAll(file.readText())
                        .mapNotNull { match ->
                            val attrs = match.groupValues[1]
                            val value = match.groupValues[2]
                            val name = Regex("name=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
                            if (name != null && "translatable=\"false\"" !in attrs && cjk.containsMatchIn(value)) {
                                "${file.name}:$name"
                            } else {
                                null
                            }
                        }.toList()
                }
            offenders shouldBe emptyList()
        }

        "挪到 values-zh 的条目与默认资源条目一一对应" {
            for (name in listOf("keywords_product_strings", "wordbook_start_strings", "learning_journal_strings")) {
                val enNames = stringNames("src/main/res/values/$name.xml")
                val zhNames = stringNames("src/main/res/values-zh/$name.xml")
                (zhNames subtract enNames) shouldBe emptyList()
            }
        }

        "values-zh 侧的中文确实还是中文（抽查 home_try）" {
            val zh = File("src/main/res/values-zh/keywords_product_strings.xml").readText()
            zh shouldContain "name=\"home_try\""
            zh shouldContain "试用键盘"
        }

        "界面语言选项的中英文资源都在" {
            val en = File("src/main/res/values/strings.xml").readText()
            val zh = File("src/main/res/values-zh-rCN/strings.xml").readText()
            for (key in listOf("app_display_language", "app_display_language_follow_system")) {
                en shouldContain "name=\"$key\""
                zh shouldContain "name=\"$key\""
            }
        }

        "values-zh-rCN 对 values-zh 的覆盖键仍是有效子集" {
            // rCN 历史上只覆盖部分文件；它出现的每个 name 必须也能在 values-zh 或 values 找到宿主
            val rcnNames = stringNames("src/main/res/values-zh-rCN/learning_journal_strings.xml")
            val baseNames = stringNames("src/main/res/values-zh/learning_journal_strings.xml")
            (rcnNames subtract baseNames) shouldBe emptySet()
        }

        "values-zh-rTW 的键集覆盖 values-zh-rCN 与 values-zh" {
            // 繁体用户的完整键集 = values-zh-rTW ∪ values-zh；缺键会静默回退成简体文案。
            // 因此「简体侧有、繁体侧没有」的键集必须为空——只补 values-zh 不补 rTW 会直接红。
            // 例外：标了 translatable="false" 的键不参与本地化比对。
            val rcnNames = translatableNamesIn("src/main/res/values-zh-rCN")
            val zhNames = translatableNamesIn("src/main/res/values-zh")
            val rtwNames = translatableNamesIn("src/main/res/values-zh-rTW")
            ((rcnNames union zhNames) subtract rtwNames) shouldBe emptySet()
        }

        "values-zh-rTW 不残留已修过的简体字形" {
            // 键集齐了不代表文案真转过繁体：批量补译最常见的漏法是「整条里只有一两个字没换」，
            // 例如 `候选視窗`、`分词`。这种残留 XML 合法、构建成功、上面那条键集检查照样过。
            // 「选」「词」是简体独有字形（繁体作「選」「詞」），繁体侧没有合法用法，按单字反查。
            // 完整字形扫描用仓库内 OpenCC 的 STCharacters.txt（key 即简体字形；繁体候选含自身的
            // 合并字如 只/回/游/台 要排除）。2026-10-14 那次扫出 3810 字形、命中 128 条，
            // 逐条复核后真错只有上面两处，已修。常驻测试不读那张表——它在 submodule 里，
            // assets 那份又被 .gitignore 排除，新 clone 两处都可能不存在；下次批量补译请重跑扫描。
            val offenders =
                File("src/main/res/values-zh-rTW")
                    .listFiles { file -> file.extension == "xml" }.orEmpty()
                    .flatMap { file ->
                        val text = file.readText()
                        listOf("选", "词").filter { text.contains(it) }.map { "${file.name}:$it" }
                    }
            offenders shouldBe emptyList()
        }

        // IME 的 context 不吃 per-app language（设置页中文、键盘英文），必须在 service 的
        // base context 上按应用内语言覆盖 locale，否则所有弹层文案永远跟随系统语言。
        "IME 的 context 按应用内语言覆盖 locale" {
            val service = File("src/main/java/com/osfans/trime/ime/core/TrimeInputMethodService.kt").readText()
            service shouldContain "override fun attachBaseContext(newBase: Context)"
            service shouldContain "super.attachBaseContext(AppLanguage.wrap(newBase))"
            service shouldContain "prefs.general.appLanguage.registerOnChangeListener(appLanguageListener)"
            service shouldContain "prefs.general.appLanguage.unregisterOnChangeListener(appLanguageListener)"

            val language = File("src/main/java/com/osfans/trime/data/prefs/AppLanguage.kt").readText()
            language shouldContain "fun wrap(base: Context): Context"
            language shouldContain "createConfigurationContext("
            language shouldContain "setLocale(Locale.forLanguageTag(tag))"
            language shouldContain "fun currentTag(): String"
        }
    }) {
    companion object {
        private fun stringNames(path: String): Set<String> = Regex("name=\"([^\"]+)\"").findAll(File(path).readText()).map { it.groupValues[1] }.toSet()

        /** 逐个 xml 读出所有 name（含 string/plurals/color 等，取 string 名足够） */
        private fun stringNamesIn(dir: String): Set<String> = File(dir).listFiles { file -> file.extension == "xml" }.orEmpty()
            .flatMap { stringNames(it.path).toList() }
            .toSet()

        /** 同 stringNamesIn，但排除 translatable="false" 的条目（它们不参与本地化比对） */
        private fun translatableNamesIn(dir: String): Set<String> = File(dir).listFiles { file -> file.extension == "xml" }.orEmpty()
            .flatMap { file ->
                val text = file.readText()
                Regex("<string\\b([^>]*)>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(text)
                    .mapNotNull { match ->
                        val attrs = match.groupValues[1]
                        if ("translatable=\"false\"" in attrs) {
                            null
                        } else {
                            Regex("name=\"([^\"]+)\"").find(attrs)?.groupValues?.get(1)
                        }
                    }.toList()
            }.toSet()
    }
}
