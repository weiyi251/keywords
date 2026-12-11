/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords

import android.content.ClipData
import android.content.Context
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateProvider
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.translation.CloudTranslationPrivacyPolicy
import com.osfans.trime.data.translation.CloudTranslationRequest
import com.osfans.trime.data.translation.CloudTranslationResult
import com.osfans.trime.data.translation.CloudTranslationRuntime
import com.osfans.trime.data.translation.ConfiguredCandidateTranslationRepository
import com.osfans.trime.data.translation.TRANSLATION_SENTENCE_MAX_CODE_POINTS
import com.osfans.trime.data.translation.TranslationPurpose
import com.osfans.trime.data.translation.cloudTranslationFailureHintRes
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.util.roundedRippleDrawable
import com.osfans.trime.util.toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.systemservices.clipboardManager
import java.util.concurrent.CopyOnWriteArraySet

internal const val KEYWORDS_TRANSLATION_ACTION = "keywords_translation"
internal const val KEYWORDS_TRANSLATION_DEBOUNCE_MS = 800L
internal const val KEYWORDS_TRANSLATION_BAR_HEIGHT_DP = 48

/**
 * 中文词上限：「查看释义」是单词语义（音标/词性/例句），长句进去没有意义；
 * 3 字上限同时也排掉了整句翻译。
 */
internal const val KEYWORDS_TRANSLATION_WORD_MAX_CODE_POINTS = 3

/**
 * 英文词上限（字母数）：详情页按单词工作，`internationalization` 这种 20 字母的词也该能进。
 * 2026-10-26 用户报「英译汉还是无法进入详情页」的**直接原因**就是这里缺一档：
 * 旧规则拿中文的 3 码点去卡英文源文，`hello`（5 码点）被判不是短词，
 * 于是长按菜单里「查看释义」一直是灰的、`openMeaning()` 也提前返回。
 */
internal const val KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_LETTERS = 32

/** 英文单词/短语的最大词数：`give up` 这类双词条也算单词；再多就是句子，进详情页没有意义。 */
internal const val KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_TOKENS = 4

/** 是不是一个中文词：含汉字、无控制字符、码点数不超过 [KEYWORDS_TRANSLATION_WORD_MAX_CODE_POINTS]。 */
internal fun isSingleChineseWord(text: String): Boolean = text.isNotBlank() &&
    text.none { it.isISOControl() } &&
    text.any { it in '\u4E00'..'\u9FFF' } &&
    text.codePointCount(0, text.length) <= KEYWORDS_TRANSLATION_WORD_MAX_CODE_POINTS

/**
 * 是不是一个英文词：只由字母（可带撇号/连字符）与分隔空格构成、至少一个字母、
 * 不超过 [KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_LETTERS] 个字母与
 * [KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_TOKENS] 个词。形态与词本的
 * `ENGLISH_MEANING` 对齐，但字母数放宽，避免长词被挡在详情页外。
 */
internal fun isSingleEnglishWord(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return false
    var letters = 0
    var tokens = 0
    var inToken = false
    for (ch in trimmed) {
        when {
            ch in 'a'..'z' || ch in 'A'..'Z' -> {
                letters++
                if (!inToken) {
                    tokens++
                    inToken = true
                }
            }
            ch == '\'' || ch == '’' || ch == '-' -> Unit
            ch == ' ' -> inToken = false
            else -> return false
        }
    }
    return letters > 0 &&
        letters <= KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_LETTERS &&
        tokens <= KEYWORDS_TRANSLATION_ENGLISH_WORD_MAX_TOKENS
}

/**
 * 原文是不是值得进单词详情页的「短词」：中文按码点判、英文按字母数判。
 *
 * 判据与 [translationSourceLanguage] 用同一个汉字探针，保证「方向判定」与
 * 「长度判定」永远说同一件事——两处用不同判据正是 2026-10-26 那个 bug 的形态。
 */
internal fun isShortTranslatableWord(text: String): Boolean = if (text.any { it in '\u4E00'..'\u9FFF' }) {
    isSingleChineseWord(text)
} else {
    isSingleEnglishWord(text)
}

/**
 * 翻译状态到详情页词对的归一：**始终**是「中文词当词条 + 英文词当释义」。
 *
 * 这是「英译汉和汉译英的同一个词要进同一个界面」的落点：详情页、词本、例句词典
 * 全都按「中文词条 + 英文释义」这一套工作，所以两个方向进来前必须先摆正语义，
 * 而不是各传各的。两个方向由同一支纯函数换算，输出必然一致。
 */
internal data class MeaningEntryQuery(
    /** 详情页词条（中文）。 */
    val chinese: String,
    /** 详情页释义（英文），两个方向都以用户看到的译文为准。 */
    val english: String,
    /** 原文是不是中文（只影响来源标签与词典补充音标词性的取值）。 */
    val sourceIsChinese: Boolean,
)

/**
 * 把当前翻译状态换算成详情页词对；任何一边不是「词」就返回 null（菜单据此置灰，
 * [openMeaning] 据此提前返回，两处共用同一支判据，不会再出现
 * 「菜单看着能点、点下去没反应」或反过来的错配）。
 *
 * 英文侧先剥词性前缀（`int. hello` → `hello`）：本地双语词典的 value 带词性，
 * 云端结果不带，两条来源都要能进详情页。
 */
internal fun meaningEntryQuery(state: KeyWordsTranslationState): MeaningEntryQuery? {
    if (state.status != KeyWordsTranslationStatus.READY) return null
    val translation = state.translation.orEmpty().trim()
    if (translation.isEmpty()) return null
    val sourceIsChinese = state.sourceLanguage == "zh"
    val source = com.osfans.trime.data.translation.stripTranslationPos(state.draft).trim()
    val target = com.osfans.trime.data.translation.stripTranslationPos(translation).trim()
    val chinese = if (sourceIsChinese) source else target
    val english = if (sourceIsChinese) target else source
    if (!isSingleChineseWord(chinese) || !isSingleEnglishWord(english)) return null
    return MeaningEntryQuery(chinese = chinese, english = english, sourceIsChinese = sourceIsChinese)
}

/** 一次最多读这么多个 Java char 的光标前文本：句子上限是 200 码点（最多 400 char），留些余量。 */
internal const val TRANSLATION_SOURCE_SCAN_CHARS = 512

internal fun handlesTranslationDraftKey(active: Boolean, composing: Boolean, keyCode: Int): Boolean = active &&
    when (keyCode) {
        KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_ENTER -> !composing
        KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> true
        else -> false
    }

internal enum class KeyWordsTranslationStatus {
    IDLE,
    WAITING,
    TRANSLATING,
    READY,
    FAILED,
}

internal data class KeyWordsTranslationState(
    val active: Boolean = false,
    val draft: String = "",
    val translation: String? = null,
    val status: KeyWordsTranslationStatus = KeyWordsTranslationStatus.IDLE,
    val failure: CloudTranslationResult.Failure.Kind? = null,
    val sourceLanguage: String = "zh",
    val targetLanguage: String = "en",
)

internal fun translationPreviewText(state: KeyWordsTranslationState): String = if (state.status == KeyWordsTranslationStatus.READY) {
    state.translation.orEmpty()
} else {
    state.draft.ifEmpty { "${translationLanguageDisplayName(state.sourceLanguage)} → ${translationLanguageDisplayName(state.targetLanguage)}" }
}

/** 语言的展示名：占位提示用，跟旧版「Chinese → English」的写法保持一致。 */
internal fun translationLanguageDisplayName(code: String): String = if (code == "en") "English" else "Chinese"

/** 含汉字就当中文，否则当英文；工具栏翻译只做中英互译，方向由内容决定，栏上还能手动翻转。 */
internal fun translationSourceLanguage(text: String): String = if (text.any { it in '\u4E00'..'\u9FFF' }) "zh" else "en"

internal fun translationTargetLanguage(sourceLanguage: String): String = if (sourceLanguage == "zh") "en" else "zh"

/** 方向按钮上的短标签：不随界面语言走，中文单字加箭头在两种界面下都读得懂。 */
internal fun translationDirectionLabel(sourceLanguage: String): String = if (sourceLanguage == "zh") "中→EN" else "EN→中"

/** 原文只保留最后 [maximumCodePoints] 个码点并去掉首尾空白：替换时光标前删掉的字符数就是返回值的 length。 */
internal fun trimTranslationSource(
    raw: String,
    maximumCodePoints: Int = TRANSLATION_SENTENCE_MAX_CODE_POINTS,
): String {
    if (raw.isBlank()) return ""
    val count = raw.codePointCount(0, raw.length)
    if (count <= maximumCodePoints) return raw.trim()
    return raw.substring(raw.offsetByCodePoints(raw.length, -maximumCodePoints)).trim()
}

internal fun interface KeyWordsTranslationStateListener {
    fun onStateChanged(state: KeyWordsTranslationState)
}

internal fun appendTranslationDraft(
    current: String,
    addition: String,
    maximumCodePoints: Int = TRANSLATION_SENTENCE_MAX_CODE_POINTS,
): String? = (current + addition).takeIf {
    it.codePointCount(0, it.length) <= maximumCodePoints
}

internal fun removeLastTranslationCodePoint(value: String): String {
    if (value.isEmpty()) return value
    return value.substring(0, value.offsetByCodePoints(value.length, -1))
}

internal class TranslationRequestGeneration {
    private var value = 0L

    fun next(): Long = ++value

    fun invalidate() {
        value += 1
    }

    fun isCurrent(candidate: Long): Boolean = candidate == value
}

internal class KeyWordsTranslationController : InputBroadcastReceiver {
    private val di = InputDependencyManager.getInstance().di
    private val service: TrimeInputMethodService by di.instance()
    private val listeners = CopyOnWriteArraySet<KeyWordsTranslationStateListener>()
    private var requestJob: Job? = null
    private val generation = TranslationRequestGeneration()
    private var editorAllowsCloud = false

    @Keep
    private val configurationListener = PreferenceDelegateProvider.OnChangeListener { deactivate() }

    fun start() {
        AppPrefs.defaultInstance().cloudTranslation.registerOnChangeListener(configurationListener)
    }

    var state = KeyWordsTranslationState()
        private set

    val isActive: Boolean
        get() = state.active

    fun addListener(listener: KeyWordsTranslationStateListener) {
        listeners += listener
        listener.onStateChanged(state)
    }

    fun removeListener(listener: KeyWordsTranslationStateListener) {
        listeners -= listener
    }

    override fun onStartInput(info: EditorInfo) {
        editorAllowsCloud = CloudTranslationPrivacyPolicy.allows(info)
        deactivate()
    }

    override fun onRimeKeyInput() {
        if (!state.active) return
        // Invalidate as soon as composition changes, not only after the next Chinese commit.
        cancelRequest()
        publish(state.copy(translation = null, status = KeyWordsTranslationStatus.IDLE, failure = null))
    }

    fun activate(): CloudTranslationResult.Failure? {
        if (!editorAllowsCloud) {
            return CloudTranslationResult.Failure(CloudTranslationResult.Failure.Kind.INVALID_REQUEST)
        }
        CloudTranslationRuntime.manager.status()?.let { return it }
        val source = readSourceText()
        val sourceLanguage = translationSourceLanguage(source)
        publish(
            KeyWordsTranslationState(
                active = true,
                draft = source,
                sourceLanguage = sourceLanguage,
                targetLanguage = translationTargetLanguage(sourceLanguage),
                status = KeyWordsTranslationStatus.IDLE,
                failure = null,
            ),
        )
        if (source.isNotBlank()) translateNow()
        return null
    }

    fun switchDirection() {
        if (!state.active) return
        publish(
            state.copy(
                sourceLanguage = state.targetLanguage,
                targetLanguage = state.sourceLanguage,
                translation = null,
                status = KeyWordsTranslationStatus.IDLE,
                failure = null,
            ),
        )
        translateNow()
    }

    fun captureCommittedText(text: String): Boolean {
        if (!state.active || text.isEmpty()) return false
        val next = appendTranslationDraft(state.draft, text)
        if (next == null) {
            service.toast(R.string.keywords_translation_draft_limit)
            return true
        }
        updateDraft(next)
        return true
    }

    fun deleteLastCodePoint(): Boolean {
        if (!state.active) return false
        if (state.draft.isEmpty()) return true
        updateDraft(removeLastTranslationCodePoint(state.draft))
        return true
    }

    fun translateNow(): Boolean {
        if (!state.active || state.draft.isBlank()) return state.active
        scheduleTranslation(delayMillis = 0)
        return true
    }

    fun clear() {
        if (!state.active) return
        cancelRequest()
        publish(
            KeyWordsTranslationState(
                active = true,
                sourceLanguage = state.sourceLanguage,
                targetLanguage = state.targetLanguage,
            ),
        )
    }

    fun commitSource() {
        val current = state
        if (current.draft.isNotEmpty() && service.commitTextDirect(current.draft)) {
            current.translation?.let { saveSentence(current.draft, it, false) }
        }
        deactivate()
    }

    fun commitTranslation() {
        val current = state
        val translation = current.translation?.takeIf { current.status == KeyWordsTranslationStatus.READY && it.isNotEmpty() } ?: return
        if (replaceInEditor(current.draft, translation)) saveSentence(current.draft, translation, false)
        deactivate()
    }

    private fun saveSentence(source: String, translation: String, favorite: Boolean) {
        // 译文词对固定按「中文, 英文」入库；来源可能是英文原文，按当前方向排好再存。
        if (state.sourceLanguage == "zh") {
            service.saveSentence(source, translation, favorite)
        } else {
            service.saveSentence(translation, source, favorite)
        }
    }

    /** 用译文替换原文：有选区时编辑器自己会用 commitText 覆盖选区，否则确认光标前就是原文再删。 */
    private fun replaceInEditor(source: String, translation: String): Boolean {
        val ic = service.currentInputConnection ?: return false
        ic.beginBatchEdit()
        return try {
            if (source.isNotEmpty() && ic.getSelectedText(0).isNullOrEmpty()) {
                val before = ic.getTextBeforeCursor(source.length, 0)?.toString().orEmpty()
                if (before.endsWith(source)) ic.deleteSurroundingText(source.length, 0)
            }
            service.commitTextDirect(translation)
        } finally {
            ic.endBatchEdit()
        }
    }

    /** 待译原文：有选区用选区，否则取光标前的文本，截到句子上限。 */
    private fun readSourceText(): String {
        val ic = service.currentInputConnection ?: return ""
        val selected = ic.getSelectedText(0)?.toString().orEmpty()
        val raw = if (selected.isNotBlank()) {
            selected
        } else {
            ic.getTextBeforeCursor(TRANSLATION_SOURCE_SCAN_CHARS, 0)?.toString().orEmpty()
        }
        return trimTranslationSource(raw)
    }

    fun saveSentence() {
        val current = state
        current.translation?.takeIf { current.status == KeyWordsTranslationStatus.READY }?.let {
            saveSentence(current.draft, it, true)
        }
    }

    /**
     * 打开单词详情页（长按菜单「查看释义」）。
     *
     * 2026-10-26 用户两次报障的合并修法：
     * ①「英译汉还是无法进入详情页」——旧代码拿中文的 3 码点上限去卡英文原文，
     *   `hello` 等长于 3 字母的词全被判成「不是短词」，菜单置灰 + 提前 return；
     * 现在判据按语言分支（[meaningEntryQuery]），中文按码点、英文按字母数。
     * ②「英译汉和汉译英的同一个词要同一个界面」——两个方向**都归一到
     *   「中文词条 + 英文释义」**再送详情页（[MeaningEntryQuery]），
     *   因此 `hello ↔ 你好` 无论从哪个方向进来，落地页的词条与释义完全一致。
     *
     * 词典（offline/cloud）只对中文键有效：中→英时补音标/词性；
     * 英→中时译文就是中文词条，本地双语词典查得到，同样补音标/词性。
     */
    fun openMeaning() {
        val query = meaningEntryQuery(state) ?: return
        val entry = runCatching { ConfiguredCandidateTranslationRepository.lookup(query.chinese) }.getOrNull()
        val parts = entry?.translation?.let { com.osfans.trime.data.translation.splitTranslationPos(it) }
        // 释义以用户看到的译词为准；词典只用来补音标与词性（它给的是同向的另一条说法）。
        val meaning = query.english
        val phonetic = entry?.phonetic
        val pos = parts?.pos
        com.osfans.trime.ui.main.footprints.WordLearningActivity.openMeaning(
            service,
            query.chinese,
            meaning,
            phonetic,
            if (entry != null) "offline" else "cloud",
            pos,
        )
        // 详情页盖在目标应用上，翻译条先收起来，回来时不残留旧草稿
        deactivate()
    }

    fun copyTranslation() {
        val translation = state.translation?.takeIf(String::isNotEmpty) ?: return
        clipboardManager.setPrimaryClip(ClipData.newPlainText(service.getString(R.string.keywords_translation_title), translation))
        service.toast(R.string.keywords_translation_copied)
    }

    fun deactivate() {
        cancelRequest()
        if (state != KeyWordsTranslationState()) publish(KeyWordsTranslationState())
    }

    fun closeFromUser() {
        deactivate()
        service.postRimeJob { clearComposition() }
    }

    fun stop() {
        AppPrefs.defaultInstance().cloudTranslation.unregisterOnChangeListener(configurationListener)
        deactivate()
        listeners.clear()
    }

    private fun updateDraft(draft: String) {
        cancelRequest()
        if (draft.isBlank()) {
            // 草稿清空时保留用户选定的方向，只复位其余状态。
            publish(
                KeyWordsTranslationState(
                    active = true,
                    sourceLanguage = state.sourceLanguage,
                    targetLanguage = state.targetLanguage,
                ),
            )
            return
        }
        publish(
            state.copy(
                draft = draft,
                status = KeyWordsTranslationStatus.WAITING,
                translation = null,
                failure = null,
            ),
        )
        scheduleTranslation(KEYWORDS_TRANSLATION_DEBOUNCE_MS)
    }

    private fun scheduleTranslation(delayMillis: Long) {
        requestJob?.cancel()
        val requestGeneration = generation.next()
        val draft = state.draft
        requestJob = service.lifecycleScope.launch {
            delay(delayMillis)
            if (!generation.isCurrent(requestGeneration) || draft != state.draft) return@launch
            publish(state.copy(status = KeyWordsTranslationStatus.TRANSLATING, translation = null, failure = null))
            val result = CloudTranslationRuntime.manager.translate(
                CloudTranslationRequest(
                    texts = listOf(draft),
                    purpose = TranslationPurpose.SENTENCE,
                    sourceLanguage = state.sourceLanguage,
                    targetLanguage = state.targetLanguage,
                ),
            )
            if (!generation.isCurrent(requestGeneration) || draft != state.draft) return@launch
            when (result) {
                is CloudTranslationResult.Success -> publish(
                    state.copy(
                        translation = result.translations.singleOrNull(),
                        status = KeyWordsTranslationStatus.READY,
                        failure = null,
                    ),
                )
                is CloudTranslationResult.Failure -> publish(
                    state.copy(
                        translation = null,
                        status = KeyWordsTranslationStatus.FAILED,
                        failure = result.kind,
                    ),
                )
            }
            requestJob = null
        }
    }

    private fun cancelRequest() {
        generation.invalidate()
        requestJob?.cancel()
        requestJob = null
    }

    private fun publish(newState: KeyWordsTranslationState) {
        state = newState
        listeners.forEach { it.onStateChanged(newState) }
    }
}

internal class KeyWordsTranslationWindow(
    private val context: Context,
    private val controller: KeyWordsTranslationController,
) {
    private var speech = com.osfans.trime.ui.main.footprints.WordSpeech(context)
    private var speakingText: String? = null
    private var recreateSpeech = false
    private var speechIcon = createSpeechIcon()
    private val preview = TextView(context).apply {
        setSingleLine(true)
        gravity = Gravity.CENTER_VERTICAL
        textSize = 16f
        setTextColor(ColorManager.getColor("candidate_text_color"))
        setPadding(context.dp(12), 0, context.dp(12), 0)
        setOnLongClickListener {
            showMoreMenu(it)
            true
        }
    }
    private val previewScroller = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = false
        addView(preview, android.widget.FrameLayout.LayoutParams(-2, -1))
    }

    /**
     * 方向指示：只读标签，样式跟键盘同色，不再用系统 Button 的方块底。
     * 中文→英文 / 英文→中文这个信息留在这里，译文本身在预览里。
     */
    private val directionAction = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 13f
        setTextColor(ColorManager.getColor("candidate_text_color"))
        background = actionRipple()
        setOnClickListener { controller.switchDirection() }
    }
    private val copyAction = actionButton(R.drawable.ic_baseline_content_copy_24, R.string.keywords_translation_copy) {
        controller.copyTranslation()
    }
    private val primaryAction = actionButton(R.drawable.ic_baseline_check_circle_24, R.string.keywords_translation_replace) {
        when (controller.state.status) {
            KeyWordsTranslationStatus.READY -> controller.commitTranslation()
            KeyWordsTranslationStatus.FAILED -> {
                context.toast(failureMessage(controller.state.failure))
                controller.translateNow()
            }
            else -> Unit
        }
    }
    private val closeAction = actionButton(R.drawable.ic_outline_cancel_24, R.string.keywords_translation_close) {
        controller.closeFromUser()
    }

    private val listener = KeyWordsTranslationStateListener(::render)

    val root = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(4), 0, context.dp(4), 0)
        addView(speechIcon, LinearLayout.LayoutParams(context.dp(48), -1))
        addView(directionAction, LinearLayout.LayoutParams(context.dp(48), -1))
        addView(previewScroller, LinearLayout.LayoutParams(0, -1, 1f))
        addView(copyAction, LinearLayout.LayoutParams(context.dp(48), -1))
        addView(primaryAction, LinearLayout.LayoutParams(context.dp(48), -1))
        addView(closeAction, LinearLayout.LayoutParams(context.dp(48), -1))
        addOnAttachStateChangeListener(
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view: View) {
                    if (recreateSpeech) {
                        speech = com.osfans.trime.ui.main.footprints.WordSpeech(context)
                        (view as LinearLayout).removeView(speechIcon)
                        speechIcon = createSpeechIcon()
                        view.addView(speechIcon, 0, LinearLayout.LayoutParams(context.dp(48), -1))
                        recreateSpeech = false
                    }
                    controller.addListener(listener)
                }

                override fun onViewDetachedFromWindow(view: View) {
                    speech.close()
                    recreateSpeech = true
                    controller.removeListener(listener)
                }
            },
        )
    }

    /**
     * 翻译条右侧的图标键：跟键盘一样用 ImageButton + theme 色的圆角涟漪，
     * 不用系统 Button 的文字标签，免得一条中文栏里冒出 Copy/Replace/Close。
     * 文案仍然保留在 contentDescription 里，读屏和长按提示还能拿到。
     */
    private fun actionButton(icon: Int, label: Int, action: () -> Unit): ImageButton = ImageButton(context).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(iconColor)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
        background = actionRipple()
        contentDescription = context.getString(label)
        setOnClickListener { action() }
    }

    private fun createSpeechIcon(): ImageButton = speech.icon {
        controller.state.translation.takeIf { controller.state.status == KeyWordsTranslationStatus.READY }
    }.apply {
        // WordSpeech 自带的音量和底色跟这一条其它键不一致，这里统一成候选栏配色
        imageTintList = ColorStateList.valueOf(iconColor)
        background = actionRipple()
    }

    private fun actionRipple() = roundedRippleDrawable(accentColor and 0x00FFFFFF or 0x22000000, context.dp(12).toFloat())

    private val iconColor get() = ColorManager.getColor("candidate_text_color")
    private val accentColor get() = ColorManager.getColor("hilited_candidate_text_color")

    private fun showMoreMenu(anchor: View) {
        val state = controller.state
        PopupMenu(context, anchor).apply {
            menu.add(0, MENU_COMMIT_SOURCE, 0, R.string.keywords_translation_commit_source).isEnabled =
                state.draft.isNotEmpty()
            // 短词翻译结果可进单词详情页（2026-10-15 用户报「手动翻译的词不能进入单词详情页面」）。
            // 判据与 openMeaning 共用 meaningEntryQuery：菜单能点 ⇔ 点下去真有详情页，
            // 不会出现「菜单置灰但逻辑能进」或「菜单能点却静默返回」的错配。
            menu.add(0, MENU_OPEN_MEANING, 1, R.string.words_detail).apply {
                isEnabled = meaningEntryQuery(state) != null
            }
            menu.add(0, MENU_SAVE_SENTENCE, 2, R.string.sentences_save).isEnabled =
                state.status == KeyWordsTranslationStatus.READY && !state.translation.isNullOrEmpty()
            menu.add(0, MENU_COPY_RESULT, 3, R.string.keywords_translation_copy_result).isEnabled =
                !state.translation.isNullOrEmpty()
            menu.add(0, MENU_CLEAR, 4, R.string.keywords_translation_clear).isEnabled = state.draft.isNotEmpty()
            menu.add(0, MENU_EXIT, 5, R.string.keywords_translation_back)
            setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    MENU_COMMIT_SOURCE -> controller.commitSource()
                    MENU_OPEN_MEANING -> controller.openMeaning()
                    MENU_SAVE_SENTENCE -> controller.saveSentence()
                    MENU_COPY_RESULT -> controller.copyTranslation()
                    MENU_CLEAR -> controller.clear()
                    MENU_EXIT -> controller.closeFromUser()
                    else -> return@setOnMenuItemClickListener false
                }
                true
            }
            show()
        }
    }

    private fun render(state: KeyWordsTranslationState) {
        directionAction.text = translationDirectionLabel(state.sourceLanguage)
        directionAction.contentDescription = context.getString(R.string.keywords_translation_switch_direction)
        directionAction.isEnabled = state.draft.isNotEmpty()
        directionAction.alpha = if (directionAction.isEnabled) 1f else 0.3f
        copyAction.isEnabled = state.status == KeyWordsTranslationStatus.READY && !state.translation.isNullOrEmpty()
        copyAction.alpha = if (copyAction.isEnabled) 1f else 0.3f
        val currentSpeech = state.translation.takeIf { state.active && state.status == KeyWordsTranslationStatus.READY }
        if (speakingText != currentSpeech) speech.stop()
        speakingText = currentSpeech
        speechIcon.isEnabled = currentSpeech != null
        speechIcon.alpha = if (currentSpeech != null) 1f else 0.3f
        val nextText = when (state.status) {
            KeyWordsTranslationStatus.FAILED -> ""
            else -> translationPreviewText(state)
        }
        if (preview.text.toString() != nextText) {
            preview.text = nextText
            previewScroller.post {
                previewScroller.fullScroll(if (state.status == KeyWordsTranslationStatus.READY) View.FOCUS_LEFT else View.FOCUS_RIGHT)
            }
        }
        when (state.status) {
            KeyWordsTranslationStatus.READY -> {
                primaryAction.setImageResource(R.drawable.ic_baseline_check_circle_24)
                primaryAction.contentDescription = context.getString(R.string.keywords_translation_replace)
                primaryAction.isEnabled = !state.translation.isNullOrEmpty()
            }
            KeyWordsTranslationStatus.FAILED -> {
                primaryAction.setImageResource(R.drawable.ic_baseline_refresh_reversed_24)
                primaryAction.contentDescription = failureMessage(state.failure)
                primaryAction.isEnabled = state.draft.isNotEmpty()
            }
            else -> {
                primaryAction.setImageResource(R.drawable.ic_baseline_check_circle_24)
                primaryAction.contentDescription = context.getString(R.string.keywords_translation_replace)
                primaryAction.isEnabled = false
            }
        }
        primaryAction.alpha = if (primaryAction.isEnabled) 1f else 0.3f
    }

    private fun failureMessage(kind: CloudTranslationResult.Failure.Kind?): String = context.getString(cloudTranslationFailureHintRes(kind))

    private companion object {
        const val MENU_COMMIT_SOURCE = 1
        const val MENU_OPEN_MEANING = 2
        const val MENU_SAVE_SENTENCE = 3
        const val MENU_COPY_RESULT = 4
        const val MENU_CLEAR = 5
        const val MENU_EXIT = 6
    }
}
