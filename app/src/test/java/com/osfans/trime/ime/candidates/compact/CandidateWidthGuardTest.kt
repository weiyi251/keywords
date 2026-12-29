/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import com.osfans.trime.ime.candidates.candidateRequiredCellWidth
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File
import kotlin.math.ceil

/**
 * 候选末字偶发被裁的守卫（2026-12-12 起）。
 *
 * 2026-12-26 复查「晚了→晚、控制→控，点击上屏全词正确」：12-17 的「手钉像素宽
 * `lp.width = desired` + `Mode.None` 手绘 drawText」在链重排/格子复用时仍偶发让文字视图
 * 拿到约一个字宽，把末字静默裁掉。紧凑候选字因此交回 TextView 原生测量与绘制，并恢复
 * wrapContent（格宽仍由 `ensureCandidateTextFits` 保底，不缩字号也不加省略号）。
 *
 * 本项目无 Robolectric，视图测量/绘制跑不了 JVM 单测，故守源码不变量。
 */
class CandidateWidthGuardTest :
    StringSpec({
        "排版端候选字宽度必须向上取整并带 2px 安全余量" {
            val source =
                File("src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt")
                    .readText()
            source shouldContain "CANDIDATE_TEXT_WIDTH_SAFETY_PX = 2"
            source shouldContain "ceil(candidateTextPaint.measureText(candidate.text))"
            source shouldContain "+ CANDIDATE_TEXT_WIDTH_SAFETY_PX"
        }

        "紧凑候选字必须走 TextView 原生测量与绘制，且保持 wrapContent 不加省略号" {
            val ui =
                File("src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt")
                    .readText()
            // 紧凑模式（!isExpanded）开启原生路径，并显式关闭 ellipsize
            ui shouldContain "useNativeLayout = !isExpanded"
            ui shouldContain "if (useNativeLayout) ellipsize = null"
            // sizeSourceToContent 不再手钉像素宽，而是统一恢复 WRAP_CONTENT
            val sizeBody =
                Regex("""private fun sizeSourceToContent\(\) \{[\s\S]*?\n    \}""")
                    .find(ui)
                    ?.value.orEmpty()
            sizeBody shouldContain "lp.width = ViewGroup.LayoutParams.WRAP_CONTENT"
            sizeBody shouldNotContain "measureText"
            sizeBody shouldNotContain "lp.width = desired"
            // 格宽保底仍在：格子不够宽时用视图 Paint 复核撑开，给 wrapContent 足够的 AT_MOST 空间
            ui shouldContain "ensureCandidateTextFits(item)"
            ui shouldContain "text.paint.measureText(item.text)"
            ui shouldContain "params.width = required"
        }

        "AutoScaleTextView 在 useNativeLayout 下必须把测量、布局、绘制和基线全部交回 TextView" {
            val astv =
                File("src/main/java/com/osfans/trime/ime/core/AutoScaleTextView.kt")
                    .readText()
            val measureBody =
                Regex("""override fun onMeasure\([\s\S]*?\n    \}""")
                    .find(astv)
                    ?.value.orEmpty()
            measureBody shouldContain "if (wrapsText || useNativeLayout)"
            measureBody shouldContain "super.onMeasure(widthMeasureSpec, heightMeasureSpec)"

            val drawBody =
                Regex("""override fun onDraw\(canvas: Canvas\) \{[\s\S]*?\n    \}""")
                    .find(astv)
                    ?.value.orEmpty()
            drawBody shouldContain "if (wrapsText || useNativeLayout)"
            drawBody shouldContain "super.onDraw(canvas)"

            val layoutBody =
                Regex("""override fun onLayout\([\s\S]*?\n    \}""")
                    .find(astv)
                    ?.value.orEmpty()
            layoutBody shouldContain "if (useNativeLayout)"
            layoutBody shouldContain "super.onLayout(changed, left, top, right, bottom)"

            astv shouldContain "if (useNativeLayout) return super.getBaseline()"
        }

        "边界宽度：格宽刚好等于候选字自然宽时仍要留下完整字形宽" {
            val padding = 27
            val required =
                candidateRequiredCellWidth(
                    textMeasuredWidth = 110.0f,
                    commentMeasuredWidth = 0f,
                    commentOnRight = true,
                    commentGapPx = 3,
                    horizontalPaddingPx = padding,
                )
            required shouldBe 166
            (required - padding * 2) shouldBeGreaterThan ceil(110.0f).toInt()
        }

        "测量宽度带小数时先向上取整再留 2px 余量" {
            val padding = 27
            val measured = 110.4f
            val required =
                candidateRequiredCellWidth(
                    textMeasuredWidth = measured,
                    commentMeasuredWidth = 0f,
                    commentOnRight = true,
                    commentGapPx = 3,
                    horizontalPaddingPx = padding,
                )
            required shouldBe 167
            (required - padding * 2) shouldBeGreaterThan ceil(measured).toInt()
        }

        "右侧注释把注释宽与间隔一起计入，顶部/叠加取较大值" {
            val right =
                candidateRequiredCellWidth(
                    textMeasuredWidth = 110.0f,
                    commentMeasuredWidth = 104.2f,
                    commentOnRight = true,
                    commentGapPx = 3,
                    horizontalPaddingPx = 27,
                )
            right shouldBe 112 + 108 + 54
            val stacked =
                candidateRequiredCellWidth(
                    textMeasuredWidth = 110.0f,
                    commentMeasuredWidth = 104.2f,
                    commentOnRight = false,
                    commentGapPx = 3,
                    horizontalPaddingPx = 27,
                )
            stacked shouldBe 112 + 54
        }

        "右侧注释不再走可压缩的水平链，文字只锚左侧" {
            val ui =
                File("src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt")
                    .readText()
            ui shouldNotContain "endToStartOf(comment)"
            ui shouldContain "startToEndOf(text, ctx.dp(1))"
            val rightBranch =
                ui.substringAfter("GeneralStyle.CommentPosition.RIGHT -> {")
                    .substringBefore("GeneralStyle.CommentPosition.TOP -> {")
            rightBranch shouldNotContain "horizontalChainStyle"
            rightBranch shouldNotContain "horizontalBias"
            rightBranch shouldNotContain "endOfParent"
            ui shouldContain "candidateRequiredCellWidth("
            ui shouldContain "Layout.getDesiredWidth(item.text, text.paint)"
        }

        "紧凑候选字原生测量按完整串宽兜底，不被 AT_MOST 压窄" {
            val astv =
                File("src/main/java/com/osfans/trime/ime/core/AutoScaleTextView.kt")
                    .readText()
            val measureBody =
                Regex("""override fun onMeasure\([\s\S]*?\n    \}""")
                    .find(astv)
                    ?.value.orEmpty()
            measureBody shouldContain "if (useNativeLayout)"
            measureBody shouldContain "naturalLayoutWidth()"
            measureBody shouldContain "MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)"
            astv shouldContain "Layout.getDesiredWidth(text, paint)"
        }
    })
