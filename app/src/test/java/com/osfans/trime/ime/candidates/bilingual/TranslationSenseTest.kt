/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.bilingual

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 一个中文词并存多个英文说法时的择一显示规则（2026-10-06）。
 * 纯函数，不碰 mmap 也不碰偏好，所以整套规则都能在这里测完。
 */
class TranslationSenseTest :
    StringSpec({
        val sep = TRANSLATION_SENSE_SEPARATOR.toString()

        "单义项原样返回" {
            pickTranslationSense("n. ability") { false } shouldBe "n. ability"
        }

        "默认显示第一条，与还没合并义项时行为一致" {
            pickTranslationSense("n. ability" + sep + "n. capability") { false } shouldBe "n. ability"
        }

        "第一条不在词书而后面某条在，才换成那条" {
            pickTranslationSense("n. ability" + sep + "n. capability") { it == "n. capability" } shouldBe "n. capability"
        }

        "第一条已命中就不动，多条命中取最靠前的" {
            pickTranslationSense("n. ability" + sep + "n. capability") { true } shouldBe "n. ability"
            pickTranslationSense("x one$sep" + "y two$sep" + "z three") { it.endsWith("three") } shouldBe "z three"
        }
    })
