/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val CANDIDATE_UI = "src/main/java/com/osfans/trime/ime/bar/ui/CandidateUi.kt"
private const val INPUT_BAR = "src/main/java/com/osfans/trime/ime/bar/InputBarDelegate.kt"
private const val INPUT_VIEW = "src/main/java/com/osfans/trime/ime/core/InputView.kt"
private const val APPEARANCE = "src/main/java/com/osfans/trime/data/theme/CustomAppearance.kt"
private const val AUTO_SCALE = "src/main/java/com/osfans/trime/ime/core/AutoScaleTextView.kt"
private const val COMPACT_DELEGATE = "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateDelegate.kt"
private const val COMPACT_ADAPTER = "src/main/java/com/osfans/trime/ime/candidates/compact/CompactCandidateViewAdapter.kt"

/**
 * 视图层在 JVM 单测里跑不起来（android.graphics 一律 Stub!），
 * 这里的守护只能是源码不变量；真正的观感靠真机走查（HANDOFF 有截图记录）。
 */
class InputBarComposingPolicyTest :
    StringSpec({
        "打字视图不摆工具，只留候选正文、展开箭头和手动「译」键" {
            val source = File(CANDIDATE_UI).readText()
            source shouldNotContain "KEYWORDS_TOOLBOX_KEY"
            source shouldNotContain "primaryButton"
            // 展开全部候选的唯一入口必须保留
            source shouldContain "unrollButton"
            // 手动整句翻译的入口，和箭头并排放在右上角
            source shouldContain "translateButton"
        }

        "栏高由偏好常驻决定，打字前后不跳" {
            val source = File(INPUT_BAR).readText()
            // 高度不能再看「当前有没有候选」，否则组句一开始栏就增高
            source shouldNotContain "hasCandidates"
            // 算式只有 BarHeightPolicy 一份，视图层负责调用；具体数值由 BarHeightPolicyTest 断言
            source shouldContain "candidateBarContentHeight("
            source shouldContain "candidateBarTargetHeight("
            source shouldNotContain "requestedBarState == QuickBarStateMachine.State.Candidate -> candidateContentHeight"
            // 挂屏时就算一次高度，首帧起就与组句后一致
            source shouldContain "refreshCandidateHeight()"
        }

        "栏高只有一个写入者：委托只写正文区，外层整栏由 LinearLayout 求和" {
            val bar = File(INPUT_BAR).readText()
            // 此前 InputView 与委托各按不同算式给同一条栏设高，谁后跑谁赢
            bar shouldNotContain "view.layoutParams"
            val inputView = File(INPUT_VIEW).readText()
            Regex("""inputBar\.view,\s*lParams\(matchParent, wrapContent\)""").containsMatchIn(inputView) shouldBe true
            // 展开候选面板时栏转 GONE，让出的高度必须补给窗口，否则窗口变矮、背景图重缩放
            inputView shouldContain "inputBar.reclaimableBarHeightPx"
        }

        "栏高是一个常量：只由偏好决定，不看当前候选排了几行" {
            val bar = File(INPUT_BAR).readText()
            // 2026-10-08：排版端回填译文行数（setTranslationLines）已经删掉。任何一行长到换第二行
            // 都会让整栏变高 → 输入法窗口跟着变高 → 毛玻璃背景图按新高度重缩放一次，
            // 那就是用户报的「候选词换行之后壁纸跳了一下」。
            bar shouldNotContain "setTranslationLines"
            bar shouldNotContain "translationLines"
            bar shouldNotContain "translationExtraLineHeight"
            bar shouldNotContain "bilingualSentenceThemedHeight"
            bar shouldContain "candidateBarContentHeight("
            // 栏高仍然只由偏好决定，不许回头看"当前有没有候选"
            bar shouldNotContain "hasCandidates"
            val ui = File(CANDIDATE_UI).readText()
            ui shouldContain "setTranslationReserve"
            // 候选正文要跟着贴顶，否则垂直居中把它推到译文区
            ui shouldContain "compatView.updateLayoutParams<ConstraintLayout.LayoutParams>"
        }

        "剪贴板监听器随视图 attach/detach 成对注销" {
            // ClipboardHelper 是进程级 object，原来在 contentView 的 by lazy 里只 add 不 remove；
            // 视图重建后回调会打到已 detach 的旧委托上，往旧 alwaysUi 写文本、isClipboardFresh
            // 永不回正（2026-10-13 审查报告 C 分片 H4）。
            val bar = File(INPUT_BAR).readText()
            val attach = Regex("""onViewAttachedToWindow\(view: View\) \{([\s\S]*?)\n                    \}""").find(bar)
            val detach = Regex("""onViewDetachedFromWindow\(view: View\) \{([\s\S]*?)\n                    \}""").find(bar)
            (attach != null && detach != null) shouldBe true
            attach!!.value shouldContain "ClipboardHelper.addOnUpdateListener(onClipboardUpdateListener)"
            detach!!.value shouldContain "ClipboardHelper.removeOnUpdateListener(onClipboardUpdateListener)"
            // 全文件只许各出现一次：多出来的就是 lazy 体里那个裸 add（泄漏源）。
            bar.split("ClipboardHelper.addOnUpdateListener").size - 1 shouldBe 1
            bar.split("ClipboardHelper.removeOnUpdateListener").size - 1 shouldBe 1
        }

        "拼音气泡底色与墨色取反，深浅色调下都读得清" {
            File(APPEARANCE).readText() shouldContain
                "key == \"text_back_color\" -> if (darkTint) INK_LIGHT else INK_DARK"
        }

        "候选字要换行时 AutoScaleTextView 必须整体交回 TextView" {
            // 这个类默认按"一整行"量宽、再用 canvas.drawText 手绘，多行既量不出高度也画不出来。
            // 三处少任何一处都会退化成：格子空着（measure 交回 super 但父类没文本）
            // 或者只画一行被裁掉（draw 还在手绘）。setText 里同步给父类是关键的那一步。
            val view = File(AUTO_SCALE).readText()
            view shouldContain "private val wrapsText: Boolean"
            // 换行（wrapsText）与紧凑候选字原生模式（useNativeLayout）共用同一组 measure/draw 交回分支
            view.split("if (wrapsText || useNativeLayout) {").size - 1 shouldBe 2
            view shouldContain "super.setText(charSequence, bufferType)"
        }

        "候选格高度跟整栏，不能按内容收" {
            // 用户报的白边是「候选框下面」，不是「框里空一档」。
            // item 收成 wrapContent 会让框比栏矮，框与栏之间正好露出一条白边。
            val adapter = File(COMPACT_ADAPTER).readText()
            adapter shouldContain "RecyclerView.LayoutParams(wrapContent, matchParent)"
            adapter shouldNotContain "LayoutParams(wrapContent, wrapContent)"
        }

        "「译」键缩到 24dp，挂在展开箭头左边，三个控件串成一条链" {
            // 用户先要「更小更靠右」，试过贴最右之后判定不好看，改回箭头左边、只保留缩小。
            val ui = File(CANDIDATE_UI).readText()
            // 两个键的尺寸只在 CandidateUi 声明一次，排版端的行尾预留由它相加
            ui shouldContain "const val UNROLL_BUTTON_SIZE_DP = 48"
            ui shouldContain "const val TRANSLATE_BUTTON_SIZE_DP = 24"
            ui shouldContain "lParams(dp(TRANSLATE_BUTTON_SIZE_DP), dp(TRANSLATE_BUTTON_SIZE_DP))"
            Regex("""translateButton,\s*lParams\(dp\(TRANSLATE_BUTTON_SIZE_DP\), dp\(TRANSLATE_BUTTON_SIZE_DP\)\)\s*\{[^}]*before\(unrollButton\)""")
                .containsMatchIn(ui) shouldBe true
            // 正文必须挂到「译」上。装机实测：把它改挂到箭头上（与箭头共用同一锚点）之后，
            // 正文的视图边界盖住右侧两个键，点「译」完全没反应。
            Regex("""compatView,\s*lParams\s*\{[\s\S]*?before\(translateButton\)""").containsMatchIn(ui) shouldBe true
            // 右侧预留由两个键的尺寸相加，不许再手抄一份 72
            File(COMPACT_DELEGATE).readText() shouldContain
                "CandidateUi.UNROLL_BUTTON_SIZE_DP + CandidateUi.TRANSLATE_BUTTON_SIZE_DP"
        }
    })
