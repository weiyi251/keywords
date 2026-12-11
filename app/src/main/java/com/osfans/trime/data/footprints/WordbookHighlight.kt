package com.osfans.trime.data.footprints

import androidx.annotation.Keep
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.translation.stripTranslationPos
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/** 高亮词书偏好的取值：空串关闭，其余是 book: 前缀加词本 id。 */
const val HIGHLIGHT_NONE = ""
const val HIGHLIGHT_BOOK_PREFIX = "book:"

/** 内置书落库后的词本 id 前缀；旧偏好里的 catalog: 值靠它继续生效。 */
const val BUILTIN_BOOK_PREFIX = "builtin-"

internal const val HIGHLIGHT_CATALOG_PREFIX = "catalog:"

internal sealed interface HighlightSelection {
    data object None : HighlightSelection

    data class Book(val id: String) : HighlightSelection
}

/** 三本内置词书现在就是普通词本，所以 catalog:cet4 直接读成 builtin-cet4 那一本。 */
internal fun parseHighlightSelection(value: String): HighlightSelection = when {
    value.startsWith(HIGHLIGHT_CATALOG_PREFIX) -> HighlightSelection.Book("$BUILTIN_BOOK_PREFIX${value.removePrefix(HIGHLIGHT_CATALOG_PREFIX)}")
    value.startsWith(HIGHLIGHT_BOOK_PREFIX) -> HighlightSelection.Book(value.removePrefix(HIGHLIGHT_BOOK_PREFIX))
    else -> HighlightSelection.None
}

/**
 * 译词命中判断复用存词本那套归一化（trim、压空格、转小写、限四个英文词），
 * 所以大小写与空格差异算同一个词，而中文译词和带音标的串一律不命中。
 */
internal fun highlightKey(translation: String?): String? = translation?.let { normalizeSavedEnglish(it) }

/** 词集是否命中这条译词。调用方必须先剥掉词性前缀（present() 已经拆好）。 */
internal fun Set<String>.matchesTranslation(translation: String?): Boolean {
    val key = highlightKey(translation) ?: return false
    return key in this
}

/**
 * 高亮译词的预置颜色（5 色，浅色／深色各一套）。偏好存索引，
 * 选色那一行和键盘渲染都从这里取，保证两边不会各数各的。
 */
internal object WordbookHighlightColors {
    private val presets = intArrayOf(
        R.color.keywords_wordbook_highlight,
        R.color.keywords_wordbook_highlight_1,
        R.color.keywords_wordbook_highlight_2,
        R.color.keywords_wordbook_highlight_3,
        R.color.keywords_wordbook_highlight_4,
    )

    val count: Int
        get() = presets.size

    /** 越界或偏好里留下别的值时退回默认色：不能让键盘去查一个不存在的资源。 */
    fun colorRes(index: Int): Int = presets.getOrElse(index) { presets.first() }
}

/**
 * 键盘侧的「当前高亮词书」词集。渲染要同步读，因此集合常驻内存并在 IO 线程刷新；
 * 设置页改选择后，下一次渲染就是新集合。
 */
object WordbookHighlight {
    private val started = AtomicBoolean(false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var keys: Set<String> = emptySet()

    /** 选色那一行改的就是它；渲染时每帧读，所以改完下一条候选就生效。 */
    @Volatile
    var colorIndex: Int = 0
        private set

    @Keep
    private val selectionListener = PreferenceDelegate.OnChangeListener<String> { _, value -> refresh(value) }

    @Keep
    private val colorListener = PreferenceDelegate.OnChangeListener<Int> { _, value -> colorIndex = value }

    val isEnabled: Boolean
        get() = keys.isNotEmpty()

    fun contains(translation: String?): Boolean = keys.matchesTranslation(translation)

    /** 一条可能带词性前缀的译词是否落在当前高亮词书里；多义项择一显示用。 */
    fun prefers(sense: String): Boolean = contains(stripTranslationPos(sense))

    /** 首个候选格创建时装配；进程内只装一次。 */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        val candidates = AppPrefs.defaultInstance().candidates
        val preference = candidates.highlightWordbook
        preference.registerOnChangeListener(selectionListener)
        refresh(preference.getValue())
        val color = candidates.highlightWordbookColor
        color.registerOnChangeListener(colorListener)
        colorIndex = color.getValue()
    }

    private fun refresh(selection: String) {
        scope.launch { keys = wordsFor(selection) }
    }

    internal suspend fun wordsFor(selection: String): Set<String> = when (val parsed = parseHighlightSelection(selection)) {
        HighlightSelection.None -> emptySet()
        is HighlightSelection.Book -> bookWords(parsed.id)
    }

    private suspend fun bookWords(id: String): Set<String> = InputFootprints.storeOrNull?.wordbooks?.dao?.englishFor(id)?.mapNotNull(::highlightKey)?.toSet() ?: emptySet()
}
