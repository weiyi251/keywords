/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val DELEGATE = "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt"
private const val ADAPTER = "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateViewAdapter.kt"
private const val ITEM = "src/main/java/com/osfans/trime/ime/candidates/CandidateItemUi.kt"
private const val POPUP = "src/main/java/com/osfans/trime/ime/popup/PopupDelegate.kt"
private const val GESTURE = "src/main/java/com/osfans/trime/ime/keyboard/GestureFrame.kt"

/**
 * 下滑候选格「预选 + 松手上屏」的守护（2026-10-08）。
 * Delegate 依赖整套 DI，JVM 单测跑不起来；气泡画在哪、滑走时收不收，
 * 只能用源码不变量钉住，观感靠真机截图走查。
 */
class CompactCandidateSwipeTest :
    StringSpec({
        val delegate = File(DELEGATE).readText()

        "格内译文为空时，下滑第一格兜底取手动整句的译文" {
            delegate shouldContain "adapter.items.getOrNull(position)?.compactTranslation"
            delegate shouldContain "?: manualSentenceSwipeText(position)"
            // 只认「正在组的这句」的译文，上一句的缓存结果不能滑出来
            delegate shouldContain "if (!cloudCandidateController.isManualSentenceActive) return null"
            delegate shouldContain "if (state.source != source) return null"
        }

        "气泡亮的那条和松手上屏的那条是同一个出口" {
            // 两处都走 swipeDownTranslation，判据不能各写一份，否则亮 A 上 B
            val shared = Regex(
                """private fun swipeDownTranslation\(position: Int\): String\?[\s\S]*?candidateSwipeCommitText\(""",
            )
            shared.containsMatchIn(delegate) shouldBe true
            Regex("""onItemSwipeDownPreview = \{ position, bounds ->[\s\S]*?swipeDownTranslation\(position\)""")
                .containsMatchIn(delegate) shouldBe true
            Regex("""onItemSwipeDown = \{ position ->[\s\S]*?swipeDownTranslation\(position\)""")
                .containsMatchIn(delegate) shouldBe true
            // 取词逻辑只此一处，不许在回调里再抄一份
            Regex("""candidateSwipeCommitText\(\s*val swipeText""").containsMatchIn(delegate) shouldBe false
        }

        "上屏之后气泡自己收掉，不等复用回调" {
            // 候选栏整栏重排，这一格的 onSwipeDownPreviewEnd 不会再走一遍
            Regex("""onItemSwipeDown = \{ position ->\s*\n\s*//[^\n]*\n\s*popup\.dismissEntryPreview""")
                .containsMatchIn(delegate) shouldBe true
        }

        "候选格把预选态交给外层，滑回阈值以内就结束" {
            val item = File(ITEM).readText()
            item shouldContain "onSwipeDownPreview?.invoke("
            item shouldContain "onSwipeDownPreviewEnd?.invoke()"
            // 只有下滑才算预选；上滑/左右滑要能取消，所以 else 分支必须存在
            item shouldContain "behavior == KeyBehavior.SWIPE_DOWN"
            item shouldContain "onCancel = { onSwipeDownPreviewEnd?.invoke() }"
            val adapter = File(ADAPTER).readText()
            // 格是复用的，每次绑定都要重挂
            adapter shouldContain "holder.ui.onSwipeDownPreview = { bounds -> onItemSwipeDownPreview?.invoke(position, bounds) }"
            adapter shouldContain "holder.ui.onSwipeDownPreviewEnd = { onItemSwipeDownPreviewEnd?.invoke() }"
        }

        "预选气泡贴在候选栏下方，不沿用键位那套往上顶" {
            val popup = File(POPUP).readText()
            Regex("""fun showEntryPreview\(viewId: Int, content: String, bounds: Rect, width: Int\)""")
                .containsMatchIn(popup) shouldBe true
            popup shouldContain "topMargin = bounds.bottom - rootBounds.top + context.dp(PREVIEW_GAP_DP)"
            // 候选栏上面就是窗口顶，键位 placePopup 的减法在这里会算出负边距
            Regex("""fun showEntryPreview[\s\S]*?topMargin = bounds\.bottom - popupHeight""")
                .containsMatchIn(popup) shouldBe false
            // 宽度按内容给，并夹进窗口内，靠边的格子不能把气泡顶出屏幕
            popup shouldContain ".coerceIn(0, rootBounds.width() - clampedWidth)"
        }

        "GestureFrame 滑回阈值以内也要回调，否则预选态收不掉" {
            val gesture = File(GESTURE).readText()
            // 旧写法只在非 CLICK 时回调，滑回来那次变化被吞掉
            gesture shouldNotContain "if (behavior != KeyBehavior.CLICK)"
            val between = Regex("lastSwipeBehavior = behavior([\\s\\S]*?)onSwipe\\?\\.invoke\\(behavior\\)")
                .find(gesture)
            between shouldNotBe null
            // 赋值和回调之间不许再夹条件判断，回调必须无条件发出
            between!!.groupValues[1] shouldNotContain "if ("
        }

        "长按给下滑让位：开关默认关，候选格单独开" {
            val gesture = File(GESTURE).readText()
            // opt-in：键盘按键仍要原地按住才连发/弹菜单，不能全局改
            gesture shouldContain "var longPressYieldsToMove = false"
            // 判向可被子类改写，判出方向后 swipeTriggered 必须跟着走（不能还由基类内部的 isSwipe 决定）
            gesture shouldContain "protected open fun detectSwipe(dx: Float, dy: Float): KeyBehavior"
            gesture shouldContain "swipeTriggered = behavior != KeyBehavior.CLICK"
            Regex("""protected open fun detectSwipe[\s\S]*?swipeTriggered = isSwipe""")
                .containsMatchIn(gesture) shouldBe false
            // 让位判定本身也是钩子，候选格要换成「已经在往下拖」
            gesture shouldContain "protected open fun yieldsLongPress(dx: Float, dy: Float): Boolean"
            Regex("""if \(yieldsLongPress\(dx, dy\)\) \{\s*\n\s*//[^\n]*\n\s*longPressJob\?\.cancel\(\)""")
                .containsMatchIn(gesture) shouldBe true
            val item = File(ITEM).readText()
            item shouldContain "longPressYieldsToMove = true"
            item shouldContain "override fun yieldsLongPress(dx: Float, dy: Float): Boolean = dy > touchSlop"
        }

        "下滑一旦判出就钉死，滑多远/横向漂多少都不改判" {
            val item = File(ITEM).readText()
            // 基类按主导轴判向：往下滑时横向一漂就翻成左右滑，气泡当场被收掉
            item shouldContain "override fun detectSwipe(dx: Float, dy: Float): KeyBehavior"
            item shouldContain "if (behavior == KeyBehavior.SWIPE_DOWN) swipeDownLocked = true"
            item shouldContain "return if (swipeDownLocked) KeyBehavior.SWIPE_DOWN else behavior"
            // 只有滑回起点上方才算放弃，回一点点不取消预选
            item shouldContain "if (dy <= 0f) swipeDownLocked = false"
        }

        "往下拖的时候不许父级把这条序列截走" {
            val item = File(ITEM).readText()
            // 被 HorizontalScrollView / 候选栏 RecyclerView 拦截后子视图只收 ACTION_CANCEL：
            // 气泡当场没、松手也不上屏。手势自己的 onTouchEvent 里必须先声明不让拦。
            item shouldContain "parent?.requestDisallowInterceptTouchEvent(true)"
            // DOWN 就声明会把候选栏横向滚动吃掉（2026-10-09 那个坑），只在开始往下拖之后声明：
            // 从 ACTION_DOWN 到下一个 ACTION_ 分支之间不许出现 disallow(true)
            val downBranch =
                Regex("""MotionEvent\.ACTION_DOWN -> \{([\s\S]*?)MotionEvent\.ACTION_MOVE""")
                    .find(item)
            downBranch shouldNotBe null
            downBranch!!.groupValues[1] shouldNotContain "requestDisallowInterceptTouchEvent(true)"
            // 声明的时机必须是「已经在往下拖」，不是「手指按下」或「任意方向移动」
            Regex("""if \(event\.y - touchStartY > touchSlop\) \{\s*\n\s*parent\?\.requestDisallowInterceptTouchEvent\(true\)""")
                .containsMatchIn(item) shouldBe true
            // 抬手要放开，否则这一格之后再也滚不动候选栏
            Regex("""ACTION_UP, MotionEvent.ACTION_CANCEL -> \{\s*\n\s*parent\?\.requestDisallowInterceptTouchEvent\(false\)""")
                .containsMatchIn(item) shouldBe true
        }
    })
