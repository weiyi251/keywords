/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val CANDIDATE_ITEM = "src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt"

/**
 * 视图层在 JVM 单测里跑不起来（android.graphics 一律 Stub!），
 * 这里的守护只能是源码不变量；真正的观感靠真机走查（HANDOFF 有截图记录）。
 */
class CandidateItemUiAlignmentTest :
    StringSpec({
        "格内靠左必须落在 horizontalBias 上，光设 text.gravity 没用" {
            val source = File(CANDIDATE_ITEM).readText()
            // 候选字是 wrapContent，text.gravity 只管视图内部；格内水平位置由注释链的
            // horizontalBias 决定，靠左时必须置 0（0.5 就是居中）。
            source shouldContain "private fun alignReadableSource()"
            source shouldContain "val bias = if (alignsLeft()) 0f else 0.5f"
            source shouldContain "for (aligned in arrayOf(text, comment))"
            // renderCandidateText 必须真的调用它，不然就是死代码
            "renderCandidateText\\(item: CandidateProto\\) \\{[\\s\\S]*?alignReadableSource\\(\\)".toRegex()
                .containsMatchIn(source) shouldBe true
        }

        "所有候选格一律靠左，不因高亮挪到第几格而翻回居中（2026-10-15）" {
            val source = File(CANDIDATE_ITEM).readText()
            // 旧行为：靠左挂在 readableSource 上，而它含 boundFirstCandidate（只有 position == 0 为真），
            // 于是同一个候选会因高亮移到第 2 格而从靠左翻成居中——用户报的「候选词偶尔还是会居中」。
            // 现在对齐由独立的 alignsLeft() 决定，且恒为真；缩字号仍走 readableSource()。
            source shouldContain "private fun alignsLeft(): Boolean = true"
            source shouldContain "private val itemGravity = Gravity.LEFT or Gravity.CENTER_VERTICAL"
            // 三处对齐点都必须问 alignsLeft，不能再问 readableSource
            source shouldContain
                "text.gravity = if (alignsLeft()) Gravity.LEFT or Gravity.CENTER_VERTICAL else itemGravity"
            source shouldContain
                "if (alignsLeft()) Gravity.LEFT or Gravity.TOP else Gravity.CENTER_HORIZONTAL or Gravity.TOP"
            Regex("(text|translation)\\.gravity = if \\(readableSource\\(\\)\\)")
                .containsMatchIn(source) shouldBe false
            // 缩字号统一用 Proportional：装得下不缩，装不下（长首格/整句格/非高亮格）缩进格宽，
            // 不再让高亮首格用 Mode.None 溢出被候选栏裁字（2026-12-13）。
            source shouldContain "text.scaleMode = AutoScaleTextView.Mode.Proportional"
            source shouldNotContain "AutoScaleTextView.Mode.None"
        }

        "注释位三档都靠左，不留 centerHorizontally 把字推回中间" {
            val source = File(CANDIDATE_ITEM).readText()
            // 默认主题是 right，但 top / overlay 两档若仍用居中约束，换主题就会退回居中
            source shouldNotContain "centerHorizontally()"
            source shouldNotContain "centerInParent()"
            source shouldContain "horizontalBias = itemHorizontalBias"
        }

        "候选字一行排到底，格子宽完全由排版端给定" {
            // 老实现按格子宽判定 wraps、再放开 2 行——一行长到两行整栏就变高，输入法窗口跟着变高，
            // 毛玻璃背景图按新高度重缩放一次，就是用户看到的「壁纸跳了一下」（2026-10-08）
            val source = File(CANDIDATE_ITEM).readText()
            source shouldContain "text.isSingleLine = true"
            source shouldContain "text.maxWidth = Int.MAX_VALUE"
            source shouldNotContain "innerWidth"
            source shouldNotContain "sourceWraps"
        }

        "整句格从头显示，不再按自然宽扩格滚到尾部" {
            val source = File(CANDIDATE_ITEM).readText()
            // 按自然宽扩格 + 滚到尾部是旧整句条设计：句头被切掉，看起来只剩译文
            source shouldNotContain "sentenceCandidateContentWidth"
            source shouldContain "followSourceTail && !readableSourceViewport"
        }

        "高亮格永远有底色" {
            // 底色只看高不高亮，不能被「译文挪去别处」这类模式分支连带吃掉（2026-10-07）
            val source = File(CANDIDATE_ITEM).readText()
            source shouldContain "val contentColor = if (highlighted) hlBackColor else Color.TRANSPARENT"
        }

        "三档模式共用一套候选格，格内不再有整句条那套分支" {
            // 2026-10-08 用户拍板：三种译词模式的 UI 统一成自适应那套，模式只改取哪条译文。
            // 这条守护防止 separateTranslationLane 那套分支被重新引回来。
            val source = File(CANDIDATE_ITEM).readText()
            source shouldNotContain "separateTranslationLane"
            source shouldContain "!translationText.isNullOrEmpty() -> View.VISIBLE"
            // 每帧只查一次库：译文由调用端随格子带进来，视图自己不许再查第二次。
            // 「显示哪条、要不要藏掉」的判据因此只可能有一份（详见 translationDisplay 的数字用例）。
            source shouldNotContain "defaultBilingualCandidatePresenter.present(item)"
            source shouldContain "presentation: CandidatePresentation"
        }
    })
