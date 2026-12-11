/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.core.Candidates
import com.osfans.trime.core.CompositionProto
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.RimePresentationSnapshot
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.DEFAULT_THEME_ID
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.translation.CloudCandidateTranslationController
import com.osfans.trime.ime.bar.InputBarDelegate
import com.osfans.trime.ime.broadcast.EnterKeyDisplayDelegate
import com.osfans.trime.ime.broadcast.InputBroadcaster
import com.osfans.trime.ime.candidates.popup.PopupCandidatesMode
import com.osfans.trime.ime.composition.PreeditDelegate
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.keyboard.InputFeedbackManager
import com.osfans.trime.ime.keyboard.KeyboardPrefs.useLandscapeMetrics
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.keyboard.handwriting.HandwritingWindow
import com.osfans.trime.ime.keywords.KEYWORDS_ONE_HAND_RAIL_WIDTH_DP
import com.osfans.trime.ime.keywords.KeyWordsBottomActions
import com.osfans.trime.ime.keywords.KeyWordsTranslationController
import com.osfans.trime.ime.keywords.calculateKeyWordsKeyboardViewport
import com.osfans.trime.ime.popup.PopupDelegate
import com.osfans.trime.ime.symbol.LiquidWindow
import com.osfans.trime.ime.window.BoardWindowManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.above
import splitties.views.dsl.constraintlayout.below
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.centerHorizontally
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.endToStartOf
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.startToEndOf
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.imageView
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent
import splitties.views.imageDrawable
import timber.log.Timber

/**
 * 输入区域高度的四个来源（见 [resolveBoardWindowHeight]）。
 */
internal data class BoardHeightInputs(
    val keyboardHeightPx: Int,
    val reclaimedPx: Int,
    val handwritingHeightPx: Int,
    val handwritingAttached: Boolean,
)

/**
 * 决定 `windowManager.view`（各种面板的宿主）该有多高。
 *
 * 抽成纯函数是为了能单测：这段算式以前内联在协程里，改坏了只能靠装机目测。
 *
 * 规则：
 * - 全屏书写优先：整块屏幕都能写，宿主占满屏高（[fullscreen] 为真时忽略其它输入）；
 * - 手写窗口贴在栈顶时用它的请求高度（画板档位 / 全屏书写）；请求为 0 或负数时
 *   **回退**到主键盘高度，绝不把面板高度设成 0——那会让整个输入区域消失；
 * - 其他窗口沿用老算式：主键盘高度 + 候选栏让出的高（保证两种形态下总高一致，
 *   背景图不重缩放）。
 */
internal fun resolveBoardWindowHeight(
    inputs: BoardHeightInputs,
    keyboardHeightPx: Int = inputs.keyboardHeightPx,
    reclaimedPx: Int = inputs.reclaimedPx,
    fullscreen: Boolean = false,
    displayHeightPx: Int = 0,
): Int {
    if (fullscreen && displayHeightPx > 0) return displayHeightPx
    val fallback = (keyboardHeightPx + reclaimedPx).coerceAtLeast(0)
    if (!inputs.handwritingAttached) return fallback
    return if (inputs.handwritingHeightPx > 0) inputs.handwritingHeightPx else fallback
}

/**
 * 全屏书写布局能不能安全施加上去。
 *
 * 全屏分支把画布面板的高度完全交给约束（`topToTop=PARENT` + `bottomToTop=候选栏` +
 * `MATCH_CONSTRAINT`）。这条链**只要有一头是 [LayoutParams.NO_ID] 就会整条塌掉**：
 * ConstraintLayout 把 `-1` 当成「没写这条约束」，剩下的单边 + MATCH_CONSTRAINT
 * 算出来的高度是 0，画布与控制条一起消失；而 `onComputeInsets` 仍按整屏注册
 * touchableRegion，于是整块屏幕吃掉所有触摸——用户看到的就是「点全屏之后卡死，
 * 什么都点不了，也退不出去」（2026-11-01 用户反馈，真因是 `InputBarDelegate.view`
 * 从来没设过 id）。
 *
 * 所以施加前必须确认锚点是个真实的 view id。不成立时**不要**进全屏：
 * 退化成普通手写键盘还能用，比给用户一块吞触摸的黑屏好得多。
 *
 * 注意合法 id 一律 > 0：`PARENT_ID` 是 0、`UNSET`/`NO_ID` 是 -1，
 * 拿 `>= 0` 判会把 parent 也当成锚点，那正是这条判据要挡的错法。
 */
internal fun canApplyFullscreenWriting(anchorId: Int): Boolean = anchorId > 0

/**
 * Successor of the old InputRoot
 */
@SuppressLint("ViewConstructor")
class InputView(
    service: TrimeInputMethodService,
    rime: RimeSession,
    theme: Theme,
) : BaseInputView(service, rime, theme) {
    private val keyboardBackground =
        imageView {
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
    private val leftPaddingSpace =
        LinearLayout(themedContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

    private val rightPaddingSpace =
        LinearLayout(themedContext).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }

    private val bottomActions = KeyWordsBottomActions(service, themedContext, { windowManager }) { keyboardView }
    private val bottomPaddingSpace = bottomActions.view

    private val updateWindowViewHeightJob: Job

    private val inputDepMgr = InputDependencyManager.initialize(this, themedContext, theme, service, rime)
    private val di = inputDepMgr.di
    private val broadcaster: InputBroadcaster by di.instance()
    private val cloudCandidates: CloudCandidateTranslationController by di.instance()
    private val popup: PopupDelegate by di.instance()
    private val enterKeyDisplay: EnterKeyDisplayDelegate by di.instance()
    private val preedit: PreeditDelegate by di.instance()
    private val windowManager: BoardWindowManager by di.instance()
    private val inputBar: InputBarDelegate by di.instance()
    private val keyboardWindow: KeyboardWindow by di.instance()
    private val liquidWindow: LiquidWindow by di.instance()
    private val handwritingWindow: HandwritingWindow by di.instance()
    private val translationController: KeyWordsTranslationController by di.instance()

    private val candidatesMode by AppPrefs.defaultInstance().candidates.mode

    private val keyboardSidePadding = theme.generalStyle.keyboardPadding
    private val keyboardSidePaddingLandscape = theme.generalStyle.keyboardPaddingLand
    private val keyboardBottomPadding = theme.generalStyle.keyboardPaddingBottom
    private val keyboardBottomPaddingLandscape = theme.generalStyle.keyboardPaddingLandBottom

    private val keyboardSidePaddingPx: Int
        get() {
            val value =
                if (context.useLandscapeMetrics()) keyboardSidePaddingLandscape else keyboardSidePadding
            return dp(value)
        }

    private var lastAppearanceState = Triple(false, false, false)

    private fun broadcastKeyAppearanceUpdate() {
        val composing = rime.run { statusCached.isComposing }
        val hasMenu = rime.run { hasMenu }
        val paging = rime.run { paging }
        val current = Triple(composing, hasMenu, paging)
        if (current != lastAppearanceState) {
            lastAppearanceState = current
            broadcaster.onKeyAppearanceUpdate(current.first, current.second, current.third)
        }
    }

    private val keyboardBottomPaddingPx: Int
        get() {
            val value =
                if (context.useLandscapeMetrics()) keyboardBottomPaddingLandscape else keyboardBottomPadding
            return dp(value)
        }

    val keyboardView: View

    init {
        // MUST call before any operation
        inputDepMgr.start()

        windowManager.cacheResidentWindow(keyboardWindow, createView = true)
        windowManager.cacheResidentWindow(liquidWindow)
        windowManager.cacheResidentWindow(handwritingWindow)
        // show KeyboardWindow by default
        windowManager.attachWindow(KeyboardWindow)

        keyboardBackground.imageDrawable = ColorManager.getDrawable("keyboard_background")

        keyboardView =
            constraintLayout {
                isMotionEventSplittingEnabled = true
                add(
                    keyboardBackground,
                    lParams {
                        centerInParent()
                    },
                )
                // 栏高只有一个写入者（InputBarDelegate 写正文区 contentView），外层整栏按子 View 求和。
                // 以前这里也按 themedHeight 设过一次固定高，与委托里的算式不同，两处互相覆盖。
                add(
                    inputBar.view,
                    lParams(matchParent, wrapContent) {
                        topOfParent()
                        centerHorizontally()
                    },
                )
                add(
                    leftPaddingSpace,
                    lParams {
                        below(inputBar.view)
                        startOfParent()
                        bottomOfParent()
                    },
                )
                add(
                    rightPaddingSpace,
                    lParams {
                        below(inputBar.view)
                        endOfParent()
                        bottomOfParent()
                    },
                )
                add(
                    windowManager.view,
                    lParams {
                        below(inputBar.view)
                        above(bottomPaddingSpace)
                    },
                )
                add(
                    bottomPaddingSpace,
                    lParams {
                        startToEndOf(leftPaddingSpace)
                        endToStartOf(rightPaddingSpace)
                        bottomOfParent()
                    },
                )
            }

        updateWindowViewHeightJob =
            service.lifecycleScope.launch {
                // 展开全部候选时候选栏转 GONE，让出来的高度补给面板，
                // 这样两种形态下输入法窗口总高一致，背景图不会重缩放。
                //
                // 手写窗口另有独立的请求高度（画板高度档位 / 全屏书写，见
                // HandwritingWindow.requestedBoardHeight）：它贴在栈顶时以它的请求为准，
                // 否则画布永远被主键盘高度锁死——那正是「画板太小」的结构性原因。
                combine(
                    keyboardWindow.currentKeyboardHeight,
                    inputBar.reclaimableBarHeightPx,
                    handwritingWindow.requestedBoardHeight,
                    handwritingWindow.attached,
                    handwritingWindow.fullscreenWriting,
                ) { keyboardHeightPx, reclaimedPx, handwritingPx, handwritingAttached, fullscreen ->
                    BoardHeightInputs(
                        keyboardHeightPx = keyboardHeightPx,
                        reclaimedPx = reclaimedPx,
                        handwritingHeightPx = handwritingPx,
                        handwritingAttached = handwritingAttached,
                    ) to fullscreen
                }.collect { (inputs, fullscreen) ->
                    // 常驻窗口的手写高度要先同步给窗口自己，它据此换算档位百分比
                    handwritingWindow.updateKeyboardHeight(inputs.keyboardHeightPx)
                    // 先切布局再写高度：全屏那条分支把高度交给约束（MATCH_CONSTRAINT），
                    // 这里再写死像素就会把约束算好的高度覆盖掉。
                    applyFullscreenWritingLayout(fullscreen)
                    if (!fullscreen) {
                        val target =
                            resolveBoardWindowHeight(
                                inputs,
                                keyboardHeightPx = inputs.keyboardHeightPx,
                                reclaimedPx = inputs.reclaimedPx,
                                fullscreen = false,
                                displayHeightPx = resources.displayMetrics.heightPixels,
                            )
                        Timber.d(
                            "board height: keyboard=${inputs.keyboardHeightPx} reclaimed=${inputs.reclaimedPx} " +
                                "hw=${inputs.handwritingHeightPx} hwAttached=${inputs.handwritingAttached} -> $target",
                        )
                        windowManager.view.updateLayoutParams { height = target }
                    }
                }
            }

        updateKeyboardSize()

        add(
            preedit.ui.root,
            lParams(wrapContent, wrapContent) {
                above(keyboardView)
                startOfParent()
            },
        )

        add(
            keyboardView,
            lParams(matchParent, wrapContent) {
                centerHorizontally()
                bottomOfParent()
            },
        )

        add(
            popup.root,
            lParams(matchParent, matchParent) {
                centerInParent()
            },
        )
    }

    /**
     * 全屏书写的布局切换（2026-10-27 用户要求「键盘向下收缩，整块屏幕都能写，
     * 没有画板或者画板是透明的」）。
     *
     * 对齐其他输入法的做法：输入法窗口占满整屏、**背景透明**，画布铺满整屏但不画底色
     * （只画墨迹），候选栏收缩到**底部**一条并把层级提到画布之上。这样：
     * - 应用本体仍然可见（只有底栏那一条被键盘占用，见 `ImeInsetsPolicy.fullscreenContentTop`），
     *   用户能看到自己正在往哪个输入框写字、已经上屏的字长什么样；
     * - 整块屏幕都能落笔，不再有「画板」这个可见边界。
     *
     * 退出时逐项还原：背景图回来、候选栏回顶部、面板退回「栏下方」的原约束。
     */
    private fun applyFullscreenWritingLayout(fullscreen: Boolean) {
        // 锚点无效时绝不进全屏：整屏的 touchableRegion 配上 0 高的画布，
        // 用户会卡在一个「什么都点不了、也退不出去」的画面上（见 canApplyFullscreenWriting）。
        val enter = fullscreen && canApplyFullscreenWriting(inputBar.view.id)
        if (fullscreen && !enter) {
            Timber.w("handwriting fullscreen skipped: input bar has no id (${inputBar.view.id})")
        }
        if (fullscreenWritingApplied == enter) return
        Timber.d("fullscreen layout: $fullscreenWritingApplied -> $enter")
        fullscreenWritingApplied = enter
        val unset = LayoutParams.UNSET
        if (enter) {
            // 背景图会挡住应用界面：全屏书写期间整个输入法窗口透明，只留底栏自己的底色。
            keyboardBackground.visibility = View.GONE
            bottomPaddingSpace.visibility = View.GONE
            // 候选栏收缩到屏幕底部（「键盘向下收缩」的那一条）。
            inputBar.view.updateLayoutParams<LayoutParams> {
                topToTop = unset
                bottomToBottom = LayoutParams.PARENT_ID
            }
            // 关键之二（2026-11-01）：先把 keyboardView 撑满，再让面板吃约束。
            //
            // keyboardView 平时是 wrapContent（键盘有多高它就多高）。全屏时面板的高度改由
            // 「顶边贴父 + 底边贴候选栏 + MATCH_CONSTRAINT」决定，而这道约束**要读父高度**——
            // 父高度又是 wrapContent（要读子高度），父子互相依赖成环，ConstraintLayout
            // 解不开就全部塌成 0，屏幕上一点输入法都看不到（只剩系统导航栏）。
            // 这就是「点全屏之后卡死」的第二层原因：第一层（锚点 NO_ID）修好后仍然全黑。
            // 先给 keyboardView 一个确定高度，高度就能自上而下传递：
            // 窗口满屏 → keyboardView 满屏 → 面板 = 屏高 − 候选栏高。
            keyboardView.updateLayoutParams<LayoutParams> {
                height = LayoutParams.MATCH_PARENT
            }
            // 面板（手写画布）从屏幕顶端铺到候选栏顶部。
            //
            // 关键：这里**必须让高度由约束决定**（MATCH_CONSTRAINT），不能同时给固定像素高。
            // 2026-10-27 实测踩到：上一版把手写画布的请求高度算成整屏高（2400），
            // 又加了「底边 = 候选栏顶」这条约束，两者叠加使面板比可用空间高出
            // 一个底栏的高度 → 面板底部的控制条压到屏幕上沿之外、候选栏被挤到
            // 控制条下面并被屏幕裁掉（截图 `out/shots/fs-bug-06-bottom-zoom.png`：
            // 候选「num. one」只露出半行，正好和最底下两个键重叠）。
            // 高度交给约束后，面板自然等于「屏高 − 候选栏高」，控制条就贴在候选栏上方。
            windowManager.view.updateLayoutParams<LayoutParams> {
                topToBottom = unset
                bottomToBottom = unset
                topToTop = LayoutParams.PARENT_ID
                bottomToTop = inputBar.view.id
                height = LayoutParams.MATCH_CONSTRAINT
            }
        } else {
            keyboardBackground.visibility = View.VISIBLE
            bottomPaddingSpace.visibility = View.VISIBLE
            // 还原 keyboardView 的 wrapContent：全屏时它被撑成 MATCH_PARENT 才能断开父子环，
            // 不还原的话普通键盘会撑满整屏、把应用界面顶掉。
            keyboardView.updateLayoutParams<LayoutParams> {
                height = LayoutParams.WRAP_CONTENT
            }
            inputBar.view.updateLayoutParams<LayoutParams> {
                bottomToBottom = unset
                topToTop = LayoutParams.PARENT_ID
            }
            windowManager.view.updateLayoutParams<LayoutParams> {
                // 还原必须逐条对齐 init 时的初始约束（`below(inputBar)` + `above(bottomPaddingSpace)`）。
                // 2026-11-06 实测踩坑：这里原先写成 bottomToBottom=PARENT、并把 bottomToTop 清掉，
                // 于是面板与 bottomPaddingSpace（底部工具行）都钉在父容器底 → keyboardView 的
                // wrap_content 收缩、两者重叠——拼音键帽叠在工具行上，且本进程内不会自愈。
                // 探针数据：错乱态 keyboardView=742（wm 与 bps 重叠），正常态 973（互不重叠）。
                topToTop = unset
                bottomToBottom = unset
                topToBottom = inputBar.view.id
                bottomToTop = bottomPaddingSpace.id
            }
        }
        // 全屏 → 普通（或反过来）都要重算候选栏的底部让位：insets 不一定在切换时重发，
        // 只等 onApplyWindowInsets 的话，进全屏那一次候选栏仍会压在导航条下面。
        applySegmentBottomInset()
    }

    /**
     * 候选栏底部的导航栏让位。
     *
     * 普通键盘不用让：窗口本来就被系统顶在导航栏上方，那条缝由 bottomPaddingSpace 兜着。
     * 全屏书写时窗口铺到屏幕最底（画布要能写到最下面），这块 padding 又被隐藏了，
     * 候选栏必须自己让——否则它沉到手势条底下，译文行被压掉半截
     * （2026-11-01 实测的「候选显示不全」之一）。
     */
    private fun applySegmentBottomInset() {
        val target = if (fullscreenWritingApplied) navBarBottomInset else 0
        if (inputBar.view.paddingBottom == target) return
        inputBar.view.setPadding(
            inputBar.view.paddingLeft,
            inputBar.view.paddingTop,
            inputBar.view.paddingRight,
            target,
        )
    }

    private var fullscreenWritingApplied = false

    /**
     * 此刻是否处于全屏书写（供 `onComputeInsets` 决定「谁算键盘」）。
     *
     * 必须复用同一份 [fullscreenWritingApplied]：它由上面那段协程在**布局真的切过去**
     * 之后才置位。若改成直接读偏好，偏好刚改、布局还没切的那一帧就会出现
     * 「insets 按全屏算、布局还是键盘模式」的错配，表现为键盘闪一下。
     */
    internal val fullscreenWritingActive: Boolean
        get() = fullscreenWritingApplied

    /**
     * 全屏书写时底部那一条（候选栏 + 手写控制条）的高度。
     *
     * 手写控制条悬浮在画布内底部、不属于 [inputBar] 的布局树，所以只能由手写窗口报；
     * 候选栏高度取它自己的 measured 高度（它此刻贴在屏幕底部）。
     */
    internal fun fullscreenBottomBarHeightPx(): Int {
        val bar = inputBar.view.height.coerceAtLeast(0)
        return handwritingWindow.fullscreenBottomBarHeight(bar)
    }

    private fun updateKeyboardSize() {
        bottomPaddingSpace.updateLayoutParams {
            height = keyboardBottomPaddingPx
        }
        val isKeyWordsTheme = ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID
        for (index in 0 until bottomPaddingSpace.childCount) {
            bottomPaddingSpace.getChildAt(index).visibility =
                if (isKeyWordsTheme && keyboardBottomPaddingPx >= dp(40)) View.VISIBLE else View.INVISIBLE
        }
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val viewport = if (isKeyWordsTheme) {
            calculateKeyWordsKeyboardViewport(
                availableWidth = resources.displayMetrics.widthPixels,
                themePadding = keyboardSidePaddingPx,
                railWidth = dp(KEYWORDS_ONE_HAND_RAIL_WIDTH_DP),
                mode = AppPrefs.defaultInstance().keyboard.oneHandMode.getValue(),
                landscape = landscape,
            )
        } else {
            calculateKeyWordsKeyboardViewport(
                availableWidth = resources.displayMetrics.widthPixels,
                themePadding = keyboardSidePaddingPx,
                railWidth = 0,
                mode = AppPrefs.Keyboard.OneHandMode.OFF,
                landscape = landscape,
            )
        }
        updateSideSpace(leftPaddingSpace, viewport.leftInset)
        updateSideSpace(rightPaddingSpace, viewport.rightInset)
        updateOneHandRail(isKeyWordsTheme, landscape)

        val unset = LayoutParams.UNSET
        windowManager.view.updateLayoutParams<LayoutParams> {
            if (viewport.leftInset == 0) {
                startToEnd = unset
                startOfParent()
            } else {
                startToStart = unset
                startToEndOf(leftPaddingSpace)
            }
            if (viewport.rightInset == 0) {
                endToStart = unset
                endOfParent()
            } else {
                endToEnd = unset
                endToStartOf(rightPaddingSpace)
            }
        }
        inputBar.view.setPadding(viewport.leftInset, 0, viewport.rightInset, 0)
    }

    private fun updateSideSpace(space: View, width: Int) {
        space.visibility = if (width == 0) View.GONE else View.VISIBLE
        space.updateLayoutParams { this.width = width }
    }

    private fun updateOneHandRail(isKeyWordsTheme: Boolean, landscape: Boolean) {
        leftPaddingSpace.removeAllViews()
        rightPaddingSpace.removeAllViews()
        if (!isKeyWordsTheme || landscape) return

        val prefs = AppPrefs.defaultInstance().keyboard
        val mode = prefs.oneHandMode.getValue()
        if (mode == AppPrefs.Keyboard.OneHandMode.OFF) return

        val rail = if (mode == AppPrefs.Keyboard.OneHandMode.LEFT) rightPaddingSpace else leftPaddingSpace
        val oppositeMode = if (mode == AppPrefs.Keyboard.OneHandMode.LEFT) {
            AppPrefs.Keyboard.OneHandMode.RIGHT
        } else {
            AppPrefs.Keyboard.OneHandMode.LEFT
        }
        val switchIcon = if (mode == AppPrefs.Keyboard.OneHandMode.LEFT) {
            R.drawable.ic_baseline_arrow_right_24
        } else {
            R.drawable.ic_baseline_arrow_left_24
        }
        rail.addView(
            createOneHandButton(switchIcon, R.string.one_hand_switch_side) {
                prefs.oneHandMode.setValue(oppositeMode)
            },
        )
        rail.addView(
            createOneHandButton(R.drawable.ic_baseline_keyboard_24, R.string.one_hand_exit) {
                prefs.oneHandMode.setValue(AppPrefs.Keyboard.OneHandMode.OFF)
            },
        )
    }

    private fun createOneHandButton(
        iconRes: Int,
        descriptionRes: Int,
        action: () -> Unit,
    ): ImageView = ImageView(themedContext).apply {
        val size = dp(48)
        layoutParams = LinearLayout.LayoutParams(size, size).apply {
            val margin = dp(2)
            setMargins(margin, margin, margin, margin)
        }
        setPadding(dp(12), dp(12), dp(12), dp(12))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        imageDrawable = ContextCompat.getDrawable(context, iconRes)
        imageTintList = ColorStateList.valueOf(ColorManager.getColor("off_key_text_color"))
        background = RippleDrawable(
            ColorStateList.valueOf(ColorManager.getColor("hilited_off_key_back_color")),
            ColorManager.getDecorDrawable(
                "off_key_back_color",
                "key_border_color",
                dp(theme.generalStyle.keyBorder),
                dp(theme.generalStyle.roundCorner),
            ),
            null,
        )
        contentDescription = context.getString(descriptionRes)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            InputFeedbackManager.keyPressSound()
            InputFeedbackManager.keyPressVibrate(this)
            action()
        }
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        navBarBottomInset = getNavBarBottomInset(insets)
        bottomPaddingSpace.updateLayoutParams<LayoutParams> {
            bottomMargin = navBarBottomInset
        }
        // 全屏书写时候选栏贴着窗口底边，必须自己让开导航栏（见 applySegmentBottomInset）。
        applySegmentBottomInset()
        return insets
    }

    /** 系统导航栏贴在窗口底部的高度；全屏书写时候选栏据此让位。 */
    private var navBarBottomInset = 0

    fun startInput(
        info: EditorInfo,
        restarting: Boolean = false,
    ) {
        bottomActions.dismiss()
        updateEnterKeyLabel(info)
        broadcaster.onStartInput(info)
        if (!restarting) {
            windowManager.attachWindow(KeyboardWindow)
        }
    }

    fun captureCloudTranslationText(text: String): Boolean = translationController.captureCommittedText(text)

    internal fun sentenceCommitSnapshot(): com.osfans.trime.core.CommitSentence? {
        val state = cloudCandidates.sentenceState
        val store = com.osfans.trime.data.footprints.InputFootprints.storeOrNull?.sentences ?: return null
        return state.translation?.takeIf { cloudCandidates.allowsSentencePreview && state.status == com.osfans.trime.data.translation.SentenceCandidateStatus.READY }
            ?.let { com.osfans.trime.core.CommitSentence(state.source, it, store.ticket()) }
    }

    fun deactivateCloudTranslation() {
        bottomActions.dismiss()
        translationController.deactivate()
        cloudCandidates.deactivate()
    }

    fun onRimeKeyQueued() {
        broadcaster.onRimeKeyInput()
    }

    fun updateEnterKeyLabel(info: EditorInfo) {
        enterKeyDisplay.updateLabelOnEditorInfo(info)
    }

    override fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.SchemaMessage -> {
                broadcaster.onRimeSchemaUpdated(it.data)

                windowManager.attachWindow(KeyboardWindow)
            }

            is RimeMessage.OptionMessage -> {
                broadcaster.onRimeOptionUpdated(it.data)

                if (it.data.option == "_liquid_keyboard") {
                    ContextCompat.getMainExecutor(service).execute {
                        windowManager.attachWindow(LiquidWindow)
                        liquidWindow.setDataByIndex(0)
                    }
                }
            }
            is RimeMessage.CompositionMessage -> {
                val data = if (candidatesMode == PopupCandidatesMode.ALWAYS_SHOW) {
                    CompositionProto()
                } else {
                    it.data
                }
                broadcaster.onCompositionUpdate(data)
            }
            is RimeMessage.BulkCandidatesMessage -> {
                broadcaster.onCandidateListUpdate(it.data)
            }
            else -> {}
        }
        broadcastKeyAppearanceUpdate()
    }

    override fun handleRimePresentation(snapshot: RimePresentationSnapshot) {
        val composition =
            if (candidatesMode == PopupCandidatesMode.ALWAYS_SHOW) {
                CompositionProto()
            } else {
                snapshot.composition
            }
        broadcaster.onCompositionUpdate(composition)
        when (val candidates = snapshot.candidates) {
            is Candidates.Bulk -> broadcaster.onCandidateListUpdate(candidates)
            is Candidates.Paged -> Unit
        }
        broadcaster.onInputStatusUpdate(snapshot.status)
        broadcastKeyAppearanceUpdate()
    }

    fun updateSelection(
        start: Int,
        end: Int,
    ) {
        broadcaster.onSelectionUpdate(start, end)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean = inputBar.handleInlineSuggestions(response)

    override fun onDetachedFromWindow() {
        bottomActions.dismiss()
        ViewCompat.setOnApplyWindowInsetsListener(this, null)
        // cancel the notification job and clear all broadcast receivers,
        // implies that InputView should not be attached again after detached.
        updateWindowViewHeightJob.cancel()
        popup.root.removeAllViews()
        inputDepMgr.stop()
        super.onDetachedFromWindow()
    }
}
