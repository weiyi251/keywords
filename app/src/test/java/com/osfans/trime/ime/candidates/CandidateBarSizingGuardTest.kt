/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 候选栏两个反复出现的显示问题的守卫（2026-11-15）。
 *
 * 用户长期反馈：「候选词有时显示不全」「有时候字会变小」。这两件事看起来无关，
 * 实际是同一个设计缺陷的两面——**候选行的宽度有两个互不知情的来源**：
 *   ① 排版端：首帧 `view.width == 0` 时退到 `displayMetrics.widthPixels` 估算（整屏宽，
 *      既含系统栏、也没扣输入法视图内边距），估大了格子就排到可视区外 → 显示不全；
 *   ② 视图端：`updateCandidateViewport` 的 `changed` 判断漏了决定 `scaleMode` 的
 *      `readableSource()`，格子复用时从非高亮换高亮，提前 return → 字号停在上一轮的值
 *      → 同一行里有的字大有的字小。
 *
 * 参考对象是青简输入法的做法：它把整条候选栏交给 Rust 渲染器画成位图
 * （`qingjian-render` 的 `Layout::Strip`），Kotlin 侧只贴图与处理点击，
 * **从头就没有「视图测量」这一环**，所以不存在上述偏差。本项目是纯 Android Views 实现，
 * 无法照搬位图方案，但可以守住它的核心教训：**宽度只能有一个可信来源**。
 *
 * 本项目没有 Robolectric，布局与视图渲染跑不了 JVM 单测，沿用源码不变量写法。
 * 相对路径基准是 app 模块（`app/src/test` 的工作目录就是 `app/`）。
 */
private const val DELEGATE_PATH =
    "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt"
private const val ITEM_UI_PATH =
    "src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt"

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

class CandidateBarSizingGuardTest :
    StringSpec({
        val delegate = File(DELEGATE_PATH).readText()
        val itemUi = File(ITEM_UI_PATH).readText()

        "候选行宽度不许再用整屏像素估算" {
            // displayMetrics.widthPixels 是整屏宽度：含系统栏、不含输入法视图的内边距。
            // 拿它当候选行可用宽度，格子必然排得过宽，最后几格被挤出可视区。
            // 注意两点：① displayMetrics 本身仍用于 sp→px 换算（scaledPixels），
            // 不能整体禁；② 注释里会出现这个词，所以要按「代码形态」匹配。
            val widthPixelsInCode = Regex("""totalWidth\s*=\s*context\.resources\.displayMetrics\.widthPixels""")
            widthPixelsInCode.containsMatchIn(delegate) shouldBe false
            delegate shouldNotContain "estimatedWidth"
        }

        "宽度拿不到时不猜，挂起到布局回调再排" {
            delegate shouldContain "pendingRenderAfterLayout = true"
            delegate shouldContain "if (measuredWidth <= 0) {"
            // 挂起的渲染必须有地方补上，否则首帧之后永远不排
            delegate shouldContain "internal fun onSizeChanged(width: Int)"
        }

        "宽度变化只有一个入口" {
            // 以前 onLayoutChange 自己判 oldRight-oldLeft、update() 用估算值，两条路
            // 互不知情，中间那帧就是「显示不全」。现在统一走 onSizeChanged。
            delegate shouldContain "onSizeChanged(right - left)"
            // 旧的重复判断已删（只允许出现在注释里），用代码形态匹配
            Regex("""width != oldRight - oldLeft""").containsMatchIn(delegate) shouldBe false
            // renderCandidates 只该有「定义 + 两个入口」这三处
            delegate.countOf("renderCandidates(") shouldBe 3
        }

        "决定字号的 readableSourceViewport 必须进 changed 判断" {
            // 漏了它：展开视图格子复用时状态翻转，宽度和文本都没变 → 提前 return →
            // scaleMode 停在旧值 → 同一行里有的字大有的字小。
            itemUi shouldContain "val sourceMode = readableSourceViewport"
            itemUi shouldContain "viewportSourceMode != sourceMode"
            itemUi shouldContain "viewportSourceMode = sourceMode"
            // 状态字段本身要在
            itemUi shouldContain "private var viewportSourceMode = false"
        }

        "候选字的 scaleMode 确实由展开模式与 readableSourceViewport 决定" {
            // 这条是上面那条的前提：展开视图非整句格仍看 readableSourceViewport 决定 scaleMode，
            // 所以 sourceMode 必须继续进 changed 判断。
            itemUi shouldContain "if (!isExpanded || readableSourceViewport)"
        }

        "changed 判断里四项旧状态一个都不能少" {
            // 这四项各自对应一类「格子复用了旧状态」的显示错误，删任何一项都会退回。
            for (state in
                listOf(
                    "viewportSource != item.text",
                    "viewportWidth != width",
                    "viewportContentWidth != desiredWidth",
                    "viewportFollowTail != followSourceTail",
                )) {
                itemUi shouldContain state
            }
        }

        "紧凑候选栏一律不缩字号，格子按自然宽向右延伸" {
            // 2026-12-17 用户口径：不要缩小字号、不要裁切，字多就把候选框加宽。
            // 紧凑栏所有格 scaleMode = None；展开视图固定三列网格才保留 Proportional 兜底。
            itemUi shouldContain "AutoScaleTextView.Mode.None"
            itemUi shouldContain "if (!isExpanded || readableSourceViewport)"
            itemUi shouldContain "AutoScaleTextView.Mode.Proportional"
            // 首候选不再走单独的缩字号/宽度分支，避免「两字首候选丢第二个字」类回归
            itemUi shouldNotContain "boundFirstCandidate"
            itemUi shouldNotContain "firstCandidate"
            // 注释为空时 text→comment 的间隔必须归零，别让 GONE 控件把末字挤出视口
            itemUi shouldContain "commentParams.marginStart = gap"
            // 视图用自己真正绘制的那把 Paint 复核格宽，不够就撑开格子——
            // 两字首候选末字被裁的兜底：排版端与视图端字体/字号有偏差时也不裁字
            itemUi shouldContain "ensureCandidateTextFits(item)"
            itemUi shouldContain "text.paint.measureText(item.text)"
            itemUi shouldContain "params.width = required"
        }
    })

/**
 * 纯 Kotlin 复刻 `changed` 判断的语义：只要决定 scaleMode 的输入变了，
 * 就必须重排。用来在 JVM 上钉住「复用格子切换高亮态会重排」这条行为。
 */
private data class ViewportState(
    val source: String?,
    val width: Int,
    val contentWidth: Int,
    val followTail: Boolean,
    val sourceMode: Boolean,
)

private fun needsRelayout(prev: ViewportState, next: ViewportState): Boolean =
    prev.source != next.source ||
        prev.width != next.width ||
        prev.contentWidth != next.contentWidth ||
        prev.followTail != next.followTail ||
        prev.sourceMode != next.sourceMode

class CandidateBarViewportRelayoutTest :
    StringSpec({
        val base = ViewportState("你好", 240, 240, followTail = false, sourceMode = false)

        "只有高亮态变化也必须重排" {
            // 这就是「字变小」的复现路径：文本与宽度都没变，只有 sourceMode 翻了。
            needsRelayout(base, base.copy(sourceMode = true)) shouldBe true
        }

        "只有文本变化要重排" {
            needsRelayout(base, base.copy(source = "妳好")) shouldBe true
        }

        "只有宽度变化要重排" {
            needsRelayout(base, base.copy(width = 300)) shouldBe true
        }

        "四项都没变不重排（避免每帧重算）" {
            needsRelayout(base, base.copy()) shouldBe false
        }

        "追尾标志变化要重排" {
            needsRelayout(base, base.copy(followTail = true)) shouldBe true
        }
    })