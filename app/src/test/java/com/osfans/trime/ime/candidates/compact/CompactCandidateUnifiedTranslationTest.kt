/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val DELEGATE = "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt"
private const val STRIP = "src/main/java/com/osfans/trime/ime/candidates/compact/SentenceTranslationStrip.kt"
private const val PREVIEW = "src/main/java/com/osfans/trime/ime/candidates/compact/SentenceTranslationPreviewWindow.kt"
private const val BAR = "src/main/java/com/osfans/trime/ime/bar/InputBarDelegate.kt"
private const val ITEM = "src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt"

/**
 * 三档译词模式统一走「译文进候选格」那套 UI 的守护（2026-10-08）。
 * 用户口径：单词优先／自适应／句子优先三套 UI 不一致引出一堆 bug，统一成自适应那套，
 * 模式只改「高亮格取哪条译文」，不改排版。Delegate 依赖整套 DI，JVM 单测跑不起来，
 * 取词、量宽与栏高回填只能用源码不变量钉住；观感靠真机截图走查。
 */
class CompactCandidateUnifiedTranslationTest :
    StringSpec({
        "整句条和它的预览窗删干净，排版只剩一条路" {
            File(STRIP).exists() shouldBe false
            File(PREVIEW).exists() shouldBe false
            val delegate = File(DELEGATE).readText()
            delegate shouldNotContain "sentenceStrip"
            delegate shouldNotContain "separateTranslationLane"
            delegate shouldNotContain "fitSentenceFirstCandidateRow"
            delegate shouldNotContain "sentenceCandidateBudget"
            // 候选 RecyclerView 不再被钉死高度、也不再为整句条让出右边距，高度全由内容撑
            delegate shouldNotContain "view.updateLayoutParams"
            val item = File("src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt").readText()
            item shouldNotContain "separateTranslationLane"
        }

        "高亮格取译文的优先级：手动整句 > 整句优先的云端整句 > 词典译词" {
            val delegate = File(DELEGATE).readText()
            // 手动分支先试译文，翻不出来（云端不可用）退失败提示，不再一片空白
            delegate shouldContain "manualSentenceTranslationHint()"
            delegate shouldContain "?: manualSentenceFailureHint()?.let {"
            delegate shouldContain "else -> sentenceTranslationHint(item) ?: dictionary"
            // 整句译文不受各模式的宽度筛选影响——再长也是换行，不是藏掉
            Regex("""sentenceTranslationHint\(item[\s\S]*?translationRequiredWidth\(text\)""")
                .containsMatchIn(delegate) shouldBe true
        }

        "整句译文只在整句优先模式或按了「译」之后才进格子" {
            val delegate = File(DELEGATE).readText()
            delegate shouldContain "if (!manual && !isSentenceMode()) return null"
            // 编辑框不可信（密码框）时一律不送云端，手动也一样
            delegate shouldContain "if (!cloudCandidateController.allowsSentencePreview) return null"
            // 自动整句要等词书揭示；手动整句是用户明确按的，不再等
            delegate shouldContain "if (!manual && revealController.state != CandidateTranslationRevealState.READY) return null"
        }

        "手动整句挂着时不许再发自动整句请求，也不许为回调重排" {
            val delegate = File(DELEGATE).readText()
            // 装机实测：会话 update() 会先 invalidate 上一次请求，「译」的结果点完 1ms 就没了
            Regex("""fun requestSentence\(\) \{[\s\S]*?isManualSentenceActive\) return""")
                .containsMatchIn(delegate) shouldBe true
            // 整句状态每次回调都触发，只比高亮格实际显示的那条文本，否则静置时每秒重排四百多次
            delegate shouldContain "displayedSentenceTranslation() != lastDisplayedSentence"
            delegate shouldContain "lastDisplayedSentence = primaryCandidate?.let { translationHints[it]?.text }"
        }

        "栏高是常量：候选字和译词都不许换第二行" {
            val delegate = File(DELEGATE).readText()
            // 整句译文晚到要一起决定格子宽度。不换行不等于不用量宽——格子仍要按译词加宽，
            // 否则高亮格停在候选字宽度上，译词直接被省略号吃掉半截。
            delegate shouldContain "val translationWidths = candidates.map { translationHints[it]?.requiredWidth ?: 0 }"
            delegate shouldContain "it.translationWidths == translationWidths"
            // 排版端不再往栏高回填行数，也不再有"高亮格宽到换行"这回事
            delegate shouldNotContain "setTranslationLines"
            delegate shouldNotContain "setWideSourceRow"
            delegate shouldNotContain "translationLineCount"

            val bar = File(BAR).readText()
            bar shouldNotContain "wideSourceRow"
            bar shouldNotContain "translationLines"
            bar shouldNotContain "extraSourceLines"
            // 译文窗那条兜底高度是按"译文占两行"算的，留着它等于把两行又请回来
            bar shouldNotContain "bilingualSentenceThemedHeight"

            val item = File(ITEM).readText()
            item shouldNotContain "translation.maxLines"
            item shouldNotContain "val wraps = readableSource()"
            item shouldNotContain "sourceWraps"
            item shouldContain "text.isSingleLine = true"
            item shouldContain "maxLines = 1"
        }

        "一行装不下就整栏往右延伸，候选栏必须能横向滑动" {
            val delegate = File(DELEGATE).readText()
            // LinearLayoutManager 里那句 canScrollHorizontally() = false 是"永远一行装完"时代的产物；
            // 排版端已经不夹宽不丢格了，再锁死横向滑动，后面的候选就彻底看不见了。
            delegate shouldNotContain "canScrollHorizontally"
            delegate shouldContain "override fun canScrollVertically(): Boolean = false"
            // 排版端不许再把格子缩回行宽以内
            delegate shouldNotContain "shrinkWidth"
            delegate shouldNotContain "coerceAtMost(availableWidth)"
            Regex("""fun fitCompactCandidateRow[\s\S]*?return selected\.mapIndexed""")
                .containsMatchIn(delegate) shouldBe true
        }
    })
