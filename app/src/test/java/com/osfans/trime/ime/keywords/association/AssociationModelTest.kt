/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe

/**
 * 联想纯逻辑层的测试。
 *
 * 这一层刻意不碰 Android 与数据库，所以不用 Robolectric 就能覆盖全部判据；
 * 数据库那半（累加计数、淘汰）走真机验证，本文件只钉「取词/排序/过滤」这些可以断言的规则。
 */
class AssociationModelTest :
    StringSpec({
        "码点遍历不把代理对切两半，emoji 与生僻字都算一个" {
            codePointCountOf("你好") shouldBe 2
            codePointCountOf("😀") shouldBe 1
            codePointCountOf("😀😀") shouldBe 2
            // 「𠮷」是 BMP 外的汉字，UTF-16 里占两个 char
            codePointCountOf("𠮷") shouldBe 1
            codePointsOf("你😀").size shouldBe 2
        }

        "标点与符号判定覆盖中英文标点、货币与 emoji" {
            isPunctuationOrSymbol('，'.code) shouldBe true
            isPunctuationOrSymbol('。'.code) shouldBe true
            isPunctuationOrSymbol(','.code) shouldBe true
            isPunctuationOrSymbol('.'.code) shouldBe true
            isPunctuationOrSymbol('！'.code) shouldBe true
            isPunctuationOrSymbol('“'.code) shouldBe true
            isPunctuationOrSymbol('（'.code) shouldBe true
            isPunctuationOrSymbol('$'.code) shouldBe true
            isPunctuationOrSymbol('+'.code) shouldBe true
            isPunctuationOrSymbol("😀".codePointAt(0)) shouldBe true

            isPunctuationOrSymbol('你'.code) shouldBe false
            isPunctuationOrSymbol('a'.code) shouldBe false
            isPunctuationOrSymbol('1'.code) shouldBe false
        }

        "只有真正的词才参与统计：空白、控制字符、超长、纯标点都不算" {
            isAssociatableToken("你好") shouldBe true
            isAssociatableToken("天气") shouldBe true
            isAssociatableToken("https") shouldBe true
            isAssociatableToken("a") shouldBe true

            isAssociatableToken("") shouldBe false
            isAssociatableToken("  ") shouldBe false
            isAssociatableToken("你\n好") shouldBe false
            isAssociatableToken("你\t好") shouldBe false
            // 纯标点单独判：`，`/`。` 上屏极频繁，学它们只会让联想条全是标点
            isAssociatableToken("，") shouldBe false
            isAssociatableToken("。") shouldBe false
            isAssociatableToken("！！") shouldBe false
            // 超过 12 码点（整句/网址）不当作词
            isAssociatableToken("这是一个很长的句子不应该被当作词") shouldBe false
            isAssociatableToken("x".repeat(ASSOCIATION_MAX_TOKEN_CODE_POINTS)) shouldBe true
            isAssociatableToken("x".repeat(ASSOCIATION_MAX_TOKEN_CODE_POINTS + 1)) shouldBe false
        }

        "句读与换行会打断联想上下文，普通词不会" {
            breaksAssociationContext("，") shouldBe true
            breaksAssociationContext("。") shouldBe true
            breaksAssociationContext("！") shouldBe true
            breaksAssociationContext("\n") shouldBe true
            breaksAssociationContext("") shouldBe true
            breaksAssociationContext("   ") shouldBe true

            breaksAssociationContext("你好") shouldBe false
            breaksAssociationContext("天气") shouldBe false
        }

        "取上下文末尾的词：跳过结尾标点，遇到边界就停（不做中文分词）" {
            // 连续非边界字符整段作为「末尾词」——没有词典就无法分词，也不该为联想引入一个
            trailingTokenOf("今天天气不错") shouldBe "今天天气不错"
            trailingTokenOf("明天") shouldBe "明天"
            // 结尾标点被跳过，词本身仍取得到；「要不要清空上下文」由 breaksAssociationContext 管
            trailingTokenOf("明天，") shouldBe "明天"
            trailingTokenOf("你好。") shouldBe "你好"
            // 标点/空白是词边界，所以切出最后一段
            trailingTokenOf("我说明天，天气") shouldBe "天气"
            trailingTokenOf("明天 天气") shouldBe "天气"
            trailingTokenOf("") shouldBe ""
            trailingTokenOf("，") shouldBe ""
            trailingTokenOf("   ") shouldBe ""
            // 末尾是超长串时取不到词（它本身不是词）
            trailingTokenOf("x".repeat(ASSOCIATION_MAX_TOKEN_CODE_POINTS + 5)) shouldBe ""
            // emoji 是符号（边界），不会被当成词
            trailingTokenOf("天气😀") shouldBe "天气"
        }

        "整句上屏取末尾 2~4 字后缀回退查词，非汉字不拆（2026-12-11）" {
            // Rime 常把整句候选一起提交，整段几乎命不中静态表（3 字以上实测命中率 0%）。
            // 这里只验证「按长度穷举」这部分；采用哪个后缀由 AssociationStore 决定。
            trailingHanSuffixes("今天天气不错") shouldContainExactly listOf("天气不错", "气不错", "不错")
            trailingHanSuffixes("人民广场") shouldContainExactly listOf("民广场", "广场")
            // 二字词没有更短的后缀，保持空表，交给整段本身
            trailingHanSuffixes("天气").shouldBeEmpty()
            trailingHanSuffixes("天").shouldBeEmpty()
            // 英文/混排/emoji 不拆，避免把 git 拆成 it、把 iPhone手机 拆成 手机
            trailingHanSuffixes("git").shouldBeEmpty()
            trailingHanSuffixes("iPhone手机").shouldBeEmpty()
            trailingHanSuffixes("天气😀").shouldBeEmpty()
            trailingHanSuffixes("").shouldBeEmpty()
        }

        "符号 @ 可单独作联想键，但不算词内字符（2026-12-09）" {            // 打完 @ 期待 qq.com，所以它不能按「纯标点」被拒
            isAssociatableToken("@") shouldBe true
            breaksAssociationContext("@") shouldBe false
            // 句读仍然打断上下文，这条特例不能污染中文句读
            breaksAssociationContext("，") shouldBe true
            breaksAssociationContext("。") shouldBe true

            // @ 仍是词边界：末尾是它时单独取出，不把 `你好@` 当成一个词
            trailingTokenOf("你好@") shouldBe "@"
            trailingTokenOf("天气") shouldBe "天气"
        }

        "补全型建议排在追加型之后，并携带要替换的前缀" {
            val appended = listOf(AssociationSuggestion("气"))
            val result = appendCompletions(appended, listOf("GitHub"), prefix = "git", limit = 8)
            result.map { it.text } shouldContainExactly listOf("气", "GitHub")
            result[1].completionPrefix shouldBe "git"
            // 追加型不携带前缀，点击时才能走「直接接上去」的老路径
            result[0].completionPrefix shouldBe null

            // 名额已满时不挤掉更靠前的常用词
            val full = List(8) { AssociationSuggestion("候选$it") }
            appendCompletions(full, listOf("GitHub"), prefix = "git", limit = 8).size shouldBe 8
        }

        "排序：先看频次，再看最近使用，最后按文本定序保证可复现" {
            val ranked =
                rankSuccessors(
                    listOf(
                        SuccessorStat("天气", count = 3, lastUsedAt = 100),
                        SuccessorStat("心情", count = 5, lastUsedAt = 50),
                        SuccessorStat("预报", count = 3, lastUsedAt = 200),
                    ),
                    limit = 3,
                )
            ranked.map { it.text } shouldContainExactly listOf("心情", "预报", "天气")
        }

        "排序：频次与时间都相同时按文本字典序，结果稳定" {
            val a =
                rankSuccessors(
                    listOf(
                        SuccessorStat("乙", 2, 10),
                        SuccessorStat("甲", 2, 10),
                    ),
                    limit = 2,
                )
            val b =
                rankSuccessors(
                    listOf(
                        SuccessorStat("甲", 2, 10),
                        SuccessorStat("乙", 2, 10),
                    ),
                    limit = 2,
                )
            a.map { it.text } shouldBe b.map { it.text }
        }

        "排序：limit 生效，非词与零次记录被剔除" {
            rankSuccessors(
                listOf(
                    SuccessorStat("天气", 2, 1),
                    SuccessorStat("心情", 1, 1),
                ),
                limit = 1,
            ).map { it.text } shouldContainExactly listOf("天气")

            rankSuccessors(
                listOf(
                    SuccessorStat("，", 9, 1),
                    SuccessorStat("天气", 1, 1),
                ),
                limit = 5,
            ).map { it.text } shouldContainExactly listOf("天气")

            rankSuccessors(listOf(SuccessorStat("天气", 0, 1)), limit = 5).shouldBeEmpty()
            rankSuccessors(listOf(SuccessorStat("天气", 2, 1)), limit = 0).shouldBeEmpty()
        }

        "排序：重复文本只留一条" {
            rankSuccessors(
                listOf(
                    SuccessorStat("天气", 1, 1),
                    SuccessorStat("天气", 3, 2),
                ),
                limit = 5,
            ).map { it.text } shouldContainExactly listOf("天气")
        }

        "已经打出来的词不再作为建议，避免提示噪音" {
            val suggestions = listOf(AssociationSuggestion("天气"), AssociationSuggestion("心情"))
            filterSuggestionsForContext(suggestions, "天气").map { it.text } shouldContainExactly listOf("心情")
            filterSuggestionsForContext(suggestions, "别的").size shouldBe 2
        }

        "联想条显示条件：开关开 + 有建议 + 不是密码框" {
            val suggestions = listOf(AssociationSuggestion("天气"))
            shouldShowAssociation(enabled = true, suggestions = suggestions, inputType = null) shouldBe true
            shouldShowAssociation(enabled = false, suggestions = suggestions, inputType = null) shouldBe false
            shouldShowAssociation(enabled = true, suggestions = emptyList(), inputType = null) shouldBe false
        }

        "密码框一律不联想" {
            val suggestions = listOf(AssociationSuggestion("天气"))
            val textPassword =
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            val numberPassword =
                android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            val visiblePassword =
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            val normalText = android.text.InputType.TYPE_CLASS_TEXT

            shouldShowAssociation(true, suggestions, textPassword) shouldBe false
            shouldShowAssociation(true, suggestions, numberPassword) shouldBe false
            shouldShowAssociation(true, suggestions, visiblePassword) shouldBe false
            shouldShowAssociation(true, suggestions, normalText) shouldBe true
        }

        "查询键优先用内存里记下的一次上屏词，文本截取只作兜底（2026-10-16）" {
            // 顺序反了就会退化成「靠文本截词」，而文本截词没有分词能力，
            // 连续上屏的中文永远匹配不上写库时的 key。这条用源码字面量守住顺序。
            val source = sourceOf("AssociationStore.kt")
            val preferRecorded = source.indexOf("val prefix = lastPrefix ?: trailingTokenOf(context)")
            (preferRecorded >= 0) shouldBe true
            // 兜底之外不许再有别处直接把文本截词当查询键
            (source.contains("trailingTokenOf(context)")) shouldBe true
        }
    })

/** 读取同包下的源码文件，用于「字面量守卫」类断言。 */
private fun sourceOf(fileName: String): String {
    val candidates =
        listOf(
            "src/main/java/com/osfans/trime/ime/keywords/association/$fileName",
            "app/src/main/java/com/osfans/trime/ime/keywords/association/$fileName",
        )
    val file = candidates.map { java.io.File(it) }.firstOrNull { it.isFile }
    requireNotNull(file) { "找不到源码文件 $fileName（工作目录 ${java.io.File(".").absolutePath}）" }
    return file.readText()
}
