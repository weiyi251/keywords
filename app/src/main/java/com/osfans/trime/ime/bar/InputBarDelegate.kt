/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.bar

import android.content.Context
import android.os.Build
import android.util.Size
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InlineSuggestion
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ViewAnimator
import android.widget.inline.InlineContentView
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.core.Candidates
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.RimeRuntimeState
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.daemon.launchOnReady
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.footprints.InputFootprintPolicy
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.KeyActionManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.bar.ui.AlwaysUi
import com.osfans.trime.ime.bar.ui.CandidateUi
import com.osfans.trime.ime.bar.ui.TabUi
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.candidates.bilingual.bilingualPhoneticLineHeight
import com.osfans.trime.ime.candidates.bilingual.bilingualTranslationLineHeight
import com.osfans.trime.ime.candidates.bilingual.candidateSourceRowHeight
import com.osfans.trime.ime.candidates.bilingual.resolveCandidateTypography
import com.osfans.trime.ime.candidates.compact.CompactCandidateDelegate
import com.osfans.trime.ime.candidates.unrolled.window.FlexboxUnrolledCandidateWindow
import com.osfans.trime.ime.core.InputView
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.keyboard.CommonKeyboardActionListener
import com.osfans.trime.ime.keyboard.KeyBehavior
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.keywords.KEYWORDS_TRANSLATION_BAR_HEIGHT_DP
import com.osfans.trime.ime.keywords.KeyWordsTranslationController
import com.osfans.trime.ime.keywords.KeyWordsTranslationStateListener
import com.osfans.trime.ime.keywords.KeyWordsTranslationWindow
import com.osfans.trime.ime.keywords.association.ASSOCIATION_CONTEXT_CHARS
import com.osfans.trime.ime.keywords.association.ASSOCIATION_SUGGESTION_LIMIT
import com.osfans.trime.ime.keywords.association.AssociationStore
import com.osfans.trime.ime.switches.SwitchOptionWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.main.ClipEditActivity
import com.osfans.trime.util.AppUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.core.add
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.math.max

class InputBarDelegate : InputBroadcastReceiver {
    private val di = InputDependencyManager.getInstance().di
    private val context: Context by di.instance()
    private val service: TrimeInputMethodService by di.instance()
    private val theme: Theme by di.instance()
    private val windowManager: BoardWindowManager by di.instance()
    private val commonKeyboardActionListener: CommonKeyboardActionListener by di.instance()
    private val candidate: CompactCandidateDelegate by di.instance()
    private val inputView: InputView by di.instance()
    private val rime: RimeSession by di.instance()
    private val translationController: KeyWordsTranslationController by di.instance()

    private val minimumToolBarHeight = theme.toolBar.primaryButton?.size?.getOrNull(1) ?: 0
    private val themedHeight = theme.generalStyle.run { max(candidateViewHeight + commentHeight, minimumToolBarHeight) }

    private val candidateTypography = theme.generalStyle.run {
        resolveCandidateTypography(
            candidateTextSize = candidateTextSize,
            commentTextSize = commentTextSize,
            compactCandidateTextSize = compactCandidateTextSize,
            compactTranslationTextSize = compactTranslationTextSize,
            compactPhoneticTextSize = compactPhoneticTextSize,
        )
    }

    private val sourceRowHeight = candidateSourceRowHeight(theme.generalStyle.candidateViewHeight, candidateTypography.candidateTextSize, context.resources.configuration.fontScale)

    private val bilingualTranslationLine =
        theme.generalStyle.run {
            bilingualTranslationLineHeight(
                candidateTypography.translationTextSize * context.resources.configuration.fontScale,
                commentHeight,
            )
        }

    private val bilingualPhoneticLine =
        bilingualPhoneticLineHeight(candidateTypography.phoneticTextSize * context.resources.configuration.fontScale)

    private val bilingualPhoneticThemedHeight =
        max(sourceRowHeight + bilingualTranslationLine + bilingualPhoneticLine, minimumToolBarHeight)

    private val prefs = AppPrefs.defaultInstance()

    private val hideQuickBar by prefs.keyboard.hideInputBar

    private val clipboardSuggestion by prefs.clipboard.clipboardSuggestion

    private val clipboardSuggestionTimeout by prefs.clipboard.clipboardSuggestionTimeout

    // 联想开关在「输入设置」里（2026-12-09 从剪贴板分组迁出）
    private val associationSuggestion by prefs.general.associationSuggestion

    private val associationSuggestionTimeout by prefs.general.associationSuggestionTimeout

    private var associationTimeoutJob: Job? = null

    /**
     * 正在计算的联想刷新任务。
     *
     * 上屏与选区变化都会触发刷新，连打时会多次查询同时在飞；不取消旧的，
     * 谁后返回谁覆盖，可能显示上一条上下文的建议。
     */
    private var associationRefreshJob: Job? = null

    /** Rime 当前有没有真实候选。收起联想时用它决定工具栏该回 Candidate 还是 Always。 */
    private var hasRimeCandidates: Boolean = false

    /** 编辑器是不是密码框；是的话不学习、不联想。 */
    private var associationBlockedByInputType: Boolean = false

    private var clipboardTimeoutJob: Job? = null
    private var unrolledCandidatesVisible = false
    private var requestedBarState = QuickBarStateMachine.State.Always
    private var currentRuntimeState = RimeDaemon.runtimeState.value
    private var candidateContentHeight = themedHeight

    /** 展开全部候选时本栏转 GONE，让给候选面板的高度（像素），未展开为 0。由 InputView 叠到窗口高度上。 */
    val reclaimableBarHeightPx = MutableStateFlow(0)

    private var isClipboardFresh: Boolean = false
    private var isInlineSuggestionPresent: Boolean = false

    @Keep
    private val onClipboardUpdateListener = ClipboardHelper.OnClipboardUpdateListener {
        if (!clipboardSuggestion) return@OnClipboardUpdateListener
        service.lifecycleScope.launch {
            if (it.text.isNullOrEmpty()) {
                isClipboardFresh = false
            } else {
                alwaysUi.clipboardUi.text.text = it.text.take(42)
                isClipboardFresh = true
                launchClipboardTimeoutJob()
            }
            evalAlwaysUiState()
        }
    }

    private fun launchClipboardTimeoutJob() {
        clipboardTimeoutJob?.cancel()
        val timeout = clipboardSuggestionTimeout * 1000L
        if (timeout < 0L) return
        clipboardTimeoutJob = service.lifecycleScope.launch {
            delay(timeout)
            isClipboardFresh = false
            clipboardTimeoutJob = null
            evalAlwaysUiState()
        }
    }

    private fun evalAlwaysUiState() {
        val newState =
            when {
                isClipboardFresh -> AlwaysUi.State.Clipboard
                isInlineSuggestionPresent -> AlwaysUi.State.InlineSuggestion
                else -> AlwaysUi.State.Toolbar
            }
        if (newState == alwaysUi.currentState) return
        alwaysUi.updateState(newState)
    }

    /**
     * 按当前编辑器上下文刷新联想建议。
     *
     * 触发点有两个，都**不是按键回调**（踩坑 27：`sendKeyEvent` 是异步投递，按键后读编辑器会慢一拍）：
     * ① 上屏回调 —— 有新词进历史，重新算建议；
     * ② 编辑器选区变化 —— 用户挪了光标/删了字，上下文变了。
     */
    private fun refreshAssociationSuggestions() {
        // 旧的查询一律作废：连打时只认最后一次上下文，避免旧结果后到覆盖新结果。
        associationRefreshJob?.cancel()
        if (!associationSuggestion || associationBlockedByInputType) {
            clearAssociationSuggestions()
            return
        }
        associationRefreshJob =
            service.lifecycleScope.launch {
                val context = service.currentInputConnection?.let { ic ->
                    runCatching { ic.getTextBeforeCursor(ASSOCIATION_CONTEXT_CHARS, 0)?.toString() }.getOrNull()
                }.orEmpty()
                val suggestions =
                    runCatching { AssociationStore.suggest(context, ASSOCIATION_SUGGESTION_LIMIT) }
                        .getOrElse { emptyList() }
                if (suggestions.isEmpty()) {
                    clearAssociationSuggestions()
                    return@launch
                }
                // 联想候选只由候选栏持有，这里不再存第二份，避免两处状态不同步。
                // 交给候选栏用同一套格子渲染，位置和字体与普通候选一致；
                // 传整条建议而不是纯文本，补全型（git → GitHub）才能在点击时替换前缀。
                candidate.showAssociationCandidates(suggestions)
                setAssociationBarVisible(visible = true)
                launchAssociationTimeoutJob()
                evalAlwaysUiState()
            }
    }

    /** 点击联想格：上屏后立刻收起旧建议，新的联想由选区变化回调接着算。 */
    internal fun onAssociationCandidatePicked() {
        dismissAssociationSuggestion()
    }

    /**
     * 联想候选占用候选栏，所以要把工具栏状态机切到 Candidate。
     * 收起时若 Rime 自己已有候选，就保持 Candidate，别误切回 Always。
     */
    private fun setAssociationBarVisible(visible: Boolean) {
        barStateMachine.push(
            QuickBarStateMachine.TransitionEvent.CandidatesUpdated,
            QuickBarStateMachine.BooleanKey.CandidateEmpty to if (visible) false else !hasRimeCandidates,
        )
    }

    private fun launchAssociationTimeoutJob() {
        associationTimeoutJob?.cancel()
        val timeout = associationSuggestionTimeout * 1000L
        if (timeout < 0L) return
        associationTimeoutJob =
            service.lifecycleScope.launch {
                delay(timeout)
                associationTimeoutJob = null
                clearAssociationSuggestions()
            }
    }

    private fun dismissAssociationSuggestion() {
        associationRefreshJob?.cancel()
        associationRefreshJob = null
        associationTimeoutJob?.cancel()
        associationTimeoutJob = null
        clearAssociationSuggestions()
    }

    private fun clearAssociationSuggestions() {
        // 以候选栏持有的建议为准，不在这里另存一份「空/非空」状态。
        if (!candidate.hasAssociationCandidates()) return
        candidate.clearAssociationCandidates()
        setAssociationBarVisible(visible = false)
        evalAlwaysUiState()
    }

    private val swipeDownHideKeyboardCallback: ((KeyBehavior) -> Unit) = { d ->
        if (d == KeyBehavior.SWIPE_DOWN) {
            service.requestHideSelf(0)
        }
    }

    private val alwaysUi: AlwaysUi by lazy {
        AlwaysUi(context, theme) { action ->
            if (action.isNotEmpty()) {
                commonKeyboardActionListener.listener.onAction(KeyActionManager.getAction(action))
            } else {
                windowManager.attachWindow(SwitchOptionWindow())
            }
        }.apply {
            hideKeyboardButton.apply {
                setOnClickListener { service.requestHideSelf(0) }
                onSwipe = swipeDownHideKeyboardCallback
            }
            clipboardUi.suggestionView.apply {
                setOnClickListener {
                    val content = ClipboardHelper.lastBean?.text
                    content?.let { service.commitText(it) }
                    dismissClipboardSuggestion()
                }
                setOnLongClickListener {
                    ClipboardHelper.lastBean?.let {
                        AppUtils.launchClipEdit(context, it.id, ClipEditActivity.FROM_CLIPBOARD)
                    }
                    true
                }
            }
            clipboardUi.dismiss.setOnClickListener {
                dismissClipboardSuggestion()
            }
        }
    }

    private fun dismissClipboardSuggestion() {
        clipboardTimeoutJob?.cancel()
        clipboardTimeoutJob = null
        isClipboardFresh = false
        evalAlwaysUiState()
    }

    private val candidateUi by lazy {
        CandidateUi(context, theme, candidate.candidateView).apply {
            unrollButton.apply {
                onSwipe = swipeDownHideKeyboardCallback
            }
            translateButton.setOnClickListener { candidate.toggleManualSentenceTranslation() }
        }
    }

    private val tabUi by lazy {
        TabUi(context, theme)
    }

    private val barStateMachine =
        QuickBarStateMachine.new {
            switchUiByState(it)
        }

    private val runtimeStatusView by lazy {
        TextView(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(16), 0, context.dp(16), 0)
            setTextColor(ColorManager.getColor("candidate_text_color"))
            textSize = theme.generalStyle.commentTextSize
            isFocusable = true
        }
    }

    private val translationWindow by lazy {
        KeyWordsTranslationWindow(context, translationController)
    }

    private val translationStateListener = KeyWordsTranslationStateListener {
        switchUiByState(requestedBarState)
        updateDisplayedHeight()
    }

    val unrollButtonStateMachine =
        UnrollButtonStateMachine.new {
            when (it) {
                UnrollButtonStateMachine.State.ClickToAttachWindow -> {
                    setUnrollButtonToAttach()
                    setUnrollButtonEnabled(true)
                }
                UnrollButtonStateMachine.State.ClickToDetachWindow -> {
                    setUnrollButtonToDetach()
                    setUnrollButtonEnabled(true)
                }
                UnrollButtonStateMachine.State.Hidden -> {
                    setUnrollButtonEnabled(false)
                }
            }
        }

    private fun setUnrollButtonToAttach() {
        candidateUi.unrollButton.setOnClickListener {
            windowManager.attachWindow(FlexboxUnrolledCandidateWindow())
        }
        candidateUi.unrollButton.setIcon(R.drawable.ic_baseline_expand_more_24)
    }

    private fun setUnrollButtonToDetach() {
        candidateUi.unrollButton.setOnClickListener {
            windowManager.attachWindow(KeyboardWindow)
        }
        candidateUi.unrollButton.setIcon(R.drawable.ic_baseline_expand_less_24)
    }

    private fun setUnrollButtonEnabled(enabled: Boolean) {
        candidateUi.unrollButton.visibility = if (enabled) View.VISIBLE else View.INVISIBLE
    }

    internal fun setUnrolledCandidatesVisible(visible: Boolean) {
        if (unrolledCandidatesVisible == visible) return
        unrolledCandidatesVisible = visible
        view.visibility = if (visible || hideQuickBar) View.GONE else View.VISIBLE
        updateDisplayedHeight()
    }

    /** 「译」键：只在有候选可翻时露面；按下去之后整句条正挂着，图标保持全亮。 */
    internal fun setTranslateButton(visible: Boolean, active: Boolean) {
        val button = candidateUi.translateButton
        button.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        button.alpha = if (active) 1f else 0.55f
    }

    override fun onCandidateListUpdate(data: Candidates.Bulk) {
        hasRimeCandidates = data.candidates.isNotEmpty()
        if (hasRimeCandidates && candidate.hasAssociationCandidates()) {
            // 用户开始打拼音：真实候选优先，联想词让位。
            associationRefreshJob?.cancel()
            associationRefreshJob = null
            associationTimeoutJob?.cancel()
            associationTimeoutJob = null
            candidate.clearAssociationCandidates()
        }
        barStateMachine.push(
            QuickBarStateMachine.TransitionEvent.CandidatesUpdated,
            QuickBarStateMachine.BooleanKey.CandidateEmpty to !hasRimeCandidates,
        )
        refreshCandidateHeight()
    }

    internal fun refreshCandidateHeight() {
        // 只看偏好、不看当前有没有候选：栏高是常驻的，打字前后不能跳。
        val reserveTranslationLine =
            prefs.candidates.bilingualTranslation.getValue()
        candidateUi.setTranslationReserve(reserveTranslationLine)
        candidateContentHeight = candidateBarContentHeight(
            themedHeight = themedHeight,
            sourceRowHeight = sourceRowHeight,
            translationLineHeight = bilingualTranslationLine,
            phoneticLineHeight = bilingualPhoneticLine,
            reserveTranslationLine = reserveTranslationLine,
            reservePhoneticLine = prefs.candidates.bilingualPhonetic.getValue(),
        )
        updateDisplayedHeight()
    }

    private fun switchUiByState(state: QuickBarStateMachine.State) {
        requestedBarState = state
        if (currentRuntimeState != RimeRuntimeState.READY) {
            showRuntimeState(currentRuntimeState)
            return
        }
        val index = state.ordinal
        if (contentView.displayedChild == index) return
        val new = contentView.getChildAt(index)
        if (new != tabUi.root) {
            tabUi.setBackButtonOnClickListener { }
            tabUi.setTitle("")
            tabUi.removeExternal()
        }
        contentView.displayedChild = index
        updateDisplayedHeight()
    }

    private fun showRuntimeState(state: RimeRuntimeState) {
        currentRuntimeState = state
        if (state == RimeRuntimeState.READY) {
            switchUiByState(requestedBarState)
            return
        }
        runtimeStatusView.apply {
            when (state) {
                RimeRuntimeState.PREPARING -> {
                    setText(R.string.rime_runtime_preparing)
                    contentDescription = context.getString(R.string.rime_runtime_preparing)
                    isClickable = false
                    setOnClickListener(null)
                }
                RimeRuntimeState.FAILED -> {
                    setText(R.string.rime_runtime_failed_repair)
                    contentDescription = context.getString(R.string.rime_runtime_failed_repair)
                    isClickable = true
                    setOnClickListener { RimeDaemon.repairRime() }
                }
                RimeRuntimeState.READY -> Unit
            }
        }
        contentView.displayedChild = RUNTIME_STATUS_CHILD_INDEX
        updateDisplayedHeight()
    }

    private fun updateDisplayedHeight() {
        // candidateContentHeight 由偏好决定、与打字状态无关，闲置与组句共用一个高度才不会跳。
        val targetHeight = candidateBarTargetHeight(
            runtimeReady = currentRuntimeState == RimeRuntimeState.READY,
            translationActive = translationController.isActive,
            showingTab = requestedBarState == QuickBarStateMachine.State.Tab,
            contentHeight = candidateContentHeight,
            phoneticThemedHeight = bilingualPhoneticThemedHeight,
            themedHeight = themedHeight,
        )
        val showTranslation = currentRuntimeState == RimeRuntimeState.READY &&
            translationController.isActive && requestedBarState != QuickBarStateMachine.State.Tab
        translationWindow.root.visibility = if (showTranslation) View.VISIBLE else View.GONE
        // 整栏 = 候选正文 + 译文带。外层 view 不再被设高，由 LinearLayout 按子 View 求和；
        // 这里只写 contentView 一处。此前 InputView 与本函数各写一次同一条栏高，两边算式不同、
        // 谁后跑谁赢，那就是栏高 bug 反复回来的根源。
        reclaimableBarHeightPx.value = context.dp(
            reclaimableBarHeight(
                barTotalHeight = targetHeight + if (showTranslation) KEYWORDS_TRANSLATION_BAR_HEIGHT_DP else 0,
                unrolledCandidatesVisible = unrolledCandidatesVisible,
                hideQuickBar = hideQuickBar,
            ),
        )
        contentView.layoutParams?.let { params ->
            val pixels = context.dp(targetHeight)
            if (params.height != pixels) {
                params.height = pixels
                contentView.layoutParams = params
            }
        }
    }

    private val contentView by lazy {
        ViewAnimator(context).apply {
            visibility =
                if (hideQuickBar || unrolledCandidatesVisible) {
                    View.GONE
                } else {
                    View.VISIBLE
                }
            background =
                ColorManager.getDecorDrawable(
                    "candidate_background",
                    "candidate_border_color",
                    dp(theme.generalStyle.candidateBorder),
                    dp(theme.generalStyle.candidateBorderRound),
                )
            add(alwaysUi.root, lParams(matchParent, matchParent))
            add(candidateUi.root, lParams(matchParent, matchParent))
            add(tabUi.root, lParams(matchParent, matchParent))
            add(runtimeStatusView, lParams(matchParent, matchParent))

            addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view: View) {
                        translationController.addListener(translationStateListener)
                        ClipboardHelper.addOnUpdateListener(onClipboardUpdateListener)
                    }

                    override fun onViewDetachedFromWindow(view: View) {
                        translationController.removeListener(translationStateListener)
                        ClipboardHelper.removeOnUpdateListener(onClipboardUpdateListener)
                    }
                },
            )

            syncToolbarOptionStates()
            post {
                evalAlwaysUiState()
                refreshCandidateHeight()
                service.lifecycleScope.launch {
                    RimeDaemon.runtimeState.collect(::showRuntimeState)
                }
            }
        }
    }

    val view by lazy {
        LinearLayout(context).apply {
            // 必须显式给 id：`InputView` 的全屏布局要拿这条栏当约束锚点
            // （panel 的 bottomToTop = 本栏）。约束目标写成 View.NO_ID(-1) 时
            // ConstraintLayout 视作「无约束」，那条边直接被丢掉——全屏书写时
            // 面板只剩一条顶部约束 + MATCH_CONSTRAINT，高度塌成 0，画布与控制条
            // 一起消失；而 touchableRegion 仍按整屏注册，于是整块屏幕吞掉触摸，
            // 用户「什么都点不了、也退不出全屏」（2026-11-01 用户反馈）。
            id = R.id.input_bar_root
            orientation = LinearLayout.VERTICAL
            visibility = if (hideQuickBar || unrolledCandidatesVisible) View.GONE else View.VISIBLE
            setBackgroundColor(ColorManager.getColor("candidate_background"))
            addView(translationWindow.root.apply { visibility = View.GONE }, LinearLayout.LayoutParams(-1, context.dp(KEYWORDS_TRANSLATION_BAR_HEIGHT_DP)))
            addView(contentView, LinearLayout.LayoutParams(-1, context.dp(themedHeight)))
        }
    }

    override fun onStartInput(info: EditorInfo) {
        // 密码框 / 声明了 IME_FLAG_NO_PERSONALIZED_LEARNING 的输入框一律不学习、不联想
        associationBlockedByInputType = !InputFootprintPolicy.canRecord(info.inputType, info.imeOptions)
        hasRimeCandidates = false
        dismissAssociationSuggestion()
        evalAlwaysUiState()
    }

    /**
     * 编辑器选区变化 = 文本真的变了（含上屏、删除、粘贴、物理键盘——这些都不产 KeyMessage）。
     *
     * 放在这里而不是按键回调，是踩坑 27 的结论：`sendKeyEvent` 异步投递，按键后立刻读编辑器
     * 必然慢一拍。
     */
    override fun onSelectionUpdate(start: Int, end: Int) {
        refreshAssociationSuggestions()
    }

    override fun onWindowAttached(window: BoardWindow) {
        alwaysUi.refreshToolbar()
        if (window is BoardWindow.BarBoardWindow) {
            tabUi.setTitle(window.title)
            window.onCreateBarView()?.let { tabUi.addExternal(it, window.showTitle) }
            tabUi.setBackButtonOnClickListener {
                windowManager.attachWindow(KeyboardWindow)
            }
            barStateMachine.push(QuickBarStateMachine.TransitionEvent.BarBoardWindowAttached)
        }
    }

    override fun onWindowDetached(window: BoardWindow) {
        barStateMachine.push(QuickBarStateMachine.TransitionEvent.WindowDetached)
    }

    private val suggestionSize by lazy {
        Size(ViewGroup.LayoutParams.WRAP_CONTENT, context.dp(themedHeight))
    }

    private val directExecutor by lazy {
        Executor { it.run() }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    fun handleInlineSuggestions(response: InlineSuggestionsResponse): Boolean {
        val suggestions = response.inlineSuggestions
        if (suggestions.isEmpty()) {
            isInlineSuggestionPresent = false
            return true
        }
        var pinned: InlineSuggestion? = null
        val scrollable = mutableListOf<InlineSuggestion>()
        var extraPinnedCount = 0
        suggestions.forEach {
            if (it.info.isPinned) {
                if (pinned == null) {
                    pinned = it
                } else {
                    scrollable.add(extraPinnedCount++, it)
                }
            } else {
                scrollable.add(it)
            }
        }
        service.lifecycleScope.launch {
            alwaysUi.inlineSuggestionsUi.setPinnedView(
                pinned?.let { inflateInlineContentView(it) },
            )
        }
        service.lifecycleScope.launch {
            val views = scrollable.map { s ->
                service.lifecycleScope.async {
                    inflateInlineContentView(s)
                }
            }.awaitAll()
            alwaysUi.inlineSuggestionsUi.setScrollableViews(views)
        }
        isInlineSuggestionPresent = true
        evalAlwaysUiState()
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private suspend fun inflateInlineContentView(suggestion: InlineSuggestion): InlineContentView? = suspendCancellableCoroutine { c ->
        // callback view might be null
        suggestion.inflate(context, suggestionSize, directExecutor) { v ->
            c.resume(v)
        }
    }

    /**
     * Seed the toolbar toggle buttons with the current value of their rime
     * options. Rime access stays here in the delegate: the buttons themselves
     * are pure views and only react to [updateButtonsStyle].
     */
    private fun syncToolbarOptionStates() {
        val options = alwaysUi.toggleOptions()
        if (options.isEmpty()) return
        rime.launchOnReady { api ->
            val states = options.associateWith { api.getRuntimeOption(it) }
            ContextCompat.getMainExecutor(context).execute {
                states.forEach { (option, enabled) ->
                    alwaysUi.updateButtonsStyle(option, enabled)
                }
            }
        }
    }

    override fun onRimeOptionUpdated(value: RimeMessage.OptionMessage.Data) {
        alwaysUi.updateButtonsStyle(value.option, value.value)
    }

    private companion object {
        const val RUNTIME_STATUS_CHILD_INDEX = 3
    }
}
