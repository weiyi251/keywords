/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 内置常用搭配词库的测试。
 *
 * 背景：联想原先只从用户自己的上屏历史里学，新装用户历史为空 → 开关即使打开也看不到
 * 任何建议。内置词库让冷启动也有常用搭配；用户自己的历史始终优先，内置只用来补空位。
 */
class BuiltinAssociationsTest :
    StringSpec({
        "覆盖高频搭配：打完「明天」「天气」能接上常见后继" {
            builtinSuccessorsOf("明天") shouldContain "天气"
            builtinSuccessorsOf("天气") shouldContain "不错"
            builtinSuccessorsOf("谢谢") shouldContain "你"
            builtinSuccessorsOf("吃饭") shouldContain "一起"
        }

        "没收录的前词返回空，不给生造建议" {
            builtinSuccessorsOf("𠮷𠮷𠮷").shouldBeEmpty()
        }

        "表内所有前词与后继都是合法词：无标点、无空白、不超长、无自映射" {
            BUILTIN_ASSOCIATIONS.isNotEmpty() shouldBe true
            for ((prefix, successors) in BUILTIN_ASSOCIATIONS) {
                isAssociatableToken(prefix) shouldBe true
                successors.isNotEmpty() shouldBe true
                for (successor in successors) {
                    isAssociatableToken(successor) shouldBe true
                    (successor != prefix) shouldBe true
                }
            }
        }

        "合并：用户历史在前，内置补空位，去重，受 limit 裁剪" {
            val history =
                listOf(
                    AssociationSuggestion("历史词一"),
                    AssociationSuggestion("天气"), // 与内置重叠，历史优先
                )
            val merged =
                mergeAssociations(
                    history = history,
                    builtin = listOf("天气", "不错", "历史词一", "预报"),
                    limit = 3,
                )
            merged.map { it.text } shouldContainExactly listOf("历史词一", "天气", "不错")
            merged[1].kind shouldBe AssociationSuggestion.Kind.HISTORY
            merged[2].kind shouldBe AssociationSuggestion.Kind.BUILTIN
        }

        "合并：内置词也要过合法性过滤，limit<=0 直接空" {
            mergeAssociations(emptyList(), listOf("，", "不错"), 3)
                .map { it.text } shouldContainExactly listOf("不错")
            mergeAssociations(emptyList(), listOf("不错"), 0).shouldBeEmpty()
        }

        "单字前词也有内置搭配：打完一个字就能联想（用户明确要求单字+词组都要）" {
            // 用户口径：打过一个字之后就该冒出可能的下一个词。
            // 词库原先全是二字词，单字上屏必然返回空——补一批高频单字。
            builtinSuccessorsOf("你") shouldContain "好"
            builtinSuccessorsOf("我") shouldContain "们"
            builtinSuccessorsOf("天") shouldContain "气"
            builtinSuccessorsOf("好") shouldContain "的"
            builtinSuccessorsOf("吃") shouldContain "饭"
            builtinSuccessorsOf("看") shouldContain "到"
            // 单字条目同样要过合法性守卫（无标点、无自映射）
        }

        "候选栏内联展示后一次给出 8 条联想候选" {
            ASSOCIATION_SUGGESTION_LIMIT shouldBe 8
        }

        "联想开关在「输入设置」分组，不再挂在剪贴板下（2026-12-09 用户要求）" {
            val prefs = File("src/main/java/com/osfans/trime/data/prefs/AppPrefs.kt").readText()
            val generalStart = prefs.indexOf("class General(")
            val clipboardStart = prefs.indexOf("class Clipboard(")
            val advancedStart = prefs.indexOf("class Advanced(")
            (generalStart >= 0 && clipboardStart > generalStart && advancedStart > clipboardStart) shouldBe true
            val general = prefs.substring(generalStart, clipboardStart)
            val clipboard = prefs.substring(clipboardStart, advancedStart)
            general.contains("val associationSuggestion = switch(") shouldBe true
            clipboard.contains("associationSuggestion") shouldBe false
        }

        "联想开关默认开启（对齐青简），内置词库解决了新用户历史为空的顾虑" {
            val prefs = File("src/main/java/com/osfans/trime/data/prefs/AppPrefs.kt").readText()
            val switch =
                Regex("""val associationSuggestion\s*=\s*switch\([\s\S]{0,260}?\)""")
                    .find(prefs)?.value ?: "missing"
            // 开关声明里 ASSOCIATION_SUGGESTION 之后的那个布尔值是默认值
            val default = Regex("""ASSOCIATION_SUGGESTION,[\s\S]{0,40}?(true|false)""").find(switch)?.groupValues?.get(1)
            default shouldBe "true"
        }
    })
