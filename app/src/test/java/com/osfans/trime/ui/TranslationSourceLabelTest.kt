/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import java.io.File

/**
 * 「青简」「好好输入法」是本项目之前的两个品牌名，只允许残留在技术标识符
 * （资源 key、枚举名、`.hhdict` 文件名、release 标签）里，不允许出现在用户读得到的文字上。
 */
private val LEGACY_BRAND = Regex("青简|[Qq]ingjian|好好|[Hh]aohao")

private val TRANSLATION_SOURCE_KEYS =
    listOf(
        "bilingual_source_qingjian_en",
        "bilingual_source_qingjian_en_short",
    )

private val STRING_ENTRY = Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""", RegexOption.DOT_MATCHES_ALL)

private fun labels(locale: String): Map<String, String> = File("src/main/res/$locale/strings.xml").readText().let { text ->
    STRING_ENTRY.findAll(text).associate { it.groupValues[1] to it.groupValues[2] }
}

class TranslationSourceLabelTest :
    StringSpec({
        "任何语言的译词来源标签都不含旧品牌名" {
            val locales =
                File("src/main/res").listFiles { file -> file.isDirectory && file.name.startsWith("values") }!!
                    .filter { File(it, "strings.xml").isFile }
            // 只判标签值：资源 key 本身带 qingjian，属保留的技术标识符
            val offenders =
                locales.flatMap { dir ->
                    val labels = labels(dir.name)
                    TRANSLATION_SOURCE_KEYS
                        .mapNotNull { key -> labels[key]?.let { key to it } }
                        .filter { (_, value) -> value.contains(LEGACY_BRAND) }
                        .map { (key, value) -> "${dir.name} - $key = $value" }
                }
            offenders.shouldBeEmpty()
        }

        "长标签按语言命名并保留词条量" {
            val en = labels("values")
            en.getValue("bilingual_source_qingjian_en") shouldContain "English"
            en.getValue("bilingual_source_qingjian_en") shouldContain "232k"
            val zh = labels("values-zh-rCN")
            zh.getValue("bilingual_source_qingjian_en") shouldBe "英语（23.2万）"
        }
    })
