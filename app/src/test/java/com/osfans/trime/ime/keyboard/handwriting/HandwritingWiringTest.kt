/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val THEME_YAML = "src/main/assets/shared/keywords.trime.yaml"

/** 入口接线守卫：工具栏按钮、FUNCTION 命令、窗口缓存与 DI 绑定缺一不可。 */
class HandwritingWiringTest :
    StringSpec({
        "主题 yaml 提供手写入口（工具栏按钮 + FUNCTION 命令）" {
            val yaml = File(THEME_YAML).readText()
            yaml shouldContain "action: KeyWordsHandwriting"
            yaml shouldContain "command: keywords_handwriting"
        }

        "按键管线与窗口缓存接线完整" {
            val listener =
                File("src/main/java/com/osfans/trime/ime/keyboard/CommonKeyboardActionListener.kt").readText()
            listener shouldContain "\"keywords_handwriting\" -> windowManager.attachWindow(HandwritingWindow)"
            val inputView = File("src/main/java/com/osfans/trime/ime/core/InputView.kt").readText()
            inputView shouldContain "cacheResidentWindow(handwritingWindow)"
            val dependency =
                File("src/main/java/com/osfans/trime/ime/dependency/InputDependencyManager.kt").readText()
            dependency shouldContain "bindSingleton { HandwritingWindow() }"
        }

        "手写候选走主候选栏广播，点击路由有 service 手写分支" {
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            // 候选经 InputBroadcaster 广播 Candidates.Bulk 进主候选栏（与拼音同渲染管线，译词白拿）
            window shouldContain "broadcaster.onCandidateListUpdate("
            // 识别前必须包围盒归一化 + 重采样：训练数据里字撑满坐标框，输入形态必须一致，
            // 否则写得偏/写得小/写得窄都识别不准
            window shouldContain "HandwritingStrokes.prepareForRecognition("
            val service = File("src/main/java/com/osfans/trime/ime/core/TrimeInputMethodService.kt").readText()
            // 手写候选不在 rime 组字里：点选直接上屏，rime 的 selectCandidate/删除对不上号
            service shouldContain "if (handwritingWindow.hasActiveCandidates)"
            service shouldContain "handwritingWindow.commitCandidateAt(index)"
        }

        "ML Kit 主引擎接线与两阶段提交流程（2026-10-27 改为预识别 + 提交）" {
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            // 主引擎优先、离线兜底的合并链
            window shouldContain "MlKitRecognizer.classify("
            window shouldContain "mergeWithMlKit(mlKit, mergeEngineCandidates(hanzi, zinnia, MAX_CANDIDATES), MAX_CANDIDATES)"
            // 抬笔同时排两级计时：先预识别出候选，再按静默窗提交上屏。
            // 静默窗按档位取（commitSettleMs），所以第二句不再直接引用常量。
            window shouldContain "mainHandler.postDelayed(previewRunnable, HANDWRITING_PREVIEW_DELAY_MS)"
            window shouldContain "mainHandler.postDelayed(commitRunnable, commitSettleMs())"
            // 落笔回调现在是个多行块（首行撤两级计时、随后尝试「落笔即上屏」），
            // 断言撤计时这一句本身仍然在，且仍在 onStrokeStarted 里。
            val startedBlock = window.substringAfter("onStrokeStarted = {").substringBefore("onStrokeFinished")
            startedBlock shouldContain "mainHandler.removeCallbacks(commitRunnable)"
            startedBlock shouldContain "mainHandler.removeCallbacks(previewRunnable)"
            // 提交即换新缓冲：下一个字绝不叠进上一次识别。
            // 2026-10-27 起这一步移到了上屏时刻（见 HandwritingPreferencesTest 的时序守卫），
            // 识别阶段不能再清缓冲，否则预识别与提交会读到不同的笔画。
            window shouldContain "cached.revision == revision"
            val canvas = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingCanvasView.kt").readText()
            canvas shouldContain "var onStrokeStarted"
            canvas shouldContain "fun resetStrokeBuffer()"
            // 模型下载已搬去设置页（2026-10-26 用户要求），窗口里不再有它
            window shouldNotContain "MlKitRecognizer.downloadModel"
        }

        "下载模型后窗口必须能感知（2026-10-26 用户报「下载了没用、不如上一版准」）" {
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            val recognizer = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/MlKitRecognizer.kt").readText()

            // 单一事实源：MlKitRecognizer 暴露可订阅的 modelState
            recognizer shouldContain "private val _modelState = MutableStateFlow<Boolean?>(null)"
            recognizer shouldContain "val modelState: StateFlow<Boolean?>"
            // 唯一写入口，refresh 与 download 都走它（两处各写一份正是本轮 bug 的形态）
            recognizer shouldContain "private fun publishModelState(downloaded: Boolean)"
            recognizer shouldContain "publishModelState(downloaded)"
            recognizer shouldContain "publishModelState(true)"
            // downloadModel 不得再直接写字段（绕过流就又会「下载了窗口不知道」）
            recognizer shouldNotContain "modelDownloaded = true"

            // 窗口必须订阅，而不是只在 onAttached 里刷一次
            window shouldContain "MlKitRecognizer.modelState.collect"
            window shouldContain "mlKitModelReady = ready == true"
            // 三个引擎都已就绪时那段会被跳过，所以要有独立的兜底刷新
            window shouldContain "MlKitRecognizer.refreshDownloadedState { }"
            // 诊断：能看出「这次到底走了哪个引擎」，否则这类反馈只能靠猜
            window shouldContain "hw engine: mlkitReady="
        }

        "第一候选拼音注释与主题图标控制条（2026-10-26 用户追加）" {
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            // 拼音注在第一候选的 comment 位（与 rime 候选同一渲染通道）
            window shouldContain "HanziPinyin.of(text).orEmpty()"
            window shouldContain "showCandidateProtos(annotated)"
            val pinyin = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HanziPinyin.kt").readText()
            pinyin shouldContain "keywords/hanzi_pinyin.txt"
            pinyin shouldContain "fun of(text: String): String?"
            // 按键图标与主键盘同源（ic@… → cmd_…），回车=箭头、退格=叉号
            window shouldContain "iconKey(\"ic@backspace_outline\""
            window shouldContain "iconKey(\"ic@keyboard_return\""
            window shouldContain "icon.toIconName()"
        }

        "手写按键区对齐正常键盘（2026-10-27 用户对照搜狗手写键盘）" {
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            // 键帽：与主键盘同色 + 圆角，不再是六个等宽文字按钮
            window shouldContain "GradientDrawable()"
            window shouldContain "ColorManager.getColor(\"key_back_color\")"
            window shouldContain "KEY_CORNER_DP"
            // 空格最宽、功能键等宽：真实键盘的比例关系
            window shouldContain "CONTROL_WEIGHT_SPACE"
            window shouldContain "CONTROL_WEIGHT_SIDE"
            window shouldContain "setMargins(gap / 2, 0, gap / 2, 0)"
            // 全屏键只在非全屏时存在（已经全屏还挂着它，按下去没有反馈）
            window shouldContain "if (!prefs.fullscreen.getValue()) {"
            window shouldContain "rebuildControlRow()"
        }

        "手写画板带参考格，全屏时让位给透明（对照搜狗画板）" {
            val canvas = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingCanvasView.kt").readText()
            canvas shouldContain "var showGuideGrid"
            canvas shouldContain "private fun drawGuideGrid("
            canvas shouldContain "GRID_SIDE_RATIO"
            canvas shouldContain "GRID_ALPHA"
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            // 全屏必须关掉参考格：画板要完全透明露出应用界面
            window shouldContain "canvasView.showGuideGrid = !active"
            window shouldContain "canvasView.guideColor = ColorManager.getColor(\"comment_text_color\")"
        }

        "候选栏根视图必须有 id（全屏书写拿它当约束锚点）" {
            // 2026-11-01 用户报「一点手写使用全屏之后就卡死了，什么都点不了，导致退出不了」。
            //
            // 真因：`InputView.applyFullscreenWritingLayout` 的全屏分支用
            // `bottomToTop = inputBar.view.id` 把画布底边钉在候选栏顶部，而
            // `InputBarDelegate.view` 是个裸 `LinearLayout(context)`，从来没设过 id。
            // `View.NO_ID` 是 -1，ConstraintLayout 把它当作「没写这条约束」，
            // 于是面板只剩「顶部约束 + MATCH_CONSTRAINT」，高度算成 0——画布和控制条
            // 一起消失。更糟的是 `onComputeInsets` 此时仍按全屏注册整屏 touchableRegion，
            // 整块屏幕吞掉所有触摸，用户连「切回键盘」都点不到。
            //
            // 两道防线都要在：① 候选栏真的设了 id；② 施加全屏前校验锚点。
            val bar = File("src/main/java/com/osfans/trime/ime/bar/InputBarDelegate.kt").readText()
            bar shouldContain "id = R.id.input_bar_root"

            val ids = File("src/main/res/values/input_view_ids.xml").readText()
            ids shouldContain "<item name=\"input_bar_root\" type=\"id\" />"

            val inputView = File("src/main/java/com/osfans/trime/ime/core/InputView.kt").readText()
            // 施加前必须过 canApplyFullscreenWriting：锚点无效时宁可不进全屏，
            // 也不能给用户一块吞触摸的黑屏。
            inputView shouldContain "fullscreen && canApplyFullscreenWriting(inputBar.view.id)"
            inputView shouldContain "internal fun canApplyFullscreenWriting(anchorId: Int): Boolean = anchorId > 0"
            // 跳过全屏必须有日志：这类「静默降级」不写日志就只能靠猜
            inputView shouldContain "handwriting fullscreen skipped: input bar has no id"
        }

        "全屏书写必须断开 keyboardView 的父子高度环（否则面板算成 0 高）" {
            // 2026-11-01 同一个 bug 的第二层。第一层（锚点 NO_ID）修好后仍然全屏全黑，
            // 因为 `keyboardView` 平时是 wrapContent（键盘多高它就多高），而全屏分支把
            // 它的子元素 `windowManager.view` 改成「顶边贴父 + 底边贴候选栏 +
            // MATCH_CONSTRAINT」——这道约束要读父高度，父高度又是 wrapContent（要读子高度），
            // 父子成环，ConstraintLayout 解不开就让里面全部塌成 0。
            //
            // 修法：进全屏时先把 keyboardView 撑成 MATCH_PARENT，让高度自上而下传递：
            // 窗口满屏 → keyboardView 满屏 → 面板 = 屏高 − 候选栏高。
            val inputView = File("src/main/java/com/osfans/trime/ime/core/InputView.kt").readText()
            val fullscreenBlock =
                inputView.substringAfter("private fun applyFullscreenWritingLayout(fullscreen: Boolean)")
                    .substringBefore("private var fullscreenWritingApplied")
            // 撑满：height = MATCH_PARENT 出现在 keyboardView 这一段里
            val expandBlock = fullscreenBlock.substringAfter("keyboardView.updateLayoutParams<LayoutParams>")
                .substringBefore("}")
            expandBlock shouldContain "height = LayoutParams.MATCH_PARENT"
            // 还原：同一个函数里必须有 WRAP_CONTENT（在退出分支）
            fullscreenBlock shouldContain "height = LayoutParams.WRAP_CONTENT"
        }

        "退出全屏必须把面板约束还原成「栏下、工具行上」（否则两者重叠）" {
            // 2026-11-06 实测：退出分支原先把 windowManager.view 写成
            // bottomToBottom=PARENT 且清掉 bottomToTop，而 init 的初始约束是
            // `below(inputBar)` + `above(bottomPaddingSpace)`。两者都钉在父容器底后，
            // keyboardView 的 wrap_content 收缩、面板与底部工具行重叠——
            // 拼音键帽叠在工具行上（探针：错乱态 keyboardView=742 vs 正常态 973），
            // 且进程内不会自愈。守卫：退出分支必须还原 bottomToTop 并清掉 bottomToBottom。
            val inputView = File("src/main/java/com/osfans/trime/ime/core/InputView.kt").readText()
            val exitBlock =
                inputView.substringAfter("keyboardBackground.visibility = View.VISIBLE")
                    .substringBefore("全屏 → 普通（或反过来）")
            exitBlock shouldContain "topToBottom = inputBar.view.id"
            exitBlock shouldContain "bottomToTop = bottomPaddingSpace.id"
            exitBlock shouldContain "bottomToBottom = unset"
            // 初始布局必须是「above(bottomPaddingSpace)」，还原才有正确的锚可对齐
            inputView shouldContain "above(bottomPaddingSpace)"
        }

        "全屏书写时候选栏必须让开导航栏（否则译文行被手势条压掉半截）" {
            // 2026-11-01 实测「候选显示不全」的一种：全屏书写时输入法窗口铺到屏幕最底
            // （画布要能写到最下面），而平时用来避让导航栏的 bottomPaddingSpace 被
            // GONE 掉了，候选栏于是沉到手势条底下，译文行只露出半截。
            //
            // 修法：把同一份 navBarBottomInset 补给候选栏的 paddingBottom；
            // 且切换全屏时必须主动重算一次——insets 不保证在切换那一刻重发。
            val inputView = File("src/main/java/com/osfans/trime/ime/core/InputView.kt").readText()
            inputView shouldContain "private fun applySegmentBottomInset()"
            inputView shouldContain "val target = if (fullscreenWritingApplied) navBarBottomInset else 0"
            // 两个触发点都得在：insets 回调 + 全屏切换结束后
            val fullscreenBlock =
                inputView.substringAfter("private fun applyFullscreenWritingLayout(fullscreen: Boolean)")
                    .substringBefore("private var fullscreenWritingApplied")
            fullscreenBlock shouldContain "applySegmentBottomInset()"
            inputView.substringAfter("override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets")
                .substringBefore("fun startInput(") shouldContain "applySegmentBottomInset()"
        }

        "离开手写窗口必须重算全屏状态（否则拼音键盘被装进全屏约束里）" {
            // 2026-11-06 实测：`fullscreenWriting` = 全屏偏好 && attached。onDetached 只把
            // attached 置 false 而不重算的话，这个 StateFlow 会一直停在 true——InputView 的
            // combine 虽然会因 attached 变化重新 emit，但 collect 里走的是全屏分支
            // （early return），退出还原永远不执行。此后切回拼音键盘，键盘被留在
            // 全屏布局里渲染：键帽叠上候选栏与底部工具行，本进程内不会自愈。
            // 修法：onDetached 里补 notifyFullscreenState()，与 onAttached 对称。
            val window = File("src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt").readText()
            val detachedBlock = window.substringAfter("override fun onDetached()").substringBefore("}")
            detachedBlock shouldContain "notifyFullscreenState()"
            // 顺序必须是先置 false 再重算，否则 active 仍按「attached=true」算出来
            val attachIndex = detachedBlock.indexOf("_attached.value = false")
            val notifyIndex = detachedBlock.indexOf("notifyFullscreenState()")
            (notifyIndex > attachIndex) shouldBe true
        }
    })
