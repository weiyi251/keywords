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

        "候选字一律用 Proportional 缩字号兜底，不许 Mode.None 溢出被裁" {
            // 2026-12-13：以前高亮首格与整句格用 Mode.None，长候选词（整句）宽过候选栏时
            // 直接溢出被右边缘裁掉半截字——用户报的「第一个候选词汉字显示不全」。
            // 现在统一 Proportional：装得下原字号不缩，装不下才缩进格宽。
            itemUi shouldContain "text.scaleMode = AutoScaleTextView.Mode.Proportional"
            itemUi shouldNotContain "AutoScaleTextView.Mode.None"
            itemUi shouldNotContain "private fun readableSource(): Boolean"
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
    })

/**
 * 纯 Kotlin 复刻 `changed` 判断的语义：排版输入变了就必须重排。
 */
private data class ViewportState(
    val source: String?,
    val width: Int,
    val contentWidth: Int,
    val followTail: Boolean,
)

private fun needsRelayout(prev: ViewportState, next: ViewportState): Boolean =
    prev.source != next.source ||
        prev.width != next.width ||
        prev.contentWidth != next.contentWidth ||
        prev.followTail != next.followTail

class CandidateBarViewportRelayoutTest :
    StringSpec({
        val base = ViewportState("你好", 240, 240, followTail = false)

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