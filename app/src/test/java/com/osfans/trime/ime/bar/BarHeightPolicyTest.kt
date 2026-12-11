/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 栏高算式从视图层抽出来之后，这里直接断数字。
 * 单位是 dp，视图层负责转像素，所以不需要真机就能守住「栏高是常量」这条不变量。
 */
class BarHeightPolicyTest :
    StringSpec({
        "不预留译词行时栏高就是主题高与候选字行的较大值" {
            candidateBarContentHeight(
                themedHeight = 88,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = false,
                reservePhoneticLine = false,
            ) shouldBe 100
            candidateBarContentHeight(
                themedHeight = 120,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = false,
                reservePhoneticLine = true,
            ) shouldBe 120
        }

        "预留译词行才加一行高，音标行要两个开关都开才加" {
            candidateBarContentHeight(
                themedHeight = 88,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = true,
                reservePhoneticLine = false,
            ) shouldBe 126
            candidateBarContentHeight(
                themedHeight = 88,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = true,
                reservePhoneticLine = true,
            ) shouldBe 144
            // 译词行关掉了，单独开音标行不该凭空多出一条带子
            candidateBarContentHeight(
                themedHeight = 88,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = false,
                reservePhoneticLine = true,
            ) shouldBe 100
        }

        "栏高不看当前候选排了几行：同一个偏好组合永远算出同一个值" {
            val once = candidateBarContentHeight(
                themedHeight = 88,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = true,
                reservePhoneticLine = true,
            )
            val twice = candidateBarContentHeight(
                themedHeight = 88,
                sourceRowHeight = 100,
                translationLineHeight = 26,
                phoneticLineHeight = 18,
                reserveTranslationLine = true,
                reservePhoneticLine = true,
            )
            once shouldBe twice
        }

        "引擎没就绪退回主题高，就绪后与打字前后共用一个高度" {
            candidateBarTargetHeight(
                runtimeReady = false,
                translationActive = true,
                showingTab = false,
                contentHeight = 144,
                phoneticThemedHeight = 160,
                themedHeight = 88,
            ) shouldBe 88
            candidateBarTargetHeight(
                runtimeReady = true,
                translationActive = false,
                showingTab = false,
                contentHeight = 144,
                phoneticThemedHeight = 160,
                themedHeight = 88,
            ) shouldBe 144
        }

        "译文带开着时兜一档音标行高度，Tab 档不兜" {
            candidateBarTargetHeight(
                runtimeReady = true,
                translationActive = true,
                showingTab = false,
                contentHeight = 144,
                phoneticThemedHeight = 160,
                themedHeight = 88,
            ) shouldBe 160
            candidateBarTargetHeight(
                runtimeReady = true,
                translationActive = true,
                showingTab = true,
                contentHeight = 144,
                phoneticThemedHeight = 160,
                themedHeight = 88,
            ) shouldBe 144
        }

        "展开全部候选时把整栏高度让给面板，收起后归还" {
            reclaimableBarHeight(barTotalHeight = 194, unrolledCandidatesVisible = false, hideQuickBar = false) shouldBe 0
            reclaimableBarHeight(barTotalHeight = 194, unrolledCandidatesVisible = true, hideQuickBar = false) shouldBe 194
            // 工具栏本来就没显示，没有高度可让
            reclaimableBarHeight(barTotalHeight = 194, unrolledCandidatesVisible = true, hideQuickBar = true) shouldBe 0
            reclaimableBarHeight(barTotalHeight = 194, unrolledCandidatesVisible = false, hideQuickBar = true) shouldBe 0
        }
    })
