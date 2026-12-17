/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import android.content.Context
import android.graphics.Paint
import android.text.TextPaint
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.annotation.Keep
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.osfans.trime.R
import com.osfans.trime.core.CandidateProto
import com.osfans.trime.core.Candidates
import com.osfans.trime.core.CompositionProto
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.GeneralStyle
import com.osfans.trime.data.translation.CloudCandidateTranslationController
import com.osfans.trime.data.translation.CloudCandidateTranslationRepository
import com.osfans.trime.data.translation.SentenceCandidateStatus
import com.osfans.trime.data.translation.candidateSwipeCommitText
import com.osfans.trime.data.translation.cloudTranslationFailureHintRes
import com.osfans.trime.ime.bar.InputBarDelegate
import com.osfans.trime.ime.bar.UnrollButtonStateMachine
import com.osfans.trime.ime.bar.ui.CandidateUi
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.candidates.bilingual.CandidatePresentation
import com.osfans.trime.ime.candidates.bilingual.CandidateTranslationRevealController
import com.osfans.trime.ime.candidates.bilingual.CandidateTranslationRevealListener
import com.osfans.trime.ime.candidates.bilingual.CandidateTranslationRevealState
import com.osfans.trime.ime.candidates.bilingual.defaultBilingualCandidatePresenter
import com.osfans.trime.ime.candidates.bilingual.resolveCandidateTypography
import com.osfans.trime.ime.candidates.emoji.EMOJI_LOOKAHEAD_CANDIDATES
import com.osfans.trime.ime.candidates.emoji.EMOJI_MAX_PER_WORD
import com.osfans.trime.ime.keywords.association.AssociationSuggestion
import com.osfans.trime.ime.candidates.emoji.EmojiCandidateIndex
import com.osfans.trime.ime.candidates.emoji.EmojiCandidateRegistry
import com.osfans.trime.ime.candidates.emoji.buildEmojiCandidates
import com.osfans.trime.ime.candidates.emoji.isEmojiCandidateIndex
import com.osfans.trime.ime.candidates.emoji.weaveEmojiCells
import com.osfans.trime.ime.candidates.unrolled.UnrolledCandidateItem
import com.osfans.trime.ime.candidates.unrolled.toDisplayableUnrolledCandidates
import com.osfans.trime.ime.core.InputView
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.dependency.InputDependencyManager
import com.osfans.trime.ime.popup.PopupDelegate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.dsl.recyclerview.recyclerView
import kotlin.math.max
import kotlin.math.ceil
import kotlin.math.roundToInt

internal const val COMPACT_CANDIDATE_MIN_WIDTH_DP = 48

/**
 * 非高亮候选格的内容宽度上限。
 *
 * 2026-12-08 从 112dp 放宽到 200dp：用户反馈长中文词偶尔显示不全。
 * 112dp 大约只够 4 个汉字，长词一旦不是首选就被夹住；横向滚动虽能兜底，
 * 但默认停在头部、用户看不到尾部，观感就是「候选栏没跟着词变长」。
 * 200dp 能容纳常见 6~7 字短语，单行装不下时由 [fitCompactCandidateRow] 停止续格、
 * 靠左右滑动看后面的词，不会把整栏撑出屏幕。
 */
internal const val COMPACT_CANDIDATE_MAX_WIDTH_DP = 200
internal const val COMPACT_CANDIDATE_HORIZONTAL_PADDING_DP = 10

// 打字视图右侧常驻两个控件：展开箭头和「译」。量不到 RecyclerView 实宽时，
// 用屏宽减掉这一份估算这一行还能摆几个候选格。尺寸由 CandidateUi 自己声明，别再手抄数字。
private val COMPACT_CANDIDATE_TRAILING_CONTROL_WIDTH_DP =
    CandidateUi.UNROLL_BUTTON_SIZE_DP + CandidateUi.TRANSLATE_BUTTON_SIZE_DP

/** 首屏装不满时最多再拉几批候选。有上限才不会在异常宽度下无限要。 */
private const val COMPACT_FILL_MAX_ROUNDS = 4

// PopupDelegate 按 viewId 缓存气泡。候选栏只有一格会处于预选态，用候选列表自己的
// 资源 id 当这个键：aapt 分配的 id 落在 0x7f 段，不会和 generateViewId() 的按键撞。
private val CANDIDATE_SWIPE_PREVIEW_ID = R.id.candidate_view
private const val COMPACT_PRIMARY_TRANSLATION_MIN_LETTERS = 8
private const val COMPACT_PRIMARY_TRANSLATION_MAX_LETTERS = 10
private const val COMPACT_SECONDARY_TRANSLATION_MAX_LETTERS = 8
private const val COMPACT_TRANSLATION_WIDTH_SAFETY_DP = 12

/**
 * 候选字自然宽的安全余量（2026-12-12）。
 *
 * `measureText()` 返回 float，格子宽是 Int。`roundToInt()` 在 .5 以下会把宽度**舍小**，
 * 而 TextLayout 实际排字时按字形的 float 宽度进位；遇到「我希望」这种刚好卡在行尾的
 * 三字词，最后一个字的墨迹会越过格子右边缘，被 HorizontalScrollView 裁掉。
 * 每格多给 2px（约 0.67dp），肉眼不可见，但足以让末字完整落进视口。
 */
private const val CANDIDATE_TEXT_WIDTH_SAFETY_PX = 2

private val PINYIN_SYLLABLE = Regex("[a-züv]+", RegexOption.IGNORE_CASE)
private val PINYIN_SEPARATOR = Regex("[\\s']+")
private const val PREEDIT_CARET = '\u2038'
private const val TRANSLATION_WIDTH_SAMPLE = "abcdefghij"

internal fun compactCandidateAvailableWidth(
    totalWidth: Int,
    leadingWidth: Int,
    trailingWidth: Int,
): Int = (totalWidth - leadingWidth - trailingWidth).coerceAtLeast(0)

private fun explicitPinyinSyllableCount(preedit: String?): Int {
    val value = preedit?.replace(PREEDIT_CARET.toString(), "")?.trim().orEmpty()
    if (value.none { it.isWhitespace() || it == '\'' }) return 0
    val syllables = value.split(PINYIN_SEPARATOR).filter(String::isNotEmpty)
    return syllables.size.takeIf { it >= 2 && syllables.all(PINYIN_SYLLABLE::matches) } ?: 0
}

private fun String.commonHanCharacterCount(): Int {
    var offset = 0
    var count = 0
    while (offset < length) {
        val codePoint = codePointAt(offset)
        if (codePoint !in 0x4E00..0x9FFF) return 0
        count += 1
        offset += Character.charCount(codePoint)
    }
    return count
}

internal fun Array<CandidateProto>.toCompactCandidateItems(
    preedit: String? = null,
): List<UnrolledCandidateItem> {
    val candidates = toDisplayableUnrolledCandidates(startIndex = 0)
    val syllableCount = explicitPinyinSyllableCount(preedit)
    if (syllableCount < 2) return candidates

    val (phrases, fallback) = candidates.partition {
        it.candidate.text.commonHanCharacterCount() >= syllableCount
    }
    return phrases + fallback
}

internal data class CompactCandidateCell(
    val item: UnrolledCandidateItem,
    val width: Int,
    val compactTranslation: String? = null,
    /** 随格子一起带过去的译词内容，视图端不再自己查第二次库。 */
    val presentation: CandidatePresentation? = null,
)

internal data class CompactTranslationWidthLimits(
    val primaryMinimum: Int,
    val primaryMaximum: Int,
    val secondaryMaximum: Int,
)

private fun distributeWidth(
    widths: MutableList<Int>,
    indexes: IntRange,
    remaining: Int,
    limitAt: (Int) -> Int,
): Int {
    var left = remaining
    while (left > 0) {
        val growable = indexes.filter { widths[it] < limitAt(it) }
        if (growable.isEmpty()) break
        val share = max(1, left / growable.size)
        growable.forEach { index ->
            val delta = minOf(share, limitAt(index) - widths[index], left)
            widths[index] += delta
            left -= delta
        }
    }
    return left
}

/**
 * 一行候选的排版：**按栏宽能放几个就放几个**，放不下的那一个留到滚动后由追加批次补上。
 * 单格宽度夹到行宽以内（2026-12-13）：长首格（整句候选）以前按自然宽排，格子比候选栏还宽，
 * 首屏不滚动时超出右边缘的部分连字一起被 RecyclerView 裁掉，看起来就是「第一个候选词
 * 汉字显示不全」。现在首格最宽占满一行，装不下由 CandidateItemUi 的 Proportional 缩字号兜底。
 * 首屏不再吃用户设定的个数——那一档现在由宽度说了算；至少留一格，否则整条候选栏会空掉。
 * 行宽还剩富余时照旧按 [translationLimits] 把富余分给格子，短候选那一栏看起来跟以前一样。
 */
internal fun fitCompactCandidateRow(
    candidates: List<UnrolledCandidateItem>,
    availableWidth: Int,
    translationLimits: CompactTranslationWidthLimits? = null,
    widthOf: (UnrolledCandidateItem) -> Int,
): List<CompactCandidateCell> {
    if (availableWidth <= 0) return emptyList()
    val selected = ArrayList<UnrolledCandidateItem>(candidates.size)
    val widths = ArrayList<Int>(candidates.size)
    var used = 0
    for (item in candidates) {
        // 单格不得超过栏宽：超过就会在首屏被候选栏右边缘直接裁掉半截字。
        val width = widthOf(item).coerceIn(1, availableWidth)
        if (selected.isNotEmpty() && used + width > availableWidth) break
        selected += item
        widths += width
        used += width
    }
    translationLimits?.let { limits ->
        var remaining = availableWidth - widths.sum()
        if (remaining <= 0) return@let
        remaining = distributeWidth(widths, 0..0, remaining) { limits.primaryMinimum }
        if (widths.size > 1) {
            remaining = distributeWidth(widths, 1..widths.lastIndex, remaining) { limits.secondaryMaximum }
        }
        distributeWidth(widths, 0..0, remaining) { limits.primaryMaximum }
    }
    return selected.mapIndexed { index, item -> CompactCandidateCell(item, widths[index]) }
}

/**
 * 追加批次的续接起点：有追加就接在最后一批后面，否则从首屏最大索引之后开始。
 * 多音节首屏会做「长词提前」的重排，从最大索引续接会跳过被挤后的短词，属已知取舍。
 */
internal fun loadMoreStartIndex(
    appended: List<CompactCandidateCell>,
    base: List<CompactCandidateCell>,
): Int = appended.lastOrNull()?.item?.globalIndex?.plus(1)
    ?: (base.maxOf { it.item.globalIndex } + 1)

class CompactCandidateDelegate : InputBroadcastReceiver {
    private val di = InputDependencyManager.getInstance().di
    private val context: Context by di.instance()
    val service: TrimeInputMethodService by di.instance()
    val rime: RimeSession by di.instance()
    val theme: Theme by di.instance()
    private val inputView: InputView by di.instance()
    val bar: InputBarDelegate by di.instance()
    private val candidatePreferences: AppPrefs.Candidates = AppPrefs.defaultInstance().candidates
    private val cloudCandidateController: CloudCandidateTranslationController by di.instance()
    private val revealController: CandidateTranslationRevealController by di.instance()
    private val popup: PopupDelegate by di.instance()
    private var renderedCells = emptyList<CompactCandidateCell>()

    /** 上一次渲染里高亮格实际显示出来的整句译文，用来判断要不要为重排一帧。 */
    @Volatile private var lastDisplayedSentence: String? = null

    /**
     * 高亮格这一句现在会显示哪条整句译文。只比这条文本：整句会话在云端不可用时
     * 每次 update() 都会先 invalidate 发布空态（SentenceCandidateSession 第 58 行那个
     * UNAVAILABLE 分支），比状态就会来回翻转——装机实测静置时每秒重排四百多次。
     */
    private fun displayedSentenceTranslation(): String? {
        val primary = renderedCells.firstOrNull() ?: return null
        return if (cloudCandidateController.isManualSentenceActive) {
            // 失败也要有话：云端不可用时按「译」一片空白，用户只会以为键坏了
            manualSentenceTranslation() ?: manualSentenceFailureHint()
        } else {
            sentenceTranslationFor(primary.item)
        }
    }

    /** 整句优先模式把云端整句译文放进高亮格的译词位；「译」键在任意模式下都占这一格。 */
    private fun usesSentenceTranslationInCell() = isSentenceMode() || cloudCandidateController.isManualSentenceActive

    private val sentenceListener: () -> Unit = {
        if (displayedSentenceTranslation() != lastDisplayedSentence && usesSentenceTranslationInCell()) {
            view.width.takeIf { it > 0 }?.let(::renderCandidates)
        }
    }
    private val revealListener = CandidateTranslationRevealListener {
        if (it == CandidateTranslationRevealState.READY) requestSentence()
        if (usesSentenceTranslationInCell()) {
            view.width.takeIf { it > 0 }?.let(::renderCandidates)
        }
    }

    private fun isSentenceMode() = candidatePreferences.compactTranslationMode.getValue() == CompactTranslationMode.SENTENCE_FIRST &&
        candidatePreferences.bilingualTranslation.getValue()

    /** 手动整句翻译时按「正在组的那一句」取文本，不是候选格上的那一条。 */
    private fun composedSentence(): String? = rime.run { compositionCached }.commitTextPreview?.takeIf(String::isNotBlank)

    /** 候选栏右上角「译」：再按一次收掉。 */
    fun toggleManualSentenceTranslation() {
        if (cloudCandidateController.isManualSentenceActive) {
            cloudCandidateController.clearManualSentence()
        } else {
            cloudCandidateController.translateCompositionManually(composedSentence())
        }
        // 手动译文要写进高亮格的译词位（替代词典译词），格子得重新排一次
        view.width.takeIf { it > 0 }?.let(::renderCandidates)
    }

    private fun requestSentence() {
        if (!isSentenceMode()) return
        // 手动整句挂着时不能再发自动请求：会话的 update() 会先 invalidate 掉上一次请求，
        // 「译」的结果就在下一帧从格子里消失（2026-10-08 装机实测，点完 1ms 内就被冲掉）
        if (cloudCandidateController.isManualSentenceActive) return
        cloudCandidateController.requestFirst(
            renderedCells.firstOrNull()?.item?.candidate?.text?.takeIf { !currentPreedit.isNullOrBlank() },
        )
    }

    /**
     * 整句优先模式：高亮格的译词位显示云端整句译文，翻不出来（没到、编辑框不可信、
     * 词书还没揭示）就退回词典译词。手动翻的是编码中的整句，自动翻的是第一个候选格。
     */
    private fun sentenceTranslationFor(item: UnrolledCandidateItem): String? {
        val manual = cloudCandidateController.isManualSentenceActive
        if (!manual && !isSentenceMode()) return null
        if (!cloudCandidateController.allowsSentencePreview) return null
        if (!manual && revealController.state != CandidateTranslationRevealState.READY) return null
        val state = cloudCandidateController.sentenceState
        val source = if (manual) composedSentence() else item.candidate.text
        if (source == null || state.source != source) return null
        return state.translation?.takeIf(String::isNotBlank)
    }

    /** 手动整句：正在组的这句、且译文已就绪时返回译文（上一句的缓存不算）。 */
    private fun manualSentenceTranslation(): String? {
        if (!cloudCandidateController.isManualSentenceActive) return null
        val state = cloudCandidateController.sentenceState
        val source = composedSentence() ?: return null
        if (state.source != source) return null
        return state.translation?.takeIf(String::isNotBlank)
    }

    /**
     * 手动整句失败时的提示文案：会话停在 FAILED、且挂着的还是正在组的这句。
     * 没同意云翻译、没配服务商时按「译」不再是一片空白（2026-10-09 装机复现）。
     */
    private fun manualSentenceFailureHint(): String? {
        if (!cloudCandidateController.isManualSentenceActive) return null
        val state = cloudCandidateController.sentenceState
        if (state.status != SentenceCandidateStatus.FAILED) return null
        val source = composedSentence() ?: return null
        if (state.source != source) return null
        return context.getString(cloudTranslationFailureHintRes(state.failure))
    }

    private fun manualSentenceSwipeText(position: Int): String? = if (position == 0) manualSentenceTranslation() else null

    /**
     * 这一格下滑要输入的译词，中文编码本身不算译词所以不上屏。
     * 预选气泡和松手上屏共用这一个出口，两边判据不能各写一份，否则气泡亮的是 A、上屏是 B。
     */
    private fun swipeDownTranslation(position: Int): String? {
        val globalIndex = adapter.items.getOrNull(position)?.item?.globalIndex ?: return null
        if (isAssociationCandidateIndex(globalIndex)) return null
        return candidateSwipeCommitText(
            adapter.items.getOrNull(position)?.compactTranslation ?: manualSentenceSwipeText(position),
        )
    }

    private var latestCandidates: Candidates.Bulk? = null
    private var latestCandidatePresentationVersion = 0L

    /**
     * 联想词占用同一条候选栏，但不属于 Rime 候选，单独留一份建议与下标。
     *
     * 存 [AssociationSuggestion] 而不是纯文本，是因为补全型（`git → GitHub`）在点击时
     * 要替换掉刚上屏的前缀，上屏语义与追加型（`天 → 气`）不同。
     */
    private var associationSuggestions: List<AssociationSuggestion> = emptyList()
    private var pendingAssociationRender = false
    private var renderedCandidatePresentationVersion = 0L
    private var currentPreedit: String? = null
    private var renderJob: Job? = null
    private var renderGeneration = 0L

    @Volatile private var rowGeometry: RowGeometry? = null

    // 往右滑加载更多：首屏只有偏好设置里那几个候选（rime 一次 bulk 也只给前 16 个），
    // 滑到接近行尾时按批向 rime 拉后面的候选，追加到现有格子右边——
    // 候选栏要能一直往右滑着选后面的候选（2026-10-09 用户口径）。
    private var appendedCells: List<CompactCandidateCell> = emptyList()
    private var loadMoreJob: Job? = null

    private data class RowGeometry(
        val candidates: List<UnrolledCandidateItem>,
        val width: Int,
        val mode: CompactTranslationMode,
        val enabled: Boolean,
        // 手动开/关会换掉高亮格的译词，宽度得重排；译文宽度也得进键——点「译」之后云端才回，
        // 少这一项就会复用「还没翻出来」时那版几何，高亮格停在候选字宽度上只换行、不加宽。
        val manual: Boolean,
        val translationWidths: List<Int>,
        val cells: List<CompactCandidateCell>,
    )
    private val cellWidthMetrics by lazy {
        CompactCellWidthMetrics(
            minimumWidth = context.dp(COMPACT_CANDIDATE_MIN_WIDTH_DP),
            contentMaximumWidth = context.dp(COMPACT_CANDIDATE_MAX_WIDTH_DP),
            translationMaximumWidth = context.dp(COMPACT_ADAPTIVE_TRANSLATION_MAX_WIDTH_DP),
            contentPadding = context.dp(theme.generalStyle.candidatePadding),
            translationPadding = context.dp(COMPACT_CANDIDATE_HORIZONTAL_PADDING_DP),
        )
    }

    private val candidateWidthCache =
        object : LinkedHashMap<CandidateWidthCacheKey, Int>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<CandidateWidthCacheKey, Int>,
            ): Boolean = size > WIDTH_CACHE_LIMIT
        }

    @Keep
    private val translationModeListener =
        PreferenceDelegate.OnChangeListener<CompactTranslationMode> { _, _ ->
            clearWidthCache()
            view.width.takeIf { it > 0 }?.let(::renderCandidates)
        }

    @Keep
    private val translationEnabledListener =
        PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
            clearWidthCache()
            view.width.takeIf { it > 0 }?.let(::renderCandidates)
        }

    /**
     * 「候选旁的 emoji」改值后必须立刻重排候选栏。
     *
     * 2026-12-11 实测：这里原先没有监听器，虽然 renderCandidates 每帧读次数值，
     * 但改偏好本身不触发重绘——用户改完当下看不到变化，要等下一次候选刷新才生效，
     * 表现就是「数量调整没作用」。与上面两个译词开关同构，补上即可。
     */
    @Keep
    private val emojiCountListener =
        PreferenceDelegate.OnChangeListener<Int> { _, _ ->
            clearWidthCache()
            view.width.takeIf { it > 0 }?.let(::renderCandidates)
        }

    private val cloudTranslationListener: () -> Unit = {
        clearWidthCache()
        view.width.takeIf { it > 0 }?.let(::renderCandidates)
    }

    private fun scaledPixels(value: Float): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        value,
        context.resources.displayMetrics,
    )

    private val typography by lazy {
        theme.generalStyle.run {
            resolveCandidateTypography(
                candidateTextSize = candidateTextSize,
                commentTextSize = commentTextSize,
                compactCandidateTextSize = compactCandidateTextSize,
                compactTranslationTextSize = compactTranslationTextSize,
                compactPhoneticTextSize = compactPhoneticTextSize,
            )
        }
    }

    private val candidateTextPaint by lazy {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledPixels(typography.candidateTextSize)
            typeface = FontManager.getTypeface("candidate_font")
        }
    }

    private val commentTextPaint by lazy {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledPixels(theme.generalStyle.commentTextSize)
            typeface = FontManager.getTypeface("comment_font")
        }
    }

    private val translationTextPaint by lazy {
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = scaledPixels(typography.translationTextSize)
            typeface = FontManager.getTypeface("comment_font")
        }
    }

    private fun translationReservedWidth(letterBudget: Int): Int {
        val sample = TRANSLATION_WIDTH_SAMPLE.take(letterBudget)
        return translationTextPaint.measureText(sample).roundToInt() +
            context.dp(theme.generalStyle.candidatePadding * 2)
    }

    /** 候选字加注释的自然宽度（不含左右内边距）。CandidateItemUi 判换行用的是同一个式子。 */
    private fun candidateContentWidth(candidate: CandidateProto): Int {
        // 向上取整 + 2px 余量：末字被裁的根因见 CANDIDATE_TEXT_WIDTH_SAFETY_PX。
        val textWidth = ceil(candidateTextPaint.measureText(candidate.text)).toInt() + CANDIDATE_TEXT_WIDTH_SAFETY_PX
        val commentWidth = ceil(commentTextPaint.measureText(candidate.comment)).toInt()
        return when (theme.generalStyle.commentPosition) {
            GeneralStyle.CommentPosition.RIGHT ->
                textWidth + if (candidate.comment.isEmpty()) 0 else commentWidth + context.dp(1)
            GeneralStyle.CommentPosition.TOP,
            GeneralStyle.CommentPosition.OVERLAY,
            -> max(textWidth, commentWidth)
        }
    }

    private fun measureCandidateWidth(
        item: UnrolledCandidateItem,
        translationHint: CompactTranslationHint?,
        primary: Boolean = false,
    ): Int {
        val candidate = item.candidate
        val cacheKey =
            CandidateWidthCacheKey(
                text = candidate.text,
                comment = candidate.comment,
                translation = translationHint?.text,
                primary = primary,
            )
        synchronized(candidateWidthCache) {
            candidateWidthCache[cacheKey]?.let { return it }
        }
        return compactCandidateCellWidth(
            metrics = cellWidthMetrics,
            contentWidth = candidateContentWidth(candidate),
            translationRequiredWidth = translationHint?.requiredWidth ?: 0,
            primary = primary,
        ).also { measured ->
            synchronized(candidateWidthCache) {
                candidateWidthCache[cacheKey] = measured
            }
        }
    }

    private fun translationWidthLimits(mode: CompactTranslationMode): CompactTranslationWidthLimits? {
        if (
            !candidatePreferences.bilingualTranslation.getValue() ||
            mode != CompactTranslationMode.WORD
        ) {
            return null
        }
        val maximumWidth = context.dp(COMPACT_CANDIDATE_MAX_WIDTH_DP)
        return CompactTranslationWidthLimits(
            primaryMinimum = translationReservedWidth(COMPACT_PRIMARY_TRANSLATION_MIN_LETTERS)
                .coerceAtMost(maximumWidth),
            primaryMaximum = translationReservedWidth(COMPACT_PRIMARY_TRANSLATION_MAX_LETTERS)
                .coerceAtMost(maximumWidth),
            secondaryMaximum = translationReservedWidth(COMPACT_SECONDARY_TRANSLATION_MAX_LETTERS)
                .coerceAtMost(maximumWidth),
        )
    }

    /**
     * 这一格的译词宽度依据。**必须与视图显示的那一条同源**：以前这里绕过揭示状态直接查库，
     * 视图那边又按揭示状态判一次，于是「词书没揭示」时格子按译词宽度占着、译文却不显示。
     * 现在宽度与显示都取自同一个 CandidatePresentation，只可能一致。
     */
    private fun translationHintFor(
        presentation: CandidatePresentation,
        mode: CompactTranslationMode,
    ): CompactTranslationHint? {
        if (!candidatePreferences.bilingualTranslation.getValue()) return null
        // 词性前缀由 CandidateItemUi 单独渲染，但它比对格子文本时用的是去掉前缀后的正文。
        // 宽度仍按原始串量，因为前缀最终也要占这一行的位置。
        val requiredWidth = presentation.rawTranslation?.let(::translationRequiredWidth) ?: 0
        return compactTranslationHint(
            mode = mode,
            translation = presentation.translation,
            requiredWidth = requiredWidth,
            adaptiveMaximumWidth = context.dp(COMPACT_ADAPTIVE_TRANSLATION_MAX_WIDTH_DP),
        )
    }

    private fun translationRequiredWidth(raw: String): Int = translationTextPaint.measureText(raw).roundToInt() +
        context.dp(theme.generalStyle.candidatePadding * 2) +
        context.dp(COMPACT_TRANSLATION_WIDTH_SAFETY_DP)

    /**
     * 手动整句译文直接坐进高亮格的译词位，替代词典译词；
     * 不走 [compactTranslationHint] 的按模式过滤——整句再长也是换行，不是藏掉。
     * 译文没到（loading/失败）时返回 null，高亮格译词位空着，栏高不跳。
     */
    private fun manualSentenceTranslationHint(): CompactTranslationHint? = manualSentenceTranslation()?.let { text ->
        CompactTranslationHint(text, translationRequiredWidth(text).coerceAtLeast(1))
    }

    /**
     * 整句优先模式下高亮格显示云端整句译文，替代词典译词。
     * 和手动整句一样不受各模式的宽度筛选影响——整句再长也是换行，不是藏掉。
     */
    private fun sentenceTranslationHint(item: UnrolledCandidateItem): CompactTranslationHint? = sentenceTranslationFor(item)?.let { text ->
        CompactTranslationHint(text, translationRequiredWidth(text).coerceAtLeast(1))
    }

    private fun prioritizedPreedit(): String? {
        val status = rime.run { statusCached }
        return currentPreedit.takeIf {
            !status.isAsciiMode && when (status.schemaId) {
                SIMPLIFIED_PINYIN_SCHEMA -> true
                // Nine-key preedit shows a possible reading; preserve the engine's ambiguity ranking.
                com.osfans.trime.ime.keyboard.NINE_KEY_SCHEMA_ID -> false
                else -> false
            }
        }
    }

    private fun renderCandidates(availableWidth: Int) {
        // 联想词和 Rime 候选共用这一行视图，但数据源不能互相冲掉。
        if (associationSuggestions.isNotEmpty()) {
            renderAssociationCandidates(availableWidth)
            return
        }
        val data = latestCandidates ?: return
        val preedit = prioritizedPreedit()
        val generation = ++renderGeneration
        renderJob?.cancel()
        renderJob = service.lifecycleScope.launch(Dispatchers.Default) {
            val startedAt = System.nanoTime()
            val translationMode = candidatePreferences.compactTranslationMode.getValue()
            val translationEnabled = candidatePreferences.bilingualTranslation.getValue()
            val manualSentence = translationEnabled && cloudCandidateController.isManualSentenceActive
            // 候选旁 emoji 的整栏上限（0 = 关）。每帧读一次，改设置立刻生效，不用重进输入法。
            val emojiCount = candidatePreferences.emojiCandidateCount.getValue()
            if (emojiCount > 0) {
                // 首次用到才加载 assets 里的表；失败只记日志、返回空表，emoji 静默不出现。
                EmojiCandidateIndex.ensureLoaded(context)
            }
            val plainCandidates = data.candidates.toCompactCandidateItems(preedit)
            // emoji 作为**独立格子**插在对应词后面，不塞进同一格（青简的候选窗口
            // 也是这么排的）。格子带负数哨兵下标：它既不能进 Rime 的 selectCandidate，
            // 也不能抬高 loadMoreStartIndex 的续接点，否则翻页时候选会漏词——且不报错。
            // 详情见 EmojiCandidateSlot。
            val emojiCandidates =
                if (emojiCount <= 0) {
                    emptyList()
                } else {
                    val words = plainCandidates.take(EMOJI_LOOKAHEAD_CANDIDATES).map { it.candidate.text }
                    buildEmojiCandidates(
                        candidates = words,
                        lookup = { word -> EmojiCandidateIndex.of(word) },
                        maxEmojiPerWord = EMOJI_MAX_PER_WORD,
                        maxTotal = emojiCount,
                        lookahead = EMOJI_LOOKAHEAD_CANDIDATES,
                    )
                }
            // 把 emoji 编进格子序列；槽位下标由 weaveEmojiCells 分配并按帧记进注册表，
            // 点选时靠它把负数下标换回 emoji 本身。
            var emojiSlot = 0
            val candidates =
                weaveEmojiCells(
                    cells = plainCandidates,
                    emojis = emojiCandidates,
                    globalIndex = { it.globalIndex },
                ) { proto, slot ->
                    emojiSlot++
                    UnrolledCandidateItem(
                        globalIndex = slot,
                        candidate = proto,
                        presentationVersion = plainCandidates.firstOrNull()?.presentationVersion ?: 0L,
                    )
                }
            // 注册表必须与这一帧的格子在**同一次**提交里更新：分开写会让点选用上一帧的
            // 顺序，用户点到的 emoji 与实际显示的错位（静默上屏错内容）。
            if (emojiCandidates.isEmpty()) EmojiCandidateRegistry.clear() else EmojiCandidateRegistry.update(emojiCandidates)
            val primaryCandidate = plainCandidates.firstOrNull()
            // 一帧只查一次库：格子宽度依据与格子里显示的内容都出自同一份 presentation。
            // 此前排版端查一次（不看词书揭示状态）、视图端经 presenter 再查一次，两边判据不同，
            // 就会出现「按译词加宽了格子却显示不出译文」。
            val presentations =
                candidates.associateWith { item ->
                    // emoji 格子不查词典：它是表情符号，不是中文词，查也只会查空，
                    // 反而多走一次 256 条 LRU + 词书判定的开销。
                    if (isEmojiCandidateIndex(item.globalIndex)) {
                        CandidatePresentation(
                            pos = null,
                            candidate = item.candidate,
                            translation = null,
                            rawTranslation = null,
                            phonetic = null,
                            revealState = CandidateTranslationRevealState.HIDDEN,
                            reserveTranslationLine = false,
                            reservePhoneticLine = false,
                        )
                    } else {
                        defaultBilingualCandidatePresenter.present(item.candidate)
                    }
                }
            // 三档模式的排版完全一样，只有高亮格取哪条译文不同：
            // 手动整句（点「译」之后只认它，没翻出来就空着）> 整句优先的云端整句 > 词典译词。
            val translationHints = candidates.associateWith { item ->
                // emoji 格子永远没有译词，也不占译词位的宽度。
                if (isEmojiCandidateIndex(item.globalIndex)) return@associateWith null
                val dictionary = translationHintFor(presentations.getValue(item), translationMode)
                when {
                    !translationEnabled -> null
                    item !== primaryCandidate -> dictionary
                    manualSentence ->
                        // 没翻出来且有失败原因（没同意云翻译/没配服务商/网络断）就显示提示，
                        // 不然「译」按下去高亮格毫无反应，像键坏了（2026-10-09 用户反馈）。
                        manualSentenceTranslationHint()
                            ?: manualSentenceFailureHint()?.let {
                                CompactTranslationHint(it, translationRequiredWidth(it).coerceAtLeast(1))
                            }
                    else -> sentenceTranslationHint(item) ?: dictionary
                }
            }
            lastDisplayedSentence = primaryCandidate?.let { translationHints[it]?.text }
            // Translation arrivals may reveal text, but must not move the Chinese touch targets.
            // 唯一的例外是整句译文：它只在点「译」或云端回来之后才有，宽度必须跟它一起定，
            // 否则会沿用「还没翻出来」那版几何，高亮格停在候选字宽度上只换行、不加宽。
            val translationWidths = candidates.map { translationHints[it]?.requiredWidth ?: 0 }
            val reusableGeometry = rowGeometry.takeIf {
                it?.candidates == candidates && it.width == availableWidth && it.mode == translationMode &&
                    it.enabled == translationEnabled && it.manual == manualSentence &&
                    it.translationWidths == translationWidths
            }?.cells
            val geometry = reusableGeometry ?: fitCompactCandidateRow(
                candidates = candidates,
                availableWidth = availableWidth,
                translationLimits = translationWidthLimits(translationMode),
                widthOf = { item ->
                    measureCandidateWidth(item, translationHints[item], primary = item === primaryCandidate)
                },
            )
            val cells = geometry.map { cell ->
                cell.copy(
                    compactTranslation = compactTranslationTextForCell(translationHints[cell.item]),
                    presentation = presentations.getValue(cell.item),
                )
            }
            val elapsedNanos = System.nanoTime() - startedAt
            withContext(Dispatchers.Main) {
                if (
                    generation != renderGeneration ||
                    latestCandidates != data
                ) {
                    return@withContext
                }
                service.recordCandidateModelBuild(elapsedNanos)
                val changedCandidates = rowGeometry?.candidates != candidates
                val widthChanged = rowGeometry?.width != availableWidth
                rowGeometry = RowGeometry(
                    candidates,
                    availableWidth,
                    translationMode,
                    translationEnabled,
                    manualSentence,
                    translationWidths,
                    geometry,
                )
                // 新的拼音、或栏宽变了，之前按批追加的候选全部作废，从头重新积累。
                if (changedCandidates || widthChanged) appendedCells = emptyList()
                adapter.updateCandidates(cells + appendedCells, data.total, data.highlighted)
                if (changedCandidates) {
                    view.stopScroll()
                    layoutManager.scrollToPositionWithOffset(0, 0)
                }
                renderedCells = cells
                // 首屏不吃用户设定的个数：栏里还有空位就继续按批拉候选来填，
                // 拉满一屏要几格取决于格子多宽，装不满就再要一批（上限见 COMPACT_FILL_MAX_ROUNDS）。
                if (usedRowWidth() < availableWidth) loadMoreCandidates()
                bar.setTranslateButton(visible = translationEnabled && cells.isNotEmpty(), active = manualSentence)
                // 栏高不再由这一行候选的内容决定：候选字和译词都只排一行，装不下就加宽格子
                // 往右走。栏一长高，输入法窗口跟着长高，毛玻璃背景图会重缩放一次，那就是跳动。
                renderedCandidatePresentationVersion = latestCandidatePresentationVersion
                if (isSentenceMode()) {
                    requestSentence()
                } else {
                    // 手动整句正等着上屏高亮格的译词位，别再并发逐词的云请求
                    if (!manualSentence) {
                        cloudCandidateController.requestVisible(cells.map { it.item.candidate.text })
                    }
                }
                if (cells.isEmpty()) refreshUnrolled(0)
            }
        }
    }

    /** 候选栏里当前是否挂着联想建议；上层据此决定要不要收起/切状态，避免另存一份。 */
    internal fun hasAssociationCandidates(): Boolean = associationSuggestions.isNotEmpty()

    /**
     * 把联想词画进候选栏本体，而不是工具栏里的另一个按钮条。
     *
     * 这里复用 [associationCandidateItems]、[fitCompactCandidateRow] 与
     * [defaultBilingualCandidatePresenter]，所以联想格的字体、宽度上限、译词展示
     * 与普通候选完全一致（2026-12-09 用户口径：「和候选词一样的地方、大小」）。
     */
    internal fun showAssociationCandidates(suggestions: List<AssociationSuggestion>) {
        associationSuggestions = suggestions
        pendingAssociationRender = false
        renderGeneration += 1
        renderJob?.cancel()
        renderJob = null
        val width = view.width
        if (width <= 0) {
            pendingAssociationRender = true
            return
        }
        renderAssociationCandidates(width)
    }

    private fun renderAssociationCandidates(availableWidth: Int) {
        val suggestions = associationSuggestions
        if (suggestions.isEmpty() || availableWidth <= 0) return
        val texts = suggestions.map { it.text }
        val generation = ++renderGeneration
        renderJob?.cancel()
        renderJob =
            service.lifecycleScope.launch(Dispatchers.Default) {
                val version = inputView.currentPresentationVersion
                val items = associationCandidateItems(texts, version)
                val mode = candidatePreferences.compactTranslationMode.getValue()
                val translationEnabled = candidatePreferences.bilingualTranslation.getValue()
                val presentations =
                    items.associateWith { item -> defaultBilingualCandidatePresenter.present(item.candidate) }
                val translationHints =
                    items.associateWith { item ->
                        if (!translationEnabled) null else translationHintFor(presentations.getValue(item), mode)
                    }
                val geometry =
                    fitCompactCandidateRow(
                        candidates = items,
                        availableWidth = availableWidth,
                        translationLimits = translationWidthLimits(mode),
                        widthOf = { item ->
                            // 联想格全部按「高亮候选」那一档测宽（不设内容宽上限）。
                            // 非首格若走 200dp 上限，`npm install`、`Kubernetes` 这类长词
                            // 会被夹窄，AutoScaleTextView 随即按比例缩字号——用户看到的就是
                            // 「有的联想候选词显示变小」（2026-12-09 反馈）。
                            // 宁可让它占宽、让整行横向滚动，也不能让字号忽大忽小。
                            measureCandidateWidth(
                                item,
                                translationHints[item],
                                primary = true,
                            )
                        },
                    )
                val cells =
                    geometry.map { cell ->
                        cell.copy(
                            compactTranslation = compactTranslationTextForCell(translationHints[cell.item]),
                            presentation = presentations.getValue(cell.item),
                        )
                    }
                withContext(Dispatchers.Main) {
                    if (generation != renderGeneration || associationSuggestions !== suggestions) return@withContext
                    // 联想词没有 Rime 高亮项；高亮下标设为 -1，避免把第一格画成"正在组的首选"。
                    adapter.updateCandidates(cells, cells.size, highlightedIndex = -1)
                    renderedCells = cells
                    appendedCells = emptyList()
                    rowGeometry = null
                    view.stopScroll()
                    layoutManager.scrollToPositionWithOffset(0, 0)
                    refreshUnrolled(cells.size)
                    bar.setTranslateButton(visible = false, active = false)
                }
            }
    }

    /** 收起联想并恢复 Rime 候选（没有编码时候选栏就是空的，状态由工具栏状态机处理）。 */
    internal fun clearAssociationCandidates() {
        if (associationSuggestions.isEmpty() && !pendingAssociationRender) return
        associationSuggestions = emptyList()
        pendingAssociationRender = false
        renderGeneration += 1
        renderJob?.cancel()
        renderJob = null
        adapter.updateCandidates(emptyList(), total = -1, highlightedIndex = -1)
        renderedCells = emptyList()
        appendedCells = emptyList()
        rowGeometry = null
        refreshUnrolled(0)
        bar.setTranslateButton(visible = false, active = false)
        val width = view.width
        if (latestCandidates?.candidates?.isNotEmpty() == true && width > 0) {
            // 走唯一的宽度入口，不新增第二条 renderCandidates 调用路径。
            pendingRenderAfterLayout = true
            onSizeChanged(width)
        }
    }

    private fun clearWidthCache() {
        synchronized(candidateWidthCache) { candidateWidthCache.clear() }
    }

    /** 当前这一行已经占掉的宽度：首屏格子 + 已追加的批次。 */
    private fun usedRowWidth(): Int = (renderedCells + appendedCells).sumOf { it.width }

    /**
     * 向 rime 按批拉取更多候选，追加到现有格子右边。两个入口共用这一条：滑到接近行尾时补一批，
     * 以及首屏按栏宽填不满时连着补几批——「能放几个放几个」里那些放得下的格子就是这么来的。
     */
    private fun loadMoreCandidates() {
        if (associationSuggestions.isNotEmpty()) return
        if (loadMoreJob?.isActive == true) return
        val data = latestCandidates ?: return
        val base = renderedCells
        if (base.isEmpty()) return
        // 行已经排满时只补一批（接着是用户滑动触发的下一批）；没排满才连着补到满。
        var roundsLeft = if (usedRowWidth() < view.width) COMPACT_FILL_MAX_ROUNDS else 1
        loadMoreJob = service.lifecycleScope.launch {
            val mode = candidatePreferences.compactTranslationMode.getValue()
            while (roundsLeft > 0) {
                roundsLeft -= 1
                val startIndex = loadMoreStartIndex(appendedCells, base)
                // total >= 0 表示确切总数（JNI 端一批凑不满才给），到头就不再拉。
                if (data.total in 0..startIndex) break
                val fetched = rime.runOnReady { getCandidates(startIndex, CANDIDATE_LOAD_BATCH) }
                val fresh =
                    withContext(Dispatchers.Default) {
                        fetched.toDisplayableUnrolledCandidates(startIndex).map { item ->
                            val presentation = defaultBilingualCandidatePresenter.present(item.candidate)
                            val hint = translationHintFor(presentation, mode)
                            CompactCandidateCell(
                                item,
                                measureCandidateWidth(item, hint),
                                compactTranslationTextForCell(hint),
                                presentation,
                            )
                        }
                    }
                if (fresh.isEmpty()) break
                appendedCells = appendedCells + fresh
                // 只把新格子接到行尾，不重排已有格子、不动滚动位置；译文晚到引发的重排
                // 走 renderCandidates 那条管线，两条互不踩。
                adapter.updateCandidates(renderedCells + appendedCells, data.total, data.highlighted)
                if (usedRowWidth() >= view.width) break
            }
        }
    }

    private val _unrolledCandidateOffset =
        MutableSharedFlow<Int>(
            replay = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    val unrolledCandidateOffset = _unrolledCandidateOffset.asSharedFlow()

    fun refreshUnrolled(childCount: Int) {
        _unrolledCandidateOffset.tryEmit(childCount)
        bar.unrollButtonStateMachine.push(
            UnrollButtonStateMachine.TransitionEvent.UnrolledCandidatesUpdated,
            // 以前这一条还带着「naturalSourceWidth > width」判「有没有被夹宽的格子」，
            // 但那个字段从来没有写入点，恒为 0，条件永远成立——删掉它等于原判据。
            UnrollButtonStateMachine.BooleanKey.UnrolledCandidatesEmpty to
                (adapter.total == childCount),
        )
    }

    internal val adapter by lazy {
        CompactCandidateViewAdapter(theme).apply {
            setOnItemClickListener { _, _, position ->
                val globalIndex = items.getOrNull(position)?.item?.globalIndex ?: return@setOnItemClickListener
                // 联想格不是 Rime 候选：点它不能问 Rime 要第几号候选。
                // 追加型直接接到编辑框；补全型先删掉刚上屏的前缀（`git → GitHub`）。
                val associationPosition = associationPositionFromIndex(globalIndex)
                if (associationPosition >= 0) {
                    val suggestion = associationSuggestions.getOrNull(associationPosition)
                        ?: return@setOnItemClickListener
                    val completionPrefix = suggestion.completionPrefix
                    if (completionPrefix != null) {
                        service.commitAssociationCompletion(completionPrefix, suggestion.text)
                    } else {
                        service.commitText(suggestion.text)
                    }
                    bar.onAssociationCandidatePicked()
                    return@setOnItemClickListener
                }
                service.selectCandidateFromPresentation(
                    renderedCandidatePresentationVersion,
                    globalIndex,
                    global = true,
                )
            }
            setOnItemLongClickListener { _, view, position ->
                val item = items.getOrNull(position)?.item ?: return@setOnItemLongClickListener false
                // 联想词没有 Rime 候选菜单可弹，长按吞掉避免误开"收藏/释义"。
                if (isAssociationCandidateIndex(item.globalIndex)) return@setOnItemLongClickListener true
                // emoji 格子不弹候选菜单：那套菜单是给中文词用的（朗读译词/查看释义/
                // 加入收藏/忘记该词），对表情符号全都没有意义，弹出来只会让人以为
                // 「这个 emoji 能收藏」。吞掉长按，不做任何事。
                if (isEmojiCandidateIndex(item.globalIndex)) return@setOnItemLongClickListener true
                inputView.showCandidateActionMenu(
                    item.globalIndex,
                    item.candidate.text,
                    view,
                    global = true,
                    presentationVersion = renderedCandidatePresentationVersion,
                )
                true
            }
            // 下滑候选格：预选态先把这一格要输入的译词用气泡亮出来，松手才上屏。
            onItemSwipeDownPreview = { position, bounds ->
                swipeDownTranslation(position)?.let { translation ->
                    popup.showEntryPreview(
                        CANDIDATE_SWIPE_PREVIEW_ID,
                        translation,
                        bounds,
                        translationRequiredWidth(translation) + context.dp(2 * COMPACT_CANDIDATE_HORIZONTAL_PADDING_DP),
                    )
                }
            }
            onItemSwipeDownPreviewEnd = { popup.dismissEntryPreview(CANDIDATE_SWIPE_PREVIEW_ID) }
            onItemSwipeDown = { position ->
                // 上屏之后候选栏整栏重排，这一格的预选回调不会再走一遍，气泡得自己收掉。
                popup.dismissEntryPreview(CANDIDATE_SWIPE_PREVIEW_ID)
                swipeDownTranslation(position)?.let { translation ->
                    service.commitText(translation)
                    service.postRimeJob { clearComposition() }
                }
            }
        }
    }

    val layoutManager by lazy {
        object : LinearLayoutManager(context, HORIZONTAL, false) {
            // 横向必须可滑：一行候选取自然宽，超出整行的部分往右延伸。
            // 纵向仍然锁死，否则一条候选栏能被上下拖动。
            override fun canScrollVertically(): Boolean = false

            override fun onLayoutCompleted(state: RecyclerView.State?) {
                super.onLayoutCompleted(state)
                refreshUnrolled(childCount)
            }
        }
    }

    val view: RecyclerView by lazy {
        context.recyclerView(R.id.candidate_view) {
            itemAnimator = null
            adapter = this@CompactCandidateDelegate.adapter
            layoutManager = this@CompactCandidateDelegate.layoutManager
            addOnScrollListener(
                object : RecyclerView.OnScrollListener() {
                    override fun onScrolled(
                        recyclerView: RecyclerView,
                        dx: Int,
                        dy: Int,
                    ) {
                        // 距行尾不足几格就拉下一批，候选栏可以一直往右滑着选。
                        // 这里必须用 delegate 自己的 layoutManager/adapter：DSL 块内
                        // 裸写这两个名字会解析到 RecyclerView 的可空属性上。
                        val lastVisible = this@CompactCandidateDelegate.layoutManager.findLastVisibleItemPosition()
                        if (lastVisible != RecyclerView.NO_POSITION && lastVisible >= this@CompactCandidateDelegate.adapter.itemCount - LOAD_MORE_THRESHOLD) {
                            loadMoreCandidates()
                        }
                    }
                },
            )
            addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
                // 宽度变化的唯一入口：首帧挂起的渲染也在这里补上。
                // 之前这里自己判 oldRight-oldLeft，与 update() 里的估算宽度是两条互不知情的路，
                // 首帧按估算排一次、真实宽度回来又按真值排一次，中间那帧就是「显示不全」。
                onSizeChanged(right - left)
            }
            addOnAttachStateChangeListener(
                object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view: View) {
                        cloudCandidateController.addSentenceListener(sentenceListener)
                        revealController.addListener(revealListener)
                        candidatePreferences.bilingualTranslation
                            .registerOnChangeListener(translationEnabledListener)
                        candidatePreferences.compactTranslationMode
                            .registerOnChangeListener(translationModeListener)
                        candidatePreferences.emojiCandidateCount
                            .registerOnChangeListener(emojiCountListener)
                        CloudCandidateTranslationRepository.addListener(cloudTranslationListener)
                    }

                    override fun onViewDetachedFromWindow(view: View) {
                        cloudCandidateController.removeSentenceListener(sentenceListener)
                        revealController.removeListener(revealListener)
                        candidatePreferences.bilingualTranslation
                            .unregisterOnChangeListener(translationEnabledListener)
                        candidatePreferences.compactTranslationMode
                            .unregisterOnChangeListener(translationModeListener)
                        candidatePreferences.emojiCandidateCount
                            .unregisterOnChangeListener(emojiCountListener)
                        CloudCandidateTranslationRepository.removeListener(cloudTranslationListener)
                        renderGeneration += 1
                        renderJob?.cancel()
                        renderJob = null
                    }
                },
            )
        }
    }

    val candidateView by lazy {
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(view, LinearLayout.LayoutParams(-1, -2))
        }
    }

    override fun onStartInput(info: EditorInfo) {
        renderGeneration++
        renderJob?.cancel()
        renderJob = null
        renderedCells = emptyList()
        lastDisplayedSentence = null
        latestCandidates = null
        currentPreedit = null
        rowGeometry = null
        associationSuggestions = emptyList()
        pendingAssociationRender = false
    }

    override fun onCompositionUpdate(data: CompositionProto) {
        currentPreedit = data.preedit
    }

    override fun onCandidateListUpdate(data: Candidates.Bulk) {
        val presentationVersion = inputView.currentPresentationVersion
        if (latestCandidates == data && renderedCells.isNotEmpty()) {
            latestCandidates = data
            latestCandidatePresentationVersion = presentationVersion
            if (renderJob?.isActive != true) {
                renderedCandidatePresentationVersion = presentationVersion
                requestSentence()
            }
            return
        }
        latestCandidates = data
        latestCandidatePresentationVersion = presentationVersion
        if (associationSuggestions.isNotEmpty()) {
            // 编码中的真实候选优先：用户一开始打拼音，联想行就该让位。
            if (data.candidates.isEmpty()) return
            clearAssociationCandidates()
        }
        // 栏宽只有一个可靠来源：候选行自己的测量宽度。
        // 首帧 view.width 还是 0（尚未布局），以前退到 displayMetrics.widthPixels 估算——
        // 那是**整屏宽**，既含系统栏也没扣输入法视图的左右内边距，估出来必偏大：
        // 格子按偏大的宽度排，最后几格被挤出可视区（显示不全）；等真实宽度回来重排时
        // 格子又变窄，复用格子上的 scaleMode 来不及跟着改（字变小）。2026-11-15 修。
        // 现在：拿不到真实宽度就不猜，等 onSizeChanged / 下一轮布局再排。
        val measuredWidth = view.width
        if (measuredWidth <= 0) {
            pendingRenderAfterLayout = true
            return
        }
        pendingRenderAfterLayout = false
        renderCandidates(measuredWidth)
    }

    /** 首帧还没量出宽度时挂起的渲染，由 [onSizeChanged] 补上。 */
    private var pendingRenderAfterLayout = false

    internal fun onSizeChanged(width: Int) {
        if (width <= 0) return
        if (pendingAssociationRender) {
            pendingAssociationRender = false
            renderAssociationCandidates(width)
            return
        }
        if (!pendingRenderAfterLayout && width == lastRenderedWidth) return
        lastRenderedWidth = width
        renderCandidates(width)
    }

    private var lastRenderedWidth = 0

    private companion object {
        const val SIMPLIFIED_PINYIN_SCHEMA = "luna_pinyin_simp"
        const val WIDTH_CACHE_LIMIT = 256

        /** 一次向 rime 拉取的候选批大小，与 JNI 端 getBulkCandidates 的 16 保持一致。 */
        const val CANDIDATE_LOAD_BATCH = 16

        /** 距行尾剩这几格时就开始拉下一批，滑动不断档。 */
        const val LOAD_MORE_THRESHOLD = 4
    }
}

private data class CandidateWidthCacheKey(
    val text: String,
    val comment: String,
    val translation: String?,
    val primary: Boolean,
)
