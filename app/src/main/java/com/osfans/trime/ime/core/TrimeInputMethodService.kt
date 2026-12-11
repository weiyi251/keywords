/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.ClipData
import android.content.Context
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.RectF
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InlineSuggestionsRequest
import android.view.inputmethod.InlineSuggestionsResponse
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.Keep
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.core.KeyModifiers
import com.osfans.trime.core.KeyValue
import com.osfans.trime.core.RIME_NO_PERSONALIZED_LEARNING_OPTION
import com.osfans.trime.core.RimeApi
import com.osfans.trime.core.RimeCommitEvent
import com.osfans.trime.core.RimeKeyMapping
import com.osfans.trime.core.RimeMessage
import com.osfans.trime.core.RimeRuntimeSnapshot
import com.osfans.trime.core.RimeRuntimeState
import com.osfans.trime.core.statusTextRes
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.base.DEFAULT_SCHEMA_ID
import com.osfans.trime.data.footprints.InputFootprintPolicy
import com.osfans.trime.data.footprints.InputFootprintRecorder
import com.osfans.trime.data.footprints.TypingStatsStore
import com.osfans.trime.data.footprints.shouldCountTyping
import com.osfans.trime.data.prefs.AppLanguage
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.prefs.PreferenceDelegateProvider
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ime.candidates.emoji.EmojiCandidateRegistry
import com.osfans.trime.ime.candidates.emoji.isEmojiCandidateIndex
import com.osfans.trime.ime.composition.CandidatesView
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.keyboard.InputFeedbackManager
import com.osfans.trime.ime.keyboard.handwriting.HandwritingWindow
import com.osfans.trime.ime.keywords.association.AssociationStore
import com.osfans.trime.receiver.RimeIntentReceiver
import com.osfans.trime.util.any
import com.osfans.trime.util.findSectionFrom
import com.osfans.trime.util.forceShowSelf
import com.osfans.trime.util.monitorCursorAnchor
import com.osfans.trime.util.styledFloat
import com.osfans.trime.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.kodein.di.direct
import org.kodein.di.instance
import splitties.bitflags.hasFlag
import splitties.systemservices.clipboardManager
import splitties.systemservices.inputMethodManager
import timber.log.Timber
import java.util.concurrent.atomic.AtomicLong

/** [輸入法][InputMethodService]主程序  */

open class TrimeInputMethodService : LifecycleInputMethodService() {
    private lateinit var rime: RimeSession
    private lateinit var inputPipeline: RimeInputPipeline

    @Volatile private var activeInputSessionId = 0L

    @Volatile private var sentenceEditorActive = false
    private val sentenceLifecycle = AtomicLong()

    private val prefs = AppPrefs.defaultInstance()
    private lateinit var decorView: View
    private lateinit var contentView: FrameLayout
    private lateinit var lastKnownConfig: Configuration
    private var inputView: InputView? = null
    private var candidatesView: CandidatesView? = null
    private var bootstrapView: FrameLayout? = null
    private var bootstrapPanel: LinearLayout? = null
    private var bootstrapStatusView: TextView? = null
    private var bootstrapRepairButton: Button? = null
    private var bootstrapCopyButton: Button? = null
    private var installedInputView: View? = null
    private var renderedInputAttemptId = 0L
    private var inputViewRequested = false
    private var themeListenersRegistered = false
    private var preferenceListenersRegistered = false
    private var feedbackInitialized = false
    private var receiverRegistered = false
    private var themeInitializationFailed = false
    private var lastThemeAttemptId = 0L
    private val navBarManager = NavigationBarManager()
    private val inputDeviceManager = InputDeviceManager { useVirtualKeyboard, useCandidatesView ->
        postRimeJob {
            setCandidatePagingMode(useCandidatesView)
        }
        currentInputConnection?.monitorCursorAnchor(useCandidatesView)
        window.window?.let {
            navBarManager.evaluate(it, useVirtualKeyboard)
        }
    }
    private val rimeIntentReceiver = RimeIntentReceiver()

    /** 手写窗口单例（InputView 建立时初始化的 DI），候选点击路由用手写分支时才解析。 */
    private val handwritingWindow: HandwritingWindow by lazy {
        InputDependencyManager.getInstance().di.direct.instance()
    }

    private var lastCommittedText: String = ""

    private var composingText: String = ""

    private var cursorUpdateIndex = 0

    internal var currentSelectionStart: Int = -1
        private set

    internal var currentSelectionEnd: Int = -1
        private set

    private val recreateInputViewPrefs: Array<PreferenceDelegate<*>> = arrayOf(
        prefs.keyboard.expandKeypressArea,
        prefs.keyboard.hideKeySymbol,
        prefs.keyboard.hideKeyHint,
        prefs.keyboard.hideInputBar,
        prefs.keyboard.spacebarSlideCursor,
        prefs.keyboard.backspaceSlideDelete,
        prefs.keyboard.heightMode,
        prefs.keyboard.keycapStyle,
        prefs.keyboard.oneHandMode,
        prefs.advanced.ignoreSystemGestureInsets,
    )

    @Keep
    private val recreateInputViewListener =
        PreferenceDelegate.OnChangeListener<Any> { _, _ ->
            ThemeManager.activeThemeOrNull?.let(::replaceInputView)
        }

    /**
     * 手写画板高度 / 全屏书写变更（2026-10-26 用户要求这两项可在设置页调）。
     *
     * 只让手写窗口重算，不重建整个 InputView：重建会重挂所有常驻窗口，
     * 顺手把用户正在写的笔画和候选一起清掉。
     *
     * **必须容忍「DI 还没初始化」**：设置页建屏时会触发一次偏好回调
     * （`PreferenceDelegateOwner.createUi` 把默认值走一遍 notifyChange），
     * 而那时输入法窗口可能根本没建立过。直接 `by lazy` 解析单例会抛
     * `IllegalStateException: InputDependencyManager is not initialized`，
     * 表现就是「点进手写设置页 → 应用闪退」（2026-10-26 装机复现）。
     */
    private fun refreshHandwritingBoardIfReady() {
        if (!InputDependencyManager.isInitialized) return
        runCatching { handwritingWindow.refreshBoardPreferences() }
            .onFailure { Timber.w(it, "refresh handwriting board failed") }
    }

    @Keep
    private val handwritingBoardListener =
        PreferenceDelegate.OnChangeListener<Any> { _, _ ->
            refreshHandwritingBoardIfReady()
        }

    @Keep
    private val handwritingFullscreenListener =
        PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
            refreshHandwritingBoardIfReady()
        }

    @Keep
    private val recreateCandidatesViewListener =
        PreferenceDelegateProvider.OnChangeListener {
            ThemeManager.activeThemeOrNull?.let(::replaceCandidateView)
        }

    @Keep
    private val appLanguageListener =
        PreferenceDelegate.OnChangeListener<String> { _, _ ->
            // 已构造的 View 持有旧 Resources，必须重建才能换到新语言的文案
            val theme = ThemeManager.activeThemeOrNull
            if (theme != null && inputView != null) replaceInputViews(theme)
        }

    @Keep
    private val onThemeChangeListener =
        ThemeManager.OnThemeChangeListener {
            replaceInputViews(it)
        }

    @Keep
    private val onColorChangeListener =
        ColorManager.OnColorChangeListener {
            ContextCompat.getMainExecutor(this).execute {
                replaceInputViews(it)
            }
        }

    /**
     * Post a Rime barrier operation to the ordered input pipeline.
     *
     * Candidate selection, paging, composition clearing and editor changes use barriers so they
     * always observe all keys queued before them.
     */
    fun postRimeJob(block: suspend RimeApi.() -> Unit): Boolean {
        val inputSessionId = activeInputSessionId
        val sentence = inputView?.sentenceCommitSnapshot()
        return inputPipeline.postBarrier {
            rime.runOnReady {
                withCommitContext(inputSessionId, sentence, block)
            }
        }
    }

    internal fun canRepeatDelete(): Boolean = !inputPipeline.hasPendingInput

    /** Post one lossless key command. Consecutive keys may share one presentation refresh. */
    fun postRimeKey(block: suspend RimeApi.() -> Unit): Boolean {
        val inputSessionId = activeInputSessionId
        val sentence = inputView?.sentenceCommitSnapshot()
        return inputPipeline.postKey {
            rime.runOnReady {
                withCommitContext(inputSessionId, sentence, block)
            }
        }
    }

    fun selectCandidateFromCurrentPresentation(
        index: Int,
        global: Boolean,
    ) {
        val version = rime.run { presentationFlow.value.version }
        selectCandidateFromPresentation(version, index, global)
    }

    fun selectCandidateFromPresentation(
        expectedVersion: Long,
        index: Int,
        global: Boolean,
    ) {
        // 手写候选不在 Rime 组字里：主候选栏此刻显示的是 HandwritingWindow 的识别结果，
        // 点选直接上屏对应候选字（rime 的 selectCandidate 对不上号），版本校验也不适用。
        // 窗口脱离/清屏时会广播空候选，缓冲非空即手写态。
        if (handwritingWindow.hasActiveCandidates) {
            handwritingWindow.commitCandidateAt(index)
            return
        }
        // emoji 格子带负数哨兵下标（见 EmojiCandidateSlot）。它不在 Rime 候选表里，
        // 交给 selectCandidate(idx) 只会选错词，所以这里直接上屏。
        // 上屏 emoji 会清掉当前组字——与选中文候选的语义一致（青简也是这么做的）。
        if (isEmojiCandidateIndex(index)) {
            postRimeJob {
                val emoji = EmojiCandidateRegistry.emojiAt(index)
                if (emoji != null) {
                    commitTextDirect(emoji)
                    clearComposition()
                }
            }
            return
        }
        postCandidateOperation(expectedVersion) {
            selectCandidate(index, global)
        }
    }

    fun deleteCandidateFromPresentation(
        expectedVersion: Long,
        index: Int,
        global: Boolean,
    ) {
        // 手写候选不在用户词库里，「忘记该词」没有对象，静默忽略。
        if (handwritingWindow.hasActiveCandidates) return
        postCandidateOperation(expectedVersion) {
            deleteCandidate(index, global)
        }
    }

    private fun postCandidateOperation(
        expectedVersion: Long,
        operation: suspend RimeApi.() -> Unit,
    ) {
        postRimeJob {
            val currentVersion = presentationFlow.value.version
            if (!isCurrentPresentation(expectedVersion, currentVersion)) {
                inputPipeline.recordStaleCandidateSelection()
                refreshPresentation()
                return@postRimeJob
            }
            operation()
        }
    }

    fun recordCandidateModelBuild(elapsedNanos: Long) {
        inputPipeline.recordCandidateModelBuild(elapsedNanos)
    }

    private suspend fun updateRimeOption(api: RimeApi) {
        try {
            if (api.selectedSchemaId() !in setOf(DEFAULT_SCHEMA_ID, com.osfans.trime.ime.keyboard.NINE_KEY_SCHEMA_ID)) {
                api.selectSchema(DEFAULT_SCHEMA_ID)
            }
            api.setRuntimeOption("zh_simp", true)
            api.setRuntimeOption("soft_cursor", prefs.keyboard.useSoftCursor.getValue()) // 軟光標
            // KeyWords targets common Simplified Chinese first. Keep Rime's charset filter enabled
            // so rare extension ideographs that most Android fonts cannot render do not become candidates.
            api.setRuntimeOption("extended_charset", false)
            val editorInfo = currentInputEditorInfo
            api.setRuntimeOption(
                RIME_NO_PERSONALIZED_LEARNING_OPTION,
                editorInfo == null || InputFootprintPolicy.shouldDisablePersonalizedLearning(
                    editorInfo.inputType,
                    editorInfo.imeOptions,
                ),
            )
        } catch (e: Exception) {
            Timber.e(e)
        }
    }

    private fun registerReceiver() {
        val intentFilter =
            IntentFilter().apply {
                addAction(RimeIntentReceiver.ACTION_DEPLOY)
                addAction(RimeIntentReceiver.ACTION_SYNC_USER_DATA)
            }
        ContextCompat.registerReceiver(
            this,
            rimeIntentReceiver,
            intentFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    /**
     * IME 的 context 不吃 per-app language，这里按应用内语言覆盖 locale，
     * 否则键盘与各弹层的文案永远跟随系统语言（设置页是中文、键盘是英文）。
     */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        rime = RimeDaemon.createSession(javaClass.name)
        TypingPerformanceMonitor.reset()
        inputPipeline =
            RimeInputPipeline(
                scope = lifecycleScope,
                flushPresentation = { rime.runOnReady { refreshPresentation() } },
                onKeyQueued = { inputView?.onRimeKeyQueued() },
                onFailure = { Timber.e(it, "Rime input command failed") },
            )
        lifecycleScope.launch {
            rime.run { messageFlow }.collect {
                handleRimeMessage(it)
            }
        }
        lifecycleScope.launch {
            rime.run { commitFlow }.collect(::handleRimeCommit)
        }
        lifecycleScope.launch {
            rime.run { presentationFlow }.collect { snapshot ->
                updateComposingText(snapshot.inlinePreedit)
            }
        }
        recreateInputViewPrefs.forEach {
            it.registerOnChangeListener(recreateInputViewListener)
        }
        prefs.candidates.registerOnChangeListener(recreateCandidatesViewListener)
        prefs.general.appLanguage.registerOnChangeListener(appLanguageListener)
        // 手写偏好（画板高度 / 全屏书写）改完回到输入法要立刻按新偏好重排，
        // 不必等下一次冷启动。窗口是常驻单例，直接让它自己刷新即可。
        prefs.handwriting.boardHeight.registerOnChangeListener(handwritingBoardListener)
        prefs.handwriting.fullscreen.registerOnChangeListener(handwritingFullscreenListener)
        preferenceListenersRegistered = true
        lifecycleScope.launch {
            RimeDaemon.runtimeSnapshot.collect { snapshot ->
                val state = RimeDaemon.runtimeState.value
                if (state == RimeRuntimeState.PREPARING && snapshot.attemptId != lastThemeAttemptId) {
                    themeInitializationFailed = false
                }
                if (state == RimeRuntimeState.READY && lastThemeAttemptId != snapshot.attemptId) {
                    lastThemeAttemptId = snapshot.attemptId
                    RimeDaemon.markThemeInitializing()
                    runCatching {
                        rime.runOnReady { ThemeManager.init(resources.configuration) }
                    }.onSuccess {
                        themeInitializationFailed = false
                        RimeDaemon.markThemeReady()
                    }.onFailure { error ->
                        themeInitializationFailed = true
                        Timber.e(error, "Unable to initialize input theme")
                        RimeDaemon.markThemeFailed(error)
                    }
                }
                if (ThemeManager.isInitialized && !themeListenersRegistered) {
                    ThemeManager.addOnChangedListener(onThemeChangeListener)
                    ColorManager.addOnChangedListener(onColorChangeListener)
                    themeListenersRegistered = true
                }
                if (inputViewRequested) renderInputViewState(state, snapshot)
            }
        }
        InputFeedbackManager.init(this)
        feedbackInitialized = true
        registerReceiver()
        receiverRegistered = true
        Timber.d("onCreate")
        decorView = window.window!!.decorView
        contentView = decorView.findViewById(android.R.id.content)
        lastKnownConfig = Configuration(resources.configuration)
    }

    private fun handleRimeMessage(it: RimeMessage<*>) {
        when (it) {
            is RimeMessage.CommitTextMessage -> {
                handleRimeCommit(RimeCommitEvent(it.data, activeInputSessionId))
            }
            is RimeMessage.InlinePreeditMessage -> {
                updateComposingText(it.data)
            }
            is RimeMessage.KeyMessage ->
                it.data.let msg@{
                    if (it.isVirtual) {
                        when (it.value.value) {
                            RimeKeyMapping.RimeKey_Return -> handleReturnKey()
                            else -> {
                                val keyCode = it.value.keyCode
                                val printable = printableKeyCommitText(
                                    value = it.value.value,
                                    ctrl = it.modifiers.ctrl,
                                    alt = it.modifiers.alt,
                                    meta = it.modifiers.meta,
                                    shift = it.modifiers.shift,
                                )
                                when {
                                    // 可打印字符一律以文本上屏：远程桌面/输入桥接类应用只消费
                                    // commitText，收不到注入的按键事件（见 PrintableKeyCommitPolicy）
                                    printable != null -> commitText(printable)
                                    keyCode != KeyEvent.KEYCODE_UNKNOWN -> {
                                        // recognized keyCode
                                        sendDownUpKeyEvent(
                                            keyCode,
                                            it.modifiers.metaState or meta(
                                                alt = it.modifiers.alt,
                                                shift = it.modifiers.shift,
                                                ctrl = it.modifiers.ctrl,
                                                meta = it.modifiers.meta,
                                            ),
                                        )
                                        if (it.modifiers.ctrl && keyCode == KeyEvent.KEYCODE_C) clearTextSelection()
                                    }
                                    it.value.value > 0 -> {
                                        runCatching {
                                            commitText(Character.toString(it.value.value))
                                        }.getOrElse { t -> Timber.w(t, "Unable to commit an unhandled virtual key") }
                                    }
                                    else -> {
                                        Timber.w("Unhandled virtual key without a character")
                                    }
                                }
                            }
                        }
                    } else {
                        val keyCode = it.value.keyCode
                        if (keyCode != KeyEvent.KEYCODE_UNKNOWN) {
                            // recognized keyCode
                            val eventTime = SystemClock.uptimeMillis()
                            if (it.modifiers.release) {
                                sendUpKeyEvent(eventTime, keyCode, it.modifiers.metaState)
                            } else {
                                sendDownKeyEvent(eventTime, keyCode, it.modifiers.metaState)
                            }
                        } else {
                            if (!it.modifiers.release && it.value.value > 0) {
                                runCatching {
                                    commitText(Character.toString(it.value.value))
                                }.getOrElse { t -> Timber.w(t, "Unable to commit an unhandled physical key") }
                            } else {
                                Timber.w("Unhandled physical key without a character")
                            }
                        }
                    }
                }
            is RimeMessage.DeployMessage -> {
                if (it.data == RimeMessage.DeployMessage.State.Success && ThemeManager.isInitialized) {
                    ThemeManager.selectTheme(ThemeManager.prefs.selectedTheme.getValue())
                }
            }
            else -> {}
        }
    }

    private fun handleRimeCommit(event: RimeCommitEvent) {
        if (!isCurrentInputSession(event.inputSessionId, activeInputSessionId)) return
        val text = event.commit.text
        if (text.isNullOrEmpty() || currentInputConnection == null) return
        if (commitText(text)) {
            InputFootprintRecorder.record(text, currentInputEditorInfo)
            event.sentence?.takeIf { it.chinese == text }?.let {
                saveSentence(it.chinese, it.english, false, it.generation, event.inputSessionId)
            }
        }
    }

    internal fun saveSentence(chinese: String, english: String, favorite: Boolean, ticket: Long? = null, session: Long = activeInputSessionId) {
        val store = com.osfans.trime.data.footprints.InputFootprints.storeOrNull?.sentences ?: return
        val info = currentInputEditorInfo ?: return
        if (!InputFootprintPolicy.canRecord(info.inputType, info.imeOptions)) return
        val generation = ticket ?: store.ticket()
        val lifecycle = sentenceLifecycle.get()
        lifecycleScope.launch {
            try {
                if (!com.osfans.trime.data.footprints.validSentencePair(chinese.trim(), english.trim())) {
                    if (favorite || store.automatic()) toast(R.string.sentences_save_failed)
                    return@launch
                }
                val saved = store.save(chinese, english, "translation", favorite, generation) {
                    activeInputSessionId == session && sentenceEditorActive && sentenceLifecycle.get() == lifecycle
                }
                if (favorite) toast(if (saved) R.string.sentences_saved else R.string.sentences_save_failed)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (favorite) toast(R.string.sentences_save_failed)
            }
        }
    }

    private fun replaceInputView(theme: Theme): InputView {
        val newInputView = InputView(this, rime, theme)
        inputView = newInputView
        inputDeviceManager.setInputView(newInputView)
        setInputView(newInputView)
        return newInputView
    }

    private fun replaceCandidateView(theme: Theme): CandidatesView {
        val newCandidatesView = CandidatesView(this, rime, theme)
        contentView.removeView(candidatesView)
        contentView.addView(newCandidatesView)
        inputDeviceManager.setCandidatesView(newCandidatesView)
        candidatesView = newCandidatesView
        return newCandidatesView
    }

    private fun replaceInputViews(theme: Theme) {
        navBarManager.evaluate(window.window!!, inputDeviceManager.useVirtualKeyboard)
        replaceInputView(theme)
        replaceCandidateView(theme)
        inputView?.updateEnterKeyLabel(currentInputEditorInfo)
    }

    override fun onDestroy() {
        inputViewRequested = false
        bootstrapView = null
        bootstrapPanel = null
        bootstrapStatusView = null
        bootstrapRepairButton = null
        bootstrapCopyButton = null
        installedInputView = null
        renderedInputAttemptId = 0L
        if (feedbackInitialized) {
            InputFeedbackManager.destroy()
            feedbackInitialized = false
        }
        inputView = null
        if (preferenceListenersRegistered) {
            recreateInputViewPrefs.forEach {
                it.unregisterOnChangeListener(recreateInputViewListener)
            }
            prefs.candidates.unregisterOnChangeListener(recreateCandidatesViewListener)
            prefs.general.appLanguage.unregisterOnChangeListener(appLanguageListener)
            prefs.handwriting.boardHeight.unregisterOnChangeListener(handwritingBoardListener)
            prefs.handwriting.fullscreen.unregisterOnChangeListener(handwritingFullscreenListener)
            preferenceListenersRegistered = false
        }
        if (themeListenersRegistered) {
            ThemeManager.removeOnChangedListener(onThemeChangeListener)
            ColorManager.removeOnChangedListener(onColorChangeListener)
            themeListenersRegistered = false
        }
        if (receiverRegistered) {
            unregisterReceiver(rimeIntentReceiver)
            receiverRegistered = false
        }
        if (::inputPipeline.isInitialized) inputPipeline.close()
        if (::rime.isInitialized) RimeDaemon.destroySession(javaClass.name)
        super.onDestroy()
    }

    private fun handleReturnKey() {
        currentInputEditorInfo.run {
            if (inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL ||
                imeOptions.hasFlag(EditorInfo.IME_FLAG_NO_ENTER_ACTION)
            ) {
                sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)
                return
            }
            if (!actionLabel.isNullOrEmpty() && actionId != EditorInfo.IME_ACTION_UNSPECIFIED) {
                currentInputConnection.performEditorAction(actionId)
                return
            }
            when (val action = imeOptions and EditorInfo.IME_MASK_ACTION) {
                EditorInfo.IME_ACTION_UNSPECIFIED,
                EditorInfo.IME_ACTION_NONE,
                -> sendDownUpKeyEvents(KeyEvent.KEYCODE_ENTER)

                else -> currentInputConnection.performEditorAction(action)
            }
        }
    }

    /**
     * https://github.com/fcitx5-android/fcitx5-android/blob/fe3a618c8fd18842305d2f8ec2880fcc67ec1679/app/src/main/java/org/fcitx/fcitx5/android/input/FcitxInputMethodService.kt#L523-#L547
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        postRimeJob { clearComposition() }
        val keyboardUiModeMask = ActivityInfo.CONFIG_KEYBOARD or
            ActivityInfo.CONFIG_KEYBOARD_HIDDEN or
            ActivityInfo.CONFIG_UI_MODE
        val diff = lastKnownConfig.diff(newConfig)
        Timber.d("onConfigurationChanged diff=$diff")
        if (diff and keyboardUiModeMask != diff) {
            super.onConfigurationChanged(newConfig)
        }
        lastKnownConfig.setTo(newConfig)
    }

    private val contentSize = floatArrayOf(0f, 0f)
    private val decorLocation = floatArrayOf(0f, 0f)
    private val decorLocationInt = intArrayOf(0, 0)
    private var decorLocationUpdated = false

    private fun updateDecorLocation() {
        contentSize[0] = contentView.width.toFloat()
        contentSize[1] =
            if (inputDeviceManager.useVirtualKeyboard) {
                inputViewLocation[1].toFloat()
            } else {
                contentView.height.toFloat()
            }
        decorView.getLocationOnScreen(decorLocationInt)
        decorLocation[0] = decorLocationInt[0].toFloat()
        decorLocation[1] = decorLocationInt[1].toFloat()
        // contentSize and decorLocation can be completely wrong,
        // when measuring right after the very first onStartInputView() of an IMS' lifecycle
        if (contentSize[0] > 0 && contentSize[1] > 0) {
            decorLocationUpdated = true
        }
    }

    private val anchorPosition = RectF()

    private fun workaroundNullCursorAnchorInfo() {
        anchorPosition.set(0f, contentSize[1], 0f, contentSize[1])
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    override fun onUpdateCursorAnchorInfo(info: CursorAnchorInfo) {
        val bounds = info.getCharacterBounds(0)
        // update anchorPosition
        if (bounds == null) {
            // composing is disabled in target app or trime settings
            // use the position of the insertion marker instead
            anchorPosition.top = info.insertionMarkerTop
            anchorPosition.left = info.insertionMarkerHorizontal
            anchorPosition.bottom = info.insertionMarkerBottom
            anchorPosition.right = info.insertionMarkerHorizontal
        } else {
            // for different writing system (e.g. right to left languages),
            // we have to calculate the correct RectF
            val horizontal = if (candidatesView?.layoutDirection == View.LAYOUT_DIRECTION_RTL) bounds.right else bounds.left
            anchorPosition.top = bounds.top
            anchorPosition.left = horizontal
            anchorPosition.bottom = bounds.bottom
            anchorPosition.right = horizontal
        }
        if (!decorLocationUpdated) {
            updateDecorLocation()
        }
        if (anchorPosition.any(Float::isNaN)) {
            workaroundNullCursorAnchorInfo()
            return
        }
        info.matrix.mapRect(anchorPosition)
        val (dX, dY) = decorLocation
        anchorPosition.offset(-dX, -dY)
        candidatesView?.updateCursorAnchor(anchorPosition, contentSize)
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(
            oldSelStart,
            oldSelEnd,
            newSelStart,
            newSelEnd,
            candidatesStart,
            candidatesEnd,
        )
        cursorUpdateIndex += 1
        currentSelectionStart = newSelStart
        currentSelectionEnd = newSelEnd
        handleCursorUpdate(newSelStart, newSelEnd, candidatesStart, candidatesEnd, cursorUpdateIndex)
        inputView?.updateSelection(newSelStart, newSelEnd)
    }

    private fun handleCursorUpdate(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
        updateIndex: Int,
    ) {
        if (newSelStart != newSelEnd) return
        if (candidatesStart == candidatesEnd) return
        if (newSelStart in candidatesStart..candidatesEnd) {
            val position = newSelStart - candidatesStart
            if (position != composingText.length) {
                postRimeJob {
                    if (updateIndex != cursorUpdateIndex) return@postRimeJob
                    Timber.d("handleCursorUpdate: move rime cursor to $position")
                    moveCursorPos(position)
                }
            }
        } else {
            Timber.d("handleCursorUpdate: clear composition")
            postRimeJob {
                clearComposition()
            }
        }
    }

    private val inputViewLocation = intArrayOf(0, 0)
    private var lastInputGeometry: Triple<Int, Int, Int>? = null

    private fun bootstrapHeight(): Int = minOf(
        (232f * resources.displayMetrics.density).toInt(),
        resources.displayMetrics.heightPixels / 2,
    ).coerceAtLeast(1)

    override fun onComputeInsets(outInsets: Insets) {
        if (inputDeviceManager.useVirtualKeyboard) {
            val panel = when (installedInputView) {
                inputView -> inputView?.keyboardView
                bootstrapView -> bootstrapPanel
                else -> null
            }
            val measured = panel != null && panel.isAttachedToWindow && panel.isShown &&
                panel.width > 0 && panel.height > 0
            val height = decorView.height.coerceAtLeast(0)
            val width = decorView.width.coerceAtLeast(0)
            inputViewLocation.fill(0)
            if (measured) panel.getLocationInWindow(inputViewLocation)
            val previousHeight = lastInputGeometry?.takeIf { it.first == width && it.second == height }?.third
            // 全屏书写：输入法窗口是满屏的（画布透明铺满），但应用不能被顶掉。
            // 这时只有底部那一条（候选栏 + 控制条）算键盘，见 ImeInsetsPolicy.fullscreenContentTop。
            val fullscreenWriting = inputView?.fullscreenWritingActive == true
            val barHeight = inputView?.fullscreenBottomBarHeightPx() ?: 0
            val top =
                if (fullscreenWriting) {
                    ImeInsetsPolicy.fullscreenContentTop(
                        windowHeight = height,
                        bottomBarHeight = barHeight,
                        fallbackHeight = previousHeight ?: bootstrapHeight(),
                    )
                } else {
                    ImeInsetsPolicy.contentTop(
                        windowHeight = height,
                        inputVisible = isInputViewShown,
                        measuredTop = inputViewLocation[1].takeIf { measured },
                        measuredHeight = panel?.height ?: 0,
                        fallbackHeight = previousHeight ?: bootstrapHeight(),
                    )
                }
            if (!fullscreenWriting && measured && top == inputViewLocation[1] && top in 1 until height) {
                lastInputGeometry = Triple(width, height, height - top)
            }
            outInsets.apply {
                contentTopInsets = top
                visibleTopInsets = top
                touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                touchableRegion.setEmpty()
                // 全屏书写时输入法窗口是满屏的，画布必须能在**整屏**接住落笔：
                // 触摸区若只留底栏那一条（非全屏的分支），上半屏的笔画会被当成应用
                // 区域的触摸而丢给下面的应用，表现就是「全屏里怎么写都没墨迹」。
                // 注意这与 contentTopInsets 是两件事：前者决定谁能收到触摸，
                // 后者决定应用自认为被键盘占了多高。
                val touchTop = if (fullscreenWriting) 0 else top
                if (isInputViewShown && touchTop < height) touchableRegion.set(0, touchTop, width, height)
            }
        } else {
            val n = decorView.findViewById<View>(android.R.id.navigationBarBackground)?.height ?: 0
            val h = decorView.height - n
            outInsets.apply {
                contentTopInsets = h
                visibleTopInsets = h
                touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE
            }
        }
    }

    // always show InputView since we delegate CandidatesView's visibility to it
    @SuppressLint("MissingSuperCall")
    override fun onEvaluateInputViewShown() = true

    fun superEvaluateInputViewShown() = super.onEvaluateInputViewShown()

    override fun onCreateInputView(): View {
        Timber.d("onCreateInputView")
        inputViewRequested = true
        val snapshot = RimeDaemon.runtimeSnapshot.value
        val theme = ThemeManager.activeThemeOrNull
        if (!themeInitializationFailed && RimeDaemon.runtimeState.value == RimeRuntimeState.READY && theme != null) {
            // onDetachedFromWindow tears an InputView down permanently. Create a ready view
            // directly instead of first mounting a full-window loading page or reusing a dead view.
            val view = InputView(this, rime, theme)
            inputView = view
            inputDeviceManager.setInputView(view)
            replaceCandidateView(theme)
            navBarManager.evaluate(window.window!!, inputDeviceManager.useVirtualKeyboard)
            installedInputView = view
            renderedInputAttemptId = snapshot.attemptId
            return view
        }
        val view = configureBootstrapView(
            failed = RimeDaemon.runtimeState.value == RimeRuntimeState.FAILED || themeInitializationFailed,
            snapshot = snapshot,
        )
        installedInputView = view
        view.post {
            if (inputViewRequested) renderInputViewState(RimeDaemon.runtimeState.value, RimeDaemon.runtimeSnapshot.value)
        }
        return view
    }

    private fun renderInputViewState(
        runtimeState: RimeRuntimeState,
        snapshot: RimeRuntimeSnapshot = RimeDaemon.runtimeSnapshot.value,
    ) {
        val effectiveRuntimeState = if (themeInitializationFailed) RimeRuntimeState.FAILED else runtimeState
        when (ImeBootstrapPolicy.resolve(effectiveRuntimeState, ThemeManager.isInitialized)) {
            ImeBootstrapState.READY -> {
                val theme = ThemeManager.activeThemeOrNull ?: return
                bootstrapView = null
                bootstrapPanel = null
                bootstrapStatusView = null
                bootstrapRepairButton = null
                bootstrapCopyButton = null
                if (
                    ImeBootstrapPolicy.shouldInstallReadyView(
                        renderedAttemptId = renderedInputAttemptId,
                        currentAttemptId = snapshot.attemptId,
                        readyViewInstalled = installedInputView === inputView,
                    )
                ) {
                    replaceInputViews(theme)
                    renderedInputAttemptId = snapshot.attemptId
                }
            }
            ImeBootstrapState.PREPARING -> showBootstrapView(failed = false, snapshot)
            ImeBootstrapState.FAILED -> showBootstrapView(failed = true, snapshot)
        }
    }

    private fun configureBootstrapView(
        failed: Boolean,
        snapshot: RimeRuntimeSnapshot,
    ): FrameLayout {
        val density = resources.displayMetrics.density
        val view = bootstrapView ?: ImeBootstrapLayout(this).also { root ->
            val container = root.panel
            bootstrapPanel = container
            container.orientation = LinearLayout.VERTICAL
            container.gravity = Gravity.CENTER
            container.setBackgroundColor(ContextCompat.getColor(this, R.color.keywords_page_background))
            val padding = (24f * density).toInt()
            container.setPadding(padding, padding, padding, padding)

            val status = TextView(this).apply {
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(ContextCompat.getColor(this@TrimeInputMethodService, R.color.keywords_cocoa))
            }
            bootstrapStatusView = status
            container.addView(
                status,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    0,
                    1f,
                ),
            )

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val buttonHeight = (48f * density).toInt()
            val repair = Button(this@TrimeInputMethodService).apply {
                minHeight = buttonHeight
                isAllCaps = false
                setText(R.string.rime_runtime_repair)
                setOnClickListener { RimeDaemon.repairRime() }
            }
            val copy = Button(this@TrimeInputMethodService).apply {
                minHeight = buttonHeight
                isAllCaps = false
                setText(R.string.rime_runtime_copy_diagnostics)
                setOnClickListener {
                    clipboardManager.setPrimaryClip(
                        ClipData.newPlainText(
                            getString(R.string.rime_runtime_diagnostics_label),
                            RimeDaemon.diagnosticText(),
                        ),
                    )
                    toast(R.string.rime_runtime_diagnostics_copied)
                }
            }
            bootstrapRepairButton = repair
            bootstrapCopyButton = copy
            actions.addView(repair, LinearLayout.LayoutParams(0, buttonHeight, 1f))
            actions.addView(copy, LinearLayout.LayoutParams(0, buttonHeight, 1f))
            container.addView(
                actions,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            bootstrapView = root
        }
        bootstrapStatusView?.setText(
            if (failed) {
                R.string.rime_runtime_failed
            } else {
                snapshot.phase.statusTextRes
            },
        )
        bootstrapStatusView?.contentDescription = bootstrapStatusView?.text
        bootstrapRepairButton?.visibility = if (failed) View.VISIBLE else View.GONE
        bootstrapCopyButton?.visibility = if (failed) View.VISIBLE else View.GONE
        return view
    }

    private fun showBootstrapView(
        failed: Boolean,
        snapshot: RimeRuntimeSnapshot,
    ) {
        val view = configureBootstrapView(failed, snapshot)
        renderedInputAttemptId = 0L
        candidatesView?.visibility = View.GONE
        if (installedInputView !== view) setInputView(view)
    }

    override fun setInputView(view: View) {
        installedInputView = view
        super.setInputView(view)
        val inputArea = contentView.findViewById<FrameLayout>(android.R.id.inputArea)
        inputArea.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
        view.updateLayoutParams<ViewGroup.LayoutParams> {
            height = ViewGroup.LayoutParams.MATCH_PARENT
        }
    }

    override fun onConfigureWindow(
        win: Window,
        isFullscreen: Boolean,
        isCandidatesOnly: Boolean,
    ) {
        win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    override fun onStartInput(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        sentenceEditorActive = false
        sentenceLifecycle.incrementAndGet()
        com.osfans.trime.data.speech.SpeechPlayback.stop()
        if (!restarting || activeInputSessionId == 0L) {
            activeInputSessionId = nextInputSessionId.incrementAndGet()
        }
        composingText = ""
        currentSelectionStart = attribute.initialSelStart
        currentSelectionEnd = attribute.initialSelEnd
        Timber.d("onStartInput: restarting=$restarting")
        val isNullType = attribute.inputType and InputType.TYPE_MASK_CLASS == InputType.TYPE_NULL
        val disablePersonalizedLearning = InputFootprintPolicy.shouldDisablePersonalizedLearning(
            attribute.inputType,
            attribute.imeOptions,
        )
        postRimeJob {
            if (restarting) {
                // when input restarts in the same editor, clear previous composition
                clearComposition()
            }
            setNullInputType(isNullType)
            setRuntimeOption(RIME_NO_PERSONALIZED_LEARNING_OPTION, disablePersonalizedLearning)
        }
    }

    private val inlineSuggestions by prefs.general.inlineSuggestions

    @RequiresApi(Build.VERSION_CODES.R)
    override fun onCreateInlineSuggestionsRequest(uiExtras: Bundle): InlineSuggestionsRequest? {
        if (!inlineSuggestions || !inputDeviceManager.useVirtualKeyboard) return null
        // Autofill can ask while the first deployment is still preparing the theme.
        if (!ThemeManager.isInitialized || themeInitializationFailed) return null
        return InlineSuggestions.createRequest(this)
    }

    @SuppressLint("NewApi")
    override fun onInlineSuggestionsResponse(response: InlineSuggestionsResponse): Boolean {
        if (!inputDeviceManager.useVirtualKeyboard) return false
        return inputView?.handleInlineSuggestions(response) == true
    }

    override fun onStartInputView(
        attribute: EditorInfo,
        restarting: Boolean,
    ) {
        sentenceEditorActive = InputFootprintPolicy.canRecord(attribute.inputType, attribute.imeOptions)
        Timber.d("onStartInputView: restarting=$restarting")
        InputFeedbackManager.startInput()
        postRimeJob {
            updateRimeOption(this)
        }
        val (useVirtualKeyboard, useCandidatesView) =
            inputDeviceManager.evaluateOnStartInputView(attribute, this)
        if (useVirtualKeyboard) {
            inputView?.startInput(attribute, restarting)
        }
        if (useCandidatesView) {
            if (currentInputConnection?.monitorCursorAnchor() != true) {
                if (!decorLocationUpdated) {
                    updateDecorLocation()
                }
                workaroundNullCursorAnchorInfo()
            }
        }
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        sentenceEditorActive = false
        sentenceLifecycle.incrementAndGet()
        com.osfans.trime.data.speech.SpeechPlayback.stop()
        Timber.d("onFinishInputView: finishingInput=$finishingInput")
        decorLocationUpdated = false
        inputView?.deactivateCloudTranslation()
        inputDeviceManager.onFinishInputView()
        currentInputConnection?.apply {
            finishComposingText()
            monitorCursorAnchor(false)
        }
        composingText = ""
        postRimeJob {
            clearComposition()
        }
        InputFeedbackManager.finishInput()
    }

    fun commitText(text: String): Boolean {
        inlineTextCapture?.let { if (it.onCommit(text)) return false }
        if (inputView?.captureCloudTranslationText(text) == true) return false
        return commitTextDirect(text)
    }

    /**
     * 上屏「补全型」联想词：先删掉刚上屏的前缀，再写入完整词。
     *
     * 中文联想是追加（`天` + `气`），英文补全必须是替换（`git` → `GitHub`）。
     * 只在光标前的内容确实等于 [prefix] 时才删除，避免用户中途移动光标后
     * 误删无关文本；删不掉就退化成追加，宁可多两个字也不能丢内容。
     */
    fun commitAssociationCompletion(prefix: String, text: String): Boolean {
        val ic = currentInputConnection
        if (ic != null && prefix.isNotEmpty() && text.isNotEmpty()) {
            val before =
                runCatching { ic.getTextBeforeCursor(prefix.length, 0)?.toString() }
                    .getOrNull()
            if (before != null && before.equals(prefix, ignoreCase = true)) {
                runCatching { ic.deleteSurroundingText(before.length, 0) }
            }
        }
        return commitText(text)
    }

    internal fun commitTextDirect(text: String): Boolean {
        val ic = currentInputConnection ?: return false

        // when composing text equals commit content, finish composing text as-is
        val committed = if (composingText.isNotEmpty() && composingText == text) {
            ic.finishComposingText()
        } else {
            ic.commitText(text, 1)
        }
        if (!committed) return false
        lastCommittedText = text
        composingText = ""
        // 自动联想的词序统计挂在这里：这是**所有**上屏路径的唯一收口
        // （候选上屏、手动译文上屏、联想条自己上屏都走它），比在按键回调里记更全。
        currentInputEditorInfo?.let {
            if (InputFootprintPolicy.canRecord(it.inputType, it.imeOptions)) {
                AssociationStore.onCommit(text)
            }
            // 打字量统计（首页「今日字数」）挂同一个收口。
            // 与上面的「遇见词」不同：这条不要求命中译词，纯字数，所以
            // 用户打了一天没查到的字也算得上。密码框照旧不记。
            if (shouldCountTyping(it.inputType, it.imeOptions)) {
                lifecycleScope.launch(Dispatchers.IO) { TypingStatsStore.record(text) }
            }
        }
        InputFeedbackManager.textCommitSpeak(text)
        return true
    }

    /**
     * Constructs a meta state integer flag which can be used for setting the `metaState` field when sending a KeyEvent
     * to the input connection. If this method is called without a meta modifier set to true, the default value `0` is
     * returned.
     *
     * @param ctrl Set to true to enable the CTRL meta modifier. Defaults to false.
     * @param alt Set to true to enable the ALT meta modifier. Defaults to false.
     * @param shift Set to true to enable the SHIFT meta modifier. Defaults to false.
     *
     * @return An integer containing all meta flags passed and formatted for use in a [KeyEvent].
     */
    fun meta(
        alt: Boolean = false,
        ctrl: Boolean = false,
        shift: Boolean = false,
        meta: Boolean = false,
        sym: Boolean = false,
    ): Int {
        var metaState = 0
        if (alt) metaState = KeyEvent.META_ALT_ON or KeyEvent.META_ALT_LEFT_ON
        if (ctrl) metaState = metaState or KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        if (shift) metaState = metaState or KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        if (meta) metaState = metaState or KeyEvent.META_META_ON or KeyEvent.META_META_LEFT_ON
        if (sym) metaState = metaState or KeyEvent.META_SYM_ON
        return metaState
    }

    private fun sendDownKeyEvent(
        eventTime: Long,
        keyEventCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        return ic.sendKeyEvent(
            KeyEvent(
                eventTime,
                eventTime,
                KeyEvent.ACTION_DOWN,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    private fun sendUpKeyEvent(
        eventTime: Long,
        keyEventCode: Int,
        metaState: Int = 0,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        return ic.sendKeyEvent(
            KeyEvent(
                eventTime,
                SystemClock.uptimeMillis(),
                KeyEvent.ACTION_UP,
                keyEventCode,
                0,
                metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_KEEP_TOUCH_MODE,
                InputDevice.SOURCE_KEYBOARD,
            ),
        )
    }

    /**
     * Same as [InputMethodService.sendDownUpKeyEvents] but also allows to set meta state.
     *
     * @param keyEventCode The key code to send, use a key code defined in Android's [KeyEvent].
     * @param metaState Flags indicating which meta keys are currently pressed.
     *
     * @return True on success, false if an error occurred or the input connection is invalid.
     */
    fun sendDownUpKeyEvent(
        keyEventCode: Int,
        metaState: Int = meta(),
    ): Boolean {
        val eventTime = SystemClock.uptimeMillis()
        var success = true
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            success = sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT) && success
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            success = sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT) && success
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            success = sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT) && success
        }
        if (metaState and KeyEvent.META_META_ON != 0) {
            success = sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_META_LEFT) && success
        }
        if (metaState and KeyEvent.META_SYM_ON != 0) {
            success = sendDownKeyEvent(eventTime, KeyEvent.KEYCODE_SYM) && success
        }
        success = sendDownKeyEvent(eventTime, keyEventCode, metaState) && success
        success = sendUpKeyEvent(eventTime, keyEventCode, metaState) && success
        if (metaState and KeyEvent.META_SYM_ON != 0) {
            success = sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SYM) && success
        }
        if (metaState and KeyEvent.META_META_ON != 0) {
            success = sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_META_LEFT) && success
        }
        if (metaState and KeyEvent.META_SHIFT_ON != 0) {
            success = sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_SHIFT_LEFT) && success
        }
        if (metaState and KeyEvent.META_CTRL_ON != 0) {
            success = sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_CTRL_LEFT) && success
        }
        if (metaState and KeyEvent.META_ALT_ON != 0) {
            success = sendUpKeyEvent(eventTime, KeyEvent.KEYCODE_ALT_LEFT) && success
        }
        return success
    }

    private fun forwardKeyEvent(event: KeyEvent): Boolean {
        val keyVal = KeyValue.fromKeyEvent(event)
        if (keyVal.value != RimeKeyMapping.RimeKey_VoidSymbol) {
            val modifiers = KeyModifiers.fromKeyEvent(event)
            postRimeKey {
                processKeyDeferred(keyVal, modifiers, isVirtual = false)
            }
            return true
        }
        return false
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        if (inputDeviceManager.evaluateOnKeyDown(event, this)) {
            decorLocationUpdated = false
            forceShowSelf()
        }
        return forwardKeyEvent(event) || super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean = forwardKeyEvent(event) || super.onKeyUp(keyCode, event)

    // Added in API level 14, deprecated in 29
    // it's needed because editors still use it even on API 36
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onViewClicked(focusChanged: Boolean) {
        super.onViewClicked(focusChanged)
        inputDeviceManager.evaluateOnViewClicked(this)
    }

    @RequiresApi(34)
    override fun onUpdateEditorToolType(toolType: Int) {
        super.onUpdateEditorToolType(toolType)
        inputDeviceManager.evaluateOnUpdateEditorToolType(toolType, this)
    }

    fun switchToPrevIme() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToPreviousInputMethod()
            } else {
                @Suppress("DEPRECATION")
                inputMethodManager.switchToLastInputMethod(window.window!!.attributes.token)
            }
        } catch (e: Exception) {
            Timber.e(e, "Unable to switch to the previous IME.")
            inputMethodManager.showInputMethodPicker()
        }
    }

    fun switchToNextIme() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToNextInputMethod(false)
            } else {
                @Suppress("DEPRECATION")
                inputMethodManager.switchToNextInputMethod(window.window!!.attributes.token, false)
            }
        } catch (e: Exception) {
            Timber.e(e, "Unable to switch to the next IME.")
            inputMethodManager.showInputMethodPicker()
        }
    }

    fun shareText(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val ic = currentInputConnection ?: return false
            val cs = ic.getSelectedText(0)
            if (cs == null) ic.performContextMenuAction(android.R.id.selectAll)
            return ic.performContextMenuAction(android.R.id.shareText)
        }
        return false
    }

    /** 編輯操作 */
    fun hookKeyboard(
        code: Int,
        mask: Int,
    ): Boolean {
        val ic = currentInputConnection ?: return false
        // 没按下 Ctrl 键
        if (mask != KeyEvent.META_CTRL_ON) {
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (prefs.keyboard.hookCtrlZY.getValue()) {
                when (code) {
                    KeyEvent.KEYCODE_Y -> return ic.performContextMenuAction(android.R.id.redo)
                    KeyEvent.KEYCODE_Z -> return ic.performContextMenuAction(android.R.id.undo)
                }
            }
        }

        when (code) {
            KeyEvent.KEYCODE_A -> {
                // 全选
                return if (prefs.keyboard.hookCtrlA.getValue()) {
                    ic.performContextMenuAction(android.R.id.selectAll)
                } else {
                    false
                }
            }

            KeyEvent.KEYCODE_X -> {
                // 剪切
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        if (et.selectionStart != et.selectionEnd) return ic.performContextMenuAction(android.R.id.cut)
                    }
                }
                Timber.w("hookKeyboard cut fail")
                return false
            }

            KeyEvent.KEYCODE_C -> {
                // 复制
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null) {
                        if (et.selectionStart != et.selectionEnd) {
                            ic.performContextMenuAction(android.R.id.copy).also { result ->
                                if (result) {
                                    clearTextSelection()
                                }
                                return result
                            }
                        }
                    }
                }
                Timber.w("hookKeyboard copy fail")
                return false
            }

            KeyEvent.KEYCODE_V -> {
                // 粘贴
                if (prefs.keyboard.hookCtrlCV.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et == null) {
                        Timber.d("hookKeyboard paste, et == null, try commitText")
                        val clipboardText = clipboardManager.primaryClip?.getItemAt(0)?.coerceToText(this)
                        if (ic.commitText(clipboardText, 1)) {
                            return true
                        }
                    } else if (ic.performContextMenuAction(android.R.id.paste)) {
                        return true
                    }
                    Timber.w("hookKeyboard paste fail")
                }
                return false
            }

            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (prefs.keyboard.hookCtrlLR.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null && et.startOffset >= 0) {
                        val localOffset = et.text?.findSectionFrom(et.selectionEnd) ?: return false
                        if (localOffset < 0) return false
                        val moveTo = et.startOffset + localOffset
                        return ic.setSelection(moveTo, moveTo)
                    }
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT ->
                if (prefs.keyboard.hookCtrlLR.getValue()) {
                    val etr = ExtractedTextRequest()
                    etr.token = 0
                    val et = ic.getExtractedText(etr, 0)
                    if (et != null && et.startOffset >= 0) {
                        val localOffset = et.text?.findSectionFrom(et.selectionStart, true) ?: return false
                        if (localOffset < 0) return false
                        val moveTo = et.startOffset + localOffset
                        return ic.setSelection(moveTo, moveTo)
                    }
                }
        }
        return false
    }

    fun clearTextSelection() {
        val ic = currentInputConnection ?: return
        val etr = ExtractedTextRequest().apply { token = 0 }
        val et = ic.getExtractedText(etr, 0)
        et?.let {
            if (it.selectionStart != it.selectionEnd && it.selectionEnd >= 0 && it.startOffset >= 0) {
                val moveTo = it.startOffset + it.selectionEnd
                ic.setSelection(moveTo, moveTo)
            }
        }
    }

    internal fun updateComposingText(text: String) {
        inlineTextCapture?.let { if (it.onComposing(text)) return }
        val ic = currentInputConnection ?: return
        if (composingText.isEmpty() && text.isEmpty()) return
        ic.beginBatchEdit()
        try {
            // The editor replaces its composing region or selection itself. Deleting around
            // the selection first would remove an unrelated character (or half an emoji).
            if (ic.setComposingText(text, 1)) {
                composingText = text
                if (text.isEmpty()) ic.finishComposingText()
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    fun getActiveText(type: Int): String {
        val rimeComposition = rime.run { compositionCached }
        return resolveActiveText(
            type = type,
            preedit = rimeComposition.preedit.orEmpty(),
            commitPreview = rimeComposition.commitTextPreview,
            lastCommitted = lastCommittedText,
            readSelection = { currentInputConnection?.getSelectedText(0)?.toString() },
            readBeforeCursor = { getTextAroundCursor(before = true) },
            readAfterCursor = { getTextAroundCursor(before = false) },
        )
    }

    private fun getTextAroundCursor(
        initialStep: Int = 1024,
        before: Boolean,
    ): String? {
        val ic = currentInputConnection ?: return null
        var step = initialStep
        while (true) {
            val text = (if (before) ic.getTextBeforeCursor(step, 0) else ic.getTextAfterCursor(step, 0)) ?: return ""
            if (text.length < step) return text.toString()
            step *= 2
        }
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    private var showingDialog: Dialog? = null

    private var inlineTextCapture: InlineTextCapture? = null

    /**
     * 见 [InlineTextCapture]：输入法自己窗口里的输入框（分类名对话框等）拿不到输入连接，
     * 键盘敲出的字会落到目标应用。对话框打开期间由这里接管文本。
     */
    internal fun beginInlineTextCapture(capture: InlineTextCapture) {
        inlineTextCapture = capture
    }

    internal fun endInlineTextCapture(capture: InlineTextCapture) {
        if (inlineTextCapture === capture) inlineTextCapture = null
    }

    val hasInlineTextCapture: Boolean get() = inlineTextCapture != null

    internal fun deleteInlineText(): Boolean = inlineTextCapture?.onDelete() ?: false

    /**
     * @param keyboardTouchable 对话框是否允许键盘接收触摸。分类名对话框需要：
     * 文本由输入法自己接管（见 [InlineTextCapture]），用户得能敲键盘；
     * 默认的模态窗口会把对话框外的触摸全部吃掉，一点键盘对话框就关。
     */
    fun showDialog(
        dialog: Dialog,
        keyboardTouchable: Boolean = false,
        onDismiss: (() -> Unit)? = null,
    ) {
        showingDialog?.dismiss()
        dialog.window?.also {
            it.attributes.apply {
                token = decorView.windowToken
                type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG
            }
            if (keyboardTouchable) {
                // 键盘必须能收到触摸，而且不能变暗（用户要在对话框开着时看着键盘打字）。
                // FLAG_NOT_FOCUSABLE 是关键：对话框一旦拿到焦点，系统会认为当前焦点窗口
                // 不再需要输入法，随即把整个键盘收起来（在自家 App 的试用键盘里必现）。
                // 文本本来就走 InlineTextCapture，不需要焦点。
                it.addFlags(
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                )
            } else {
                it.addFlags(
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                )
                it.setDimAmount(styledFloat(android.R.attr.backgroundDimAmount))
            }
        }
        if (keyboardTouchable) {
            // 点键盘对对话框来说是「窗口外触摸」，默认会把对话框关掉；
            // 而对话框一关，输入法就不再接管文本，字又落回目标应用。
            dialog.setCanceledOnTouchOutside(false)
        }
        dialog.setOnDismissListener {
            showingDialog = null
            onDismiss?.invoke()
        }
        dialog.show()
        showingDialog = dialog
    }

    private companion object {
        val nextInputSessionId = AtomicLong(0)
    }
}
