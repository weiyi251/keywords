/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 外观种类清单与主题配色方案的对应关系。主题里改名或新增一套浅色配色，
 * 键盘主题页只会少一行或不出现该项，构建与运行都不报错——所以按静默丢数据处理。
 * 「页面用共享清单、不再抄一份 id」由 ThemePageStructureTest 守护，这里不重复。
 */
private val HOME_SOURCE = File("src/main/java/com/osfans/trime/ui/main/KeyWordsHomeFragment.kt")

private val KIND_ENTRY = Regex(""""([\w]+)"\s+to\s+R\.string\.(home_\w+)""")

private val SCHEME_ID = Regex("""^ {2}(\w+):$""", RegexOption.MULTILINE)

private val DARK_REF = Regex("""dark_scheme:\s*(\w+)""")

private fun appearanceKindsBlock(): String = HOME_SOURCE.readText()
    .substringAfter("internal val APPEARANCE_KINDS")
    .substringBefore("\n)")

private fun colorSchemeSection(): String = File("src/main/assets/shared/keywords.trime.yaml")
    .readText()
    .substringAfter("\npreset_color_schemes:")
    .substringBefore("\npreset_keyboards:")

/** 主题 yaml 里可被用户选中的配色：排掉只做夜间对照的方案。 */
private fun lightColorSchemes(): Set<String> {
    val yaml = colorSchemeSection()
    val dark = DARK_REF.findAll(yaml).map { it.groupValues[1] }.toSet()
    // 毛玻璃也是配色方案，但它在种类清单里排最后、由参数页渲染，不算四套纯色之一
    return SCHEME_ID.findAll(yaml)
        .map { it.groupValues[1] }
        .filterNot { it in dark || it == frostSchemeId() }
        .toSet()
}

/** 从源码读，不硬编码字面量：改名要连常量一起改，测试才不会自说自话。 */
private fun frostSchemeId(): String = Regex("""const val FROST_SCHEME_ID = "(\w+)"""")
    .find(File("src/main/java/com/osfans/trime/data/theme/CustomAppearance.kt").readText())!!
    .groupValues[1]

class AppearanceKindCatalogTest :
    StringSpec({
        "外观种类与主题里的浅色配色一一对应" {
            val block = appearanceKindsBlock()
            // 毛玻璃不是配色方案，由参数页渲染，缺这一行等于种类少一项
            block shouldContain "FROST_SCHEME_ID"
            val declared = KIND_ENTRY.findAll(block).map { it.groupValues[1] }.toList()
            declared shouldHaveSize 4
            declared shouldContainExactlyInAnyOrder lightColorSchemes().toList()
        }

        "毛玻璃方案声明在 preset_color_schemes 下" {
            // Theme.kt 只从 preset_color_schemes 解析配色方案。这个 id 一旦落到别的段下，
            // setColorScheme 就找不到它，自定义主题（背景图/毛玻璃/按键不透明度）整层静默失效。
            SCHEME_ID.findAll(colorSchemeSection()).map { it.groupValues[1] }.toList() shouldContain frostSchemeId()
        }

        "跟随系统深浅时，没有深浅变体的方案也要作数" {
            val frost = colorSchemeSection().substringAfter("  ${frostSchemeId()}:").substringBefore("\n  ")
            // 正因为毛玻璃不带这两个键，evaluateActiveColorScheme 的兜底分支才轮得到它
            frost shouldNotContain "light_scheme"
            frost shouldNotContain "dark_scheme"
            val resolve =
                File("src/main/java/com/osfans/trime/data/theme/ColorManager.kt")
                    .readText()
                    .substringAfter("private fun evaluateActiveColorScheme")
                    .substringBefore("自定义外观参数变化后调用")
            // 兜底回落到 defaultModeScheme，等于把用户点名选的方案换掉，叠加层随即失效
            resolve shouldContain "else -> userScheme"
            resolve shouldNotContain "else -> defaultModeScheme"
        }
    })
