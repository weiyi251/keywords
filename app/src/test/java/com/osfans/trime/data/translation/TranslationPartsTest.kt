/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.translation

import com.osfans.trime.data.footprints.displaySavedEnglish
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class TranslationPartsTest :
    StringSpec({
        "splits a whitelisted part-of-speech prefix" {
            splitTranslationPos("v. chew") shouldBe TranslationParts("v.", "chew")
            splitTranslationPos("adj. beautiful") shouldBe TranslationParts("adj.", "beautiful")
            splitTranslationPos("n. mound") shouldBe TranslationParts("n.", "mound")
        }

        "keeps plain translations untouched" {
            splitTranslationPos("hello") shouldBe TranslationParts(null, "hello")
            splitTranslationPos("give somebody a hand") shouldBe TranslationParts(null, "give somebody a hand")
        }

        "does not treat non-POS dotted prefixes as part of speech" {
            splitTranslationPos("e.g. for example") shouldBe TranslationParts(null, "e.g. for example")
            splitTranslationPos("zz. mystery") shouldBe TranslationParts(null, "zz. mystery")
        }

        "keeps a bare prefix as plain text" {
            splitTranslationPos("v.") shouldBe TranslationParts(null, "v.")
            splitTranslationPos("v. ") shouldBe TranslationParts(null, "v. ")
        }

        "拆掉词性前缀之后才是「查看释义」认的释义" {
            // 「我的单词」列表拿的是词典原文，整条传进详情页会被判成"没有可靠释义"，
            // 因为详情页的门槛 ENGLISH_MEANING 不接受句点。拆开正文再传才进得去。
            displaySavedEnglish("v. have") shouldBe null
            displaySavedEnglish(splitTranslationPos("v. have").text) shouldBe "have"
            displaySavedEnglish(splitTranslationPos("phr. like this").text) shouldBe "like this"
        }

        "下滑候选格填进去的是译词正文" {
            candidateSwipeCommitText("surely") shouldBe "surely"
            candidateSwipeCommitText("adv. surely") shouldBe "surely"
            candidateSwipeCommitText("phr. like this") shouldBe "like this"
            // 这一格没有译词，或剥掉词性后什么都不剩：返回 null，手势什么都不做
            candidateSwipeCommitText(null) shouldBe null
            candidateSwipeCommitText("") shouldBe null
            candidateSwipeCommitText("   ") shouldBe null
        }
    })
