/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.DEFAULT_AUTO_COMMIT_DELAY_MS
import com.osfans.trime.data.prefs.HANDWRITING_COMMIT_SETTLE_MS
import com.osfans.trime.data.prefs.HANDWRITING_FAST_COMMIT_SETTLE_MS
import com.osfans.trime.data.prefs.HANDWRITING_PREVIEW_DELAY_MS
import com.osfans.trime.data.prefs.MAX_AUTO_COMMIT_DELAY_MS
import com.osfans.trime.data.prefs.MIN_AUTO_COMMIT_DELAY_MS
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val WINDOW = "src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingWindow.kt"
private const val CANVAS = "src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingCanvasView.kt"
private const val STROKES = "src/main/java/com/osfans/trime/ime/keyboard/handwriting/HandwritingStrokes.kt"
private const val INPUT_VIEW = "src/main/java/com/osfans/trime/ime/core/InputView.kt"
private const val APP_PREFS = "src/main/java/com/osfans/trime/data/prefs/AppPrefs.kt"

/**
 * 2026-10-26 用户四项手写需求的守门测试：
 * ②模型下载进设置页、③画板高度与全屏书写、④第一候选自动上屏。
 */
class HandwritingPreferencesTest :
    StringSpec({
        "画板高度档位是递增的，且最低档等于「跟随键盘」" {
            val heights = AppPrefs.Handwriting.BoardHeight.entries
            heights.first() shouldBe AppPrefs.Handwriting.BoardHeight.COMPACT
            // 最低档必须 100%：不选设置的老用户行为不能变
            heights.first().percent shouldBe 100
            heights.zipWithNext { a, b -> b.percent shouldBeGreaterThan a.percent }
        }

        "自动上屏默认开启且为「写完就上屏」（2026-10-27 用户第三次反馈后改正）" {
            // 需求原话是「手写字要**保证**的一个候选词自动上屏」——「保证」= 默认就成立，
            // 不是让用户自己去设置页打开。默认落 OFF 等于没做到。
            //
            // 2026-10-27 用户第三次反馈同一件事：「现在是写下个字的时候才会上屏，
            // 我希望写完就上屏」。前两轮改的都是「等待时长」，这次补上真正要的档位。
            // 这条断言防止回退到「必须写下一笔（ON_STROKE）才上屏」。
            AppPrefs.Handwriting.DEFAULT_AUTO_COMMIT_NAME shouldBe "ON_RECOGNITION"
            AppPrefs.Handwriting.AutoCommit.valueOf(AppPrefs.Handwriting.DEFAULT_AUTO_COMMIT_NAME) shouldBe
                AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION
            // 四个档位都要能在设置页选到（含给「候选常错、必须人工挑」用户的关闭档）
            AppPrefs.Handwriting.AutoCommit.entries.toSet() shouldBe
                setOf(
                    AppPrefs.Handwriting.AutoCommit.OFF,
                    AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION,
                    AppPrefs.Handwriting.AutoCommit.ON_STROKE,
                    AppPrefs.Handwriting.AutoCommit.ON_TIMEOUT,
                )
        }

        "存量旧偏好会被一次性迁到新档，否则旧值盖住新默认" {
            // 用户手机上前两版存过 ON_STROKE / ON_TIMEOUT：只改默认值对他无效，
            // 这正是「我改了默认，用户却仍说没变」的成因。
            val prefs = File(APP_PREFS).readText()
            prefs shouldContain "migrateAutoCommitToRecognition()"
            prefs shouldContain "AUTO_COMMIT_MIGRATED_TO_RECOGNITION"
            // 迁移只碰「旧默认值」，不能替用户改显式关闭
            val block =
                prefs.substringAfter("private fun migrateAutoCommitToRecognition()")
                    .substringBefore("    }\n}")
            block shouldContain "AutoCommit.ON_STROKE.name"
            block shouldContain "AutoCommit.ON_TIMEOUT.name"
            block shouldContain "autoCommit.setValue(AutoCommit.ON_RECOGNITION)"
            block shouldNotContain "AutoCommit.OFF"
            // 标记位：只迁一次，用户之后选回的档位不再被覆盖
            block shouldContain "migrated.setValue(true)"
        }

        "自动上屏延时范围夹得住坏偏好文件，默认值不至于让人觉得「没反应」" {
            MIN_AUTO_COMMIT_DELAY_MS shouldBe 300
            MAX_AUTO_COMMIT_DELAY_MS shouldBe 3000
            MIN_AUTO_COMMIT_DELAY_MS shouldBeGreaterThan 0
            // 1200ms 在真机上会被读成「没反应」（用户复测原话），默认压到 700
            DEFAULT_AUTO_COMMIT_DELAY_MS shouldBe 700
            (DEFAULT_AUTO_COMMIT_DELAY_MS in MIN_AUTO_COMMIT_DELAY_MS..MAX_AUTO_COMMIT_DELAY_MS) shouldBe true
        }

        "模型下载入口只在设置页，键盘按键区不再有「下模型」" {
            val window = File(WINDOW).readText()
            // 按键区只留书写时会按的键：清屏/空格/退格/回车/全屏/键盘
            window shouldContain "iconKey(\"ic@eraser\""
            window shouldContain "iconKey(\"ic@backspace_outline\""
            window shouldContain "iconKey(\"ic@keyboard_return\""
            window shouldContain "iconKey(\"ic@fullscreen\""
            window shouldContain "iconKey(\"ic@keyboard\""
            // 下载动作与它的文案都必须搬走
            window shouldNotContain "downloadMlKitModel"
            window shouldNotContain "MlKitRecognizer.downloadModel"
            window shouldNotContain "R.string.handwriting_download_model"

            // 设置页接手下载：动作 + Toast 反馈都在那里
            val settings =
                File("src/main/java/com/osfans/trime/ui/main/settings/HandwritingSettingsFragment.kt").readText()
            settings shouldContain "MlKitRecognizer.downloadModel"
            settings shouldContain "R.string.handwriting_model_downloaded_toast"
            // 状态行按真实下载状态刷新，不能只显示一句固定文案
            settings shouldContain "MlKitRecognizer.refreshDownloadedState"
            settings shouldContain "R.string.handwriting_model_summary_ready"
            settings shouldContain "R.string.handwriting_model_summary_missing"
        }

        "设置页路由与输入设置页入口接线完整" {
            val route = File("src/main/java/com/osfans/trime/ui/main/NavigationRoute.kt").readText()
            route shouldContain "data object Handwriting : NavigationRoute()"
            route shouldContain "fragment<HandwritingSettingsFragment, Handwriting>"
            // 2026-11-16：手写入口从软件首页挪进「输入设置」页，单独占一组。
            val main = File("src/main/java/com/osfans/trime/ui/main/MainFragment.kt").readText()
            main shouldContain "binding.handwritingSettingsAction.setOnClickListener"
            main shouldContain "NavigationRoute.Handwriting"
            val home = File("src/main/java/com/osfans/trime/ui/main/KeyWordsHomeFragment.kt").readText()
            home shouldNotContain "NavigationRoute.Handwriting"
        }

        "画板高度走「请求高度」而不是改主键盘高度" {
            val window = File(WINDOW).readText()
            // 窗口暴露请求高度与贴附状态两个流
            window shouldContain "val requestedBoardHeight: StateFlow<Int>"
            window shouldContain "val attached: StateFlow<Boolean>"
            // 档位百分比参与换算
            window shouldContain "boardHeight.getValue().percent"
            // 全屏书写不再挤压输入区域：请求高度返回 0，由 InputView 按整屏接管
            val fullscreenBlock =
                window.substringAfter("private fun resolveRequestedBoardHeight()")
                    .substringBefore("/**\n     * 主键盘当前高度")
            fullscreenBlock shouldContain "if (prefs.fullscreen.getValue()) return 0"
            // 贴附/离开必须置位，否则切回拼音键盘高度不会还原
            window shouldContain "_attached.value = true"
            window shouldContain "_attached.value = false"

            val inputView = File(INPUT_VIEW).readText()
            // InputView 订阅手写窗口的请求高度，并在手写窗口贴顶时用它
            inputView shouldContain "handwritingWindow.requestedBoardHeight"
            inputView shouldContain "handwritingWindow.attached"
            inputView shouldContain "resolveBoardWindowHeight("
            inputView shouldContain "handwritingWindow.updateKeyboardHeight("
            // 全屏书写走独立分支：整屏高度 + 透明画布 + 候选栏移到底部
            inputView shouldContain "handwritingWindow.fullscreenWriting"
            inputView shouldContain "displayHeightPx = resources.displayMetrics.heightPixels"
        }

        "全屏书写：画板透明铺满整屏，候选栏与控制条收缩到底部，双击退出" {
            val window = File(WINDOW).readText()
            // 2026-10-27 用户：「全屏书写……键盘会向下收缩，然后整个屏幕都能书写，
            // 没有画板，或者画板是透明的」。所以：
            // ① 画布透明（只画墨迹），不再画一块不透明的画板
            window shouldContain "private val _fullscreenWriting = MutableStateFlow(false)"
            window shouldContain "val fullscreenWriting: StateFlow<Boolean>"
            window shouldContain "if (active) Color.TRANSPARENT else ColorManager.getColor(\"keyboard_back_color\")"
            // ② 控制条仍然保留（上一版整条隐藏，全屏里既删不了字也退不出去）
            window shouldContain "controlRow?.visibility = View.VISIBLE"
            window shouldNotContain "controlRow?.visibility = if (fullscreen) View.GONE"
            window shouldContain "fullscreenBottomBarHeight("
            // ③ 双击退出仍保留
            window shouldContain "onDoubleTap = { exitFullscreen() }"
            window shouldContain "prefs.fullscreen.setValue(false)"

            val inputView = File(INPUT_VIEW).readText()
            // 输入法窗口透明：背景图在全屏书写时隐藏，否则会挡住应用界面
            inputView shouldContain "applyFullscreenWritingLayout("
            inputView shouldContain "keyboardBackground.visibility = View.GONE"
            // 候选栏从顶部移到底部（「键盘向下收缩」的那一条）
            inputView shouldContain "bottomToBottom = LayoutParams.PARENT_ID"

            // 2026-10-27 实测 bug：候选栏与底部两个键（切换键盘/剪贴板）重叠。
            // 根因是面板**同时**有「固定像素高度」和「底边贴在候选栏顶」两条，
            // 两者叠加使面板比可用空间高出一个底栏，把候选栏顶到屏幕外。
            // 全屏分支必须把高度交给约束（MATCH_CONSTRAINT），且协程那条路径
            // 不能再给全屏写死像素高。
            val fullscreenBlock =
                inputView.substringAfter("private fun applyFullscreenWritingLayout(fullscreen: Boolean)")
                    .substringBefore("private var fullscreenWritingApplied")
            fullscreenBlock shouldContain "height = LayoutParams.MATCH_CONSTRAINT"
            // 协程里只在非全屏时写高度
            inputView shouldContain "if (!fullscreen) {"
            inputView shouldContain "windowManager.view.updateLayoutParams { height = target }"

            val canvas = File(CANVAS).readText()
            // 双击只在「点一下」这一下成立，画笔画不会误触发
            canvas shouldContain "private fun isTapGesture("
            canvas shouldContain "private fun consumeDoubleTap("
            canvas shouldContain "var onDoubleTap"
            // 双击那一下要撤销刚采进去的笔画与墨迹，否则退出全屏后画布留孤点
            canvas shouldContain "undoLastStroke()"
            val strokes = File(STROKES).readText()
            strokes shouldContain "fun clearLastStroke(): Boolean"
        }

        "写完即上屏：识别回来立刻上屏，不再等下一笔或下一个计时器" {
            val window = File(WINDOW).readText()
            // 默认档 ON_RECOGNITION 的落地点
            window shouldContain "AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION"
            window shouldContain "private fun applyCommitAfterRecognition()"
            window shouldContain "commitFirstCandidate()"
            // 落笔即上屏：必须在笔画进缓冲之前
            window shouldContain "commitOnStrokeIfNeeded()"
            // 点选/自动上屏都要撤销待执行的计时，否则会多上屏一次
            window shouldContain "mainHandler.removeCallbacks(autoCommitRunnable)"
            // 只有第一候选存在时才排（清屏广播的空候选不能触发上屏）
            window shouldContain "scheduleAutoCommitIfNeeded()"
            window shouldContain "if (activeCandidates.isEmpty()) return"
            // 延时读偏好并夹在合法区间
            window shouldContain "coerceIn(MIN_AUTO_COMMIT_DELAY_MS, MAX_AUTO_COMMIT_DELAY_MS)"

            val canvas = File(CANVAS).readText()
            // 落笔回调必须早于采集，否则两个字并进同一次识别
            val downBlock = canvas.substringAfter("MotionEvent.ACTION_DOWN -> {").substringBefore("MotionEvent.ACTION_MOVE")
            downBlock.indexOf("onStrokeStarted?.invoke()").let { it shouldBeGreaterThan -1 }
            downBlock.indexOf("strokes.startStroke(").let { start ->
                (downBlock.indexOf("onStrokeStarted?.invoke()") < start) shouldBe true
            }
        }

        "候选延迟：抬笔先预识别、提交复用结果，不再干等 800ms 才开算" {
            val window = File(WINDOW).readText()
            // 两级计时器：先出候选、再决定上屏
            window shouldContain "private val previewRunnable = Runnable { recognizeCurrentStrokes(commitAfter = false) }"
            window shouldContain "private val commitRunnable = Runnable { recognizeCurrentStrokes(commitAfter = true) }"
            window shouldContain "HANDWRITING_PREVIEW_DELAY_MS"
            window shouldContain "HANDWRITING_COMMIT_SETTLE_MS"
            // 旧实现的「抬笔后 800ms 才开始识别」必须消失。
            // 注意不能直接查 "COMMIT_DELAY_MS"：MIN_AUTO_COMMIT_DELAY_MS /
            // MAX_AUTO_COMMIT_DELAY_MS / HANDWRITING_COMMIT_SETTLE_MS 都含这个子串。
            window shouldNotContain "const val COMMIT_DELAY_MS = 800L"
            window shouldNotContain "postDelayed(commitRunnable, COMMIT_DELAY_MS)"
            // 提交阶段复用同一代识别结果，不重复跑引擎
            window shouldContain "val cached = lastRecognition"
            window shouldContain "cached.revision == revision"
            // ML Kit 已够用时跳过离线双引擎（旧实现每次全跑，是「卡卡的」的直接来源）
            window shouldContain "val needOffline = mlKit.size < OFFLINE_FALLBACK_BELOW"
            window shouldContain "if (engineReady && needOffline)"
            window shouldContain "if (hanziReady && needOffline)"
        }

        "预识别与提交的时序：先出候选再上屏" {
            // 顺序错了会变成「先上屏后出候选」，用户看不到自己选了什么。
            HANDWRITING_PREVIEW_DELAY_MS shouldBeLessThan HANDWRITING_COMMIT_SETTLE_MS
            HANDWRITING_PREVIEW_DELAY_MS shouldBeLessThan HANDWRITING_FAST_COMMIT_SETTLE_MS
        }

        "停顿阈值必须跨过「一个字内部两笔之间」的停顿（2026-10-27 实测教训）" {
            // 用户原话：「没写完，就停顿一点就上屏了」。上一版定 350ms，
            // 比写一个多笔字时笔与笔之间的自然停顿（约 400~600ms）还短，
            // 于是第一笔刚停就被当成整字写完、识别成「一」送进编辑器。
            (HANDWRITING_COMMIT_SETTLE_MS >= 800L) shouldBe true
            // 最快档也不能是 0：0 会在第一笔就上屏，比 350 更糟。500 是它的下限。
            (HANDWRITING_FAST_COMMIT_SETTLE_MS >= 500L) shouldBe true
            HANDWRITING_FAST_COMMIT_SETTLE_MS shouldBeLessThan HANDWRITING_COMMIT_SETTLE_MS
            // 两档都要明显大于旧版那个被否掉的 350
            (HANDWRITING_FAST_COMMIT_SETTLE_MS > 350L) shouldBe true
        }

        "静默窗口按档位取：最快档 500ms，其余 800ms" {
            val window = File(WINDOW).readText()
            window shouldContain "private fun commitSettleMs(): Long"
            window shouldContain "HANDWRITING_FAST_COMMIT_SETTLE_MS"
            window shouldContain "HANDWRITING_COMMIT_SETTLE_MS"
            // 抬笔后必须同时排两级：预识别出候选 + 提交上屏
            window shouldContain "private fun scheduleStrokeTimers()"
            window shouldContain "mainHandler.postDelayed(previewRunnable, HANDWRITING_PREVIEW_DELAY_MS)"
            window shouldContain "mainHandler.postDelayed(commitRunnable, commitSettleMs())"
        }

        "落笔必须撤销确认计时，否则多笔字被中途上屏（2026-10-27 实测「一丨一一」）" {
            val window = File(WINDOW).readText()
            // 真因：抬笔 300ms 后候选已出、确认计时正在走，用户落笔写第二笔；
            // 若不撤计时，到点就把「只有第一笔」的候选上屏，第二笔又单独成字。
            // 实测写「王」四笔（笔间停 500ms）时输入框得到「一丨一一」。
            val block =
                window
                    .substringAfter("private fun commitOnStrokeIfNeeded()")
                    .substringBefore("private fun commitFirstCandidate()")
            block shouldContain "if (prefs.autoCommit.getValue() == AppPrefs.Handwriting.AutoCommit.OFF) return"
            block shouldContain "mainHandler.removeCallbacks(autoCommitRunnable)"
            // 落笔**不能**自己上屏或清缓冲：那等于强制切字
            block shouldNotContain "commitCandidateAt("
            block shouldNotContain "resetStrokeBuffer()"
        }

        "确认计时每一档都要排，否则写完了永远不进编辑器" {
            val window = File(WINDOW).readText()
            // 2026-10-27 二次修正踩过的坑：上一版只给 ON_TIMEOUT 排计时，
            // 默认档 ON_RECOGNITION 又不再直接上屏，结果「王」写完四笔停在画布上、
            // 输入框一直是空的（实测日志 strokes=4 之后没有任何上屏动作）。
            val block =
                window
                    .substringAfter("private fun scheduleAutoCommitIfNeeded()")
                    .substringBefore("private fun confirmDelayMs()")
            // 只有 OFF 允许提前返回
            block shouldContain "if (mode == AppPrefs.Handwriting.AutoCommit.OFF) return"
            block shouldNotContain "!= AppPrefs.Handwriting.AutoCommit.ON_TIMEOUT"
            block shouldContain "mainHandler.postDelayed(autoCommitRunnable, confirmDelayMs())"
            // 各档的确认窗口在 confirmDelayMs 里穷举（含 ON_STROKE，否则那档写完不动就永远不进）
            window shouldContain "private fun confirmDelayMs(): Long"
            window shouldContain "AppPrefs.Handwriting.AutoCommit.ON_STROKE -> HANDWRITING_COMMIT_SETTLE_MS"
            window shouldContain "AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION -> HANDWRITING_FAST_COMMIT_SETTLE_MS"
            // 上屏时必须清画布与缓冲（上屏即写完），否则笔迹一直挂着让用户以为没生效
            window shouldContain "canvasView.resetStrokeBuffer()"
            window shouldContain "canvasView.clearInk()"
        }

        "写得比识别快时不会误上屏（落笔那一下候选还没出来就什么都不做）" {
            val window = File(WINDOW).readText()
            // commitFirstCandidate 必须是「有候选才上屏」——识别仍在跑时 activeCandidates
            // 还是空的，这一笔不能被当成「采纳上一字」。守的就是这个短路。
            val block = window.substringAfter("private fun commitFirstCandidate()").substringBefore("fun commitCandidateAt")
            block shouldContain "if (activeCandidates.isEmpty()) return"
            block shouldContain "commitCandidateAt(0, keepCandidates = true)"
            // commitCandidateAt 越界索引要安静返回，不能让自动上屏把应用打崩
            window shouldContain "val candidate = activeCandidates.getOrNull(index) ?: return"
        }

        "自动上屏后保留候选列，误识别可以点别的候选替换" {
            val window = File(WINDOW).readText()
            // 自动上屏若立刻清栏，用户既看不到「识别成了什么」，也没法改选——
            // 准确率不足时自动上屏反而更烦。所以自动上屏走 keepCandidates = true。
            window shouldContain "private var autoCommittedText: String? = null"
            window shouldContain "keepCandidates: Boolean"
            window shouldContain "if (keepCandidates)"
            window shouldContain "autoCommittedText = candidate"
            // 改选时先把上一个自动送进去的字删掉，判据是「光标前就是它」，
            // 与 KeyWordsTranslationWindow.replaceInEditor 同一手法（用户挪过光标就不动）
            window shouldContain "private fun replacePreviousAutoCommitIfAny()"
            window shouldContain "if (before.endsWith(previous)) ic.deleteSurroundingText(previous.length, 0)"
            // 上屏这一刻才换新笔画缓冲（预识别与提交共用同一份笔画，
            // 在识别阶段清缓冲会让提交阶段读到空笔画、候选闪一下消失）
            window shouldContain "canvasView.resetStrokeBuffer()"
            window shouldContain "canvasView.clearInk()"
            // 手动点选才是终局：清栏、清自动上屏标记
            window shouldContain "autoCommittedText = null"
        }

        "自动上屏是「追加」不是「改选」：绝不能删掉上一个字（2026-10-27 实测）" {
            // 实测 bug：写完「王」再写「十」，输入框只剩「十」——第二个字把第一个删了。
            // 真因是自动上屏那条路也调了 replacePreviousAutoCommitIfAny。
            val window = File(WINDOW).readText()
            // 从「自动上屏」那段注释起截到 replacePreviousAutoCommitIfAny 的定义之前，
            // 这样锚点唯一，不会误匹配上面 5 行的包装方法。
            val block =
                window
                    .substringAfter("// ── 自动上屏（写完就上屏）")
                    .substringBefore("private fun replacePreviousAutoCommitIfAny()")
            // 自动上屏分支里不允许出现撤回**调用**（撤回只会误删上一个字）。
            // 注意不能直接查 replacePreviousAutoCommitIfAny：上面那段注释里就提到了它，
            // 要连带括号一起匹配才是调用。
            val autoBranch = block.substringBefore("} else {")
            autoBranch shouldNotContain "replacePreviousAutoCommitIfAny()"
            autoBranch shouldContain "service.commitText(candidate)"
            // 改选分支里才允许撤回
            val manualBranch = block.substringAfter("} else {")
            manualBranch shouldContain "replacePreviousAutoCommitIfAny()"
        }
    })
