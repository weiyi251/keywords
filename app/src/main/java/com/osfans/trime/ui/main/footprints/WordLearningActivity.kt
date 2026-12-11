/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.osfans.trime.ui.main.footprints

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.graphics.drawable.DrawerArrowDrawable
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnNextLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.osfans.trime.R
import com.osfans.trime.data.footprints.InputFootprints
import com.osfans.trime.data.footprints.SavedWordEntity
import com.osfans.trime.data.footprints.displaySavedEnglish
import com.osfans.trime.data.footprints.normalizeSavedEnglish
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.util.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * 词详情页（点键盘候选、「我的单词」行、词本词行进入）。
 *
 * 2026-10-07 起本活动只保留详情页：今日复习/学习计划/统计等学习链已整条删除，
 * 数据层（learning store 的收藏与学习标记）保留，「我的单词」仍在用。
 */
class WordLearningActivity : AppCompatActivity() {
    private val store get() = InputFootprints.store
    private val learning get() = store.learning
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private var busy = false
    private var pageEpoch = 0L
    private var learningGeneration = 0L
    private val speech by lazy { WordSpeech(this) }
    private var journalSheet: SentenceSheet? = null
    private val meaningExpanded = linkedSetOf<String>()
    private var meaningScroll: ScrollView? = null
    private var meaningRestoreScroll: Int? = null
    private var meaningBinding: MeaningBinding? = null

    private class MeaningBinding(
        val epoch: Long,
        val generation: Long,
        val chinese: String,
        val originalEnglish: String,
        val originalPhonetic: String?,
        val originalSource: String,
        var saved: SavedWordEntity?,
        var legacyFavorite: Boolean,
    ) {
        val english get() = saved?.displayEnglish ?: originalEnglish
        val phonetic get() = saved?.phonetic ?: originalPhonetic
        val source get() = saved?.source ?: originalSource
        val favorite get() = saved?.favorite == true || (saved == null && legacyFavorite)
        lateinit var word: TextView
        lateinit var favoriteButton: AppCompatButton
        lateinit var more: android.view.MenuItem
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(
            when (AppPrefs.defaultInstance().advanced.uiMode.getValue()) {
                AppPrefs.Advanced.UiMode.AUTO -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                AppPrefs.Advanced.UiMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                AppPrefs.Advanced.UiMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            },
        )
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            setBackgroundColor(color(R.color.keywords_page_background))
        }
        setContentView(root)
        onBackPressedDispatcher.addCallback(this) { finish() }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            val editingInShortWindow = insets.isVisible(WindowInsetsCompat.Type.ime()) &&
                resources.configuration.screenHeightDp < 480
            pageToolbar?.visibility = if (editingInShortWindow) View.GONE else View.VISIBLE
            if (insets.isVisible(WindowInsetsCompat.Type.ime())) {
                view.post {
                    (currentFocus as? AppCompatEditText)?.let { input ->
                        input.requestRectangleOnScreen(android.graphics.Rect(0, 0, input.width, input.height), true)
                    }
                }
            }
            insets
        }
        if (!InputFootprints.isAvailable) {
            page(R.string.words_detail)
            label(getString(R.string.words_unavailable))
            return
        }
        learningGeneration = store.learning.generation
        meaningExpanded.addAll(savedInstanceState?.getStringArrayList("meaningExpanded").orEmpty())
        meaningRestoreScroll = savedInstanceState?.getInt("meaningScroll", 0)
        action { renderMeaning() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putStringArrayList("meaningExpanded", ArrayList(meaningExpanded))
        outState.putInt("meaningScroll", meaningRestoreScroll ?: meaningScroll?.scrollY ?: 0)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        // Returning from「我的单词」等页面：收藏/学习标记可能被改过，按代数重建详情页。
        if (pageEpoch > 0 && InputFootprints.isAvailable && learningGeneration != store.learning.generation) {
            learningGeneration = store.learning.generation
            action { renderMeaning() }
        }
    }

    override fun onStop() {
        speech.stop()
        super.onStop()
    }

    override fun onDestroy() {
        journalSheet?.dismiss()
        speech.close()
        super.onDestroy()
    }

    private var pageToolbar: Toolbar? = null
    private var pageScroll: ScrollView? = null

    private fun page(title: Int) {
        if (InputFootprints.isAvailable) learningGeneration = store.learning.generation
        pageEpoch++
        meaningBinding = null
        meaningScroll = null
        pageScroll = null
        pageToolbar = null
        speech.clearBindings()
        root.removeAllViews()
        root.requestFocus()
        WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
        val toolbar = Toolbar(this).apply {
            setTitle(title)
            setTitleTextColor(color(R.color.keywords_cocoa))
            navigationIcon = DrawerArrowDrawable(this@WordLearningActivity).apply {
                progress = 1f
                color = color(R.color.keywords_cocoa)
            }
            navigationContentDescription = getString(R.string.words_back)
            setNavigationOnClickListener {
                onBackPressedDispatcher.onBackPressed()
            }
        }
        pageToolbar = toolbar
        root.addView(toolbar, LinearLayout.LayoutParams(-1, dp(56)))
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), dp(28))
        }
        root.addView(
            ScrollView(this).apply {
                isFillViewport = true
                addView(content, ViewGroup.LayoutParams(-1, -2))
            },
            LinearLayout.LayoutParams(-1, 0, 1f),
        )
        pageScroll = root.getChildAt(1) as? ScrollView
    }

    private fun label(value: CharSequence, size: Float = 15f, emphasis: Boolean = false, centered: Boolean = false): TextView = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color(if (emphasis) R.color.keywords_cocoa else R.color.keywords_cocoa_secondary))
        if (emphasis) setTypeface(typeface, Typeface.BOLD)
        if (centered) gravity = Gravity.CENTER
        content.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
    }

    private fun button(title: String, primary: Boolean = false, clicked: () -> Unit): AppCompatButton = AppCompatButton(this).apply {
        text = title
        isAllCaps = false
        textSize = 15f
        minHeight = dp(48)
        minimumWidth = 0
        stateListAnimator = null
        elevation = 0f
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = RippleDrawable(
            ColorStateList.valueOf(color(R.color.keywords_divider)),
            GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(color(if (primary) R.color.keywords_honey else R.color.keywords_segment_surface))
            },
            null,
        )
        ViewCompat.setBackgroundTintList(this, null)
        setTextColor(color(if (primary) R.color.keywords_on_honey else R.color.keywords_cocoa))
        setOnClickListener { if (!busy) clicked() }
        content.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    /** A reading action, not another full-width card inside the definition. */
    private fun readingAction(title: String, clicked: () -> Unit): AppCompatButton = button(title, clicked = clicked).apply {
        background = null
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(0, dp(8), 0, dp(8))
        setTextColor(color(R.color.learning_link_ink))
    }

    private fun pronunciation(phonetic: String?, english: String): TextView = pronunciation(phonetic) { english }

    private fun pronunciation(phonetic: String?, english: () -> String): TextView {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            isBaselineAligned = false
        }
        val spelling = TextView(this).apply {
            text = phonetic.orEmpty()
            textSize = 16f
            setTextColor(color(R.color.keywords_cocoa_secondary))
        }
        row.addView(spelling, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(speech.controls(compact = true, flat = true) { english() }, LinearLayout.LayoutParams(-2, -2))
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        return spelling
    }

    private fun sectionHeading(title: String) = label(title, 13f, true).apply {
        setTextColor(color(R.color.learning_word_ink))
        setPadding(0, dp(16), 0, 0)
    }

    private fun showJournalSheet(sheet: SentenceSheet) {
        journalSheet?.dismiss()
        journalSheet = sheet
        sheet.setOnDismissListener { if (journalSheet === sheet) journalSheet = null }
        sheet.show()
    }

    private suspend fun renderMeaning() {
        page(R.string.words_detail)
        val chinese = intent.getStringExtra(EXTRA_CHINESE).orEmpty().trim()
        val requestedEnglish = displaySavedEnglish(intent.getStringExtra(EXTRA_ENGLISH).orEmpty())
        val requestedSource = intent.getStringExtra(EXTRA_SOURCE).takeIf { it in setOf("cloud", "import") } ?: "offline"
        val saved = requestedEnglish?.let { learning.find(chinese, it) }
        val english = saved?.displayEnglish ?: requestedEnglish
        val phonetic = saved?.phonetic ?: intent.getStringExtra(EXTRA_PHONETIC)
        val pos =
            intent.getStringExtra(EXTRA_POS)
                ?: withContext(Dispatchers.IO) {
                    com.osfans.trime.ime.candidates.bilingual.OfflineCandidateTranslationRepository
                        .lookup(chinese)?.translation?.let { com.osfans.trime.data.translation.splitTranslationPos(it).pos }
                }
        val word = label(english ?: chinese, 44f, emphasis = true).apply {
            tag = "learning.detail.word"
            setTextColor(color(R.color.learning_word_ink))
        }
        if (english != null && pos != null) {
            word.text = com.osfans.trime.ime.candidates.bilingual.posTranslationSpan(pos, english, color(R.color.learning_word_ink))
        }
        if (english == null) {
            label(getString(R.string.words_no_meaning), 20f, true)
            label(getString(R.string.words_no_meaning_hint))
            return
        }
        val binding = MeaningBinding(
            pageEpoch,
            learningGeneration,
            chinese,
            english,
            phonetic,
            saved?.source ?: requestedSource,
            saved,
            store.isFavorite(chinese),
        )
        meaningBinding = binding
        binding.word = word
        val phoneticLabel = pronunciation(phonetic) { binding.english }
        label(chinese, 24f, emphasis = true).apply {
            tag = "learning.detail.meaning"
            setTextColor(color(R.color.learning_meaning_ink))
        }
        val scroll = pageScroll ?: return
        meaningScroll = scroll
        scroll.tag = "learning.detail.scroll"
        val toolbar = pageToolbar ?: return
        binding.more = toolbar.menu.add(R.string.reading_more).apply {
            setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                showMeaningMore(binding)
                true
            }
        }
        val references = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(references, LinearLayout.LayoutParams(-1, -2))
        references.tag = "learning.detail.references"
        // Actions are outside the reading ScrollView. A late dictionary result,
        // an expansion or a long example cannot move them down the document.
        val reading = content
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            tag = "learning.detail.actions"
            setPadding(dp(20), dp(8), dp(20), dp(12))
        }
        content = footer
        binding.favoriteButton = button("") { toggleMeaningFavorite(binding) }.apply { tag = "learning.detail.favorite" }
        binding.favoriteButton.minHeight = dp(56)
        binding.favoriteButton.minimumHeight = dp(56)
        binding.favoriteButton.layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        root.addView(footer, LinearLayout.LayoutParams(-1, -2))
        content = reading
        updateMeaningActions(binding)
        lifecycleScope.launch {
            val entry = com.osfans.trime.data.footprints.StudyLexicon.lookup(this@WordLearningActivity, english)
            if (meaningIsCurrent(binding)) {
                if (phonetic.isNullOrBlank()) phoneticLabel.text = entry?.phonetic.orEmpty()
                renderReferences(references, entry, chinese)
                // Restoring before the references are measured would clamp a saved
                // reading position to the initially short, empty document.
                val restore = meaningRestoreScroll
                references.doOnNextLayout {
                    if (meaningIsCurrent(binding)) {
                        if (restore != null) scroll.scrollTo(0, restore)
                        meaningRestoreScroll = null
                        references.tag = "learning.detail.references.ready"
                    }
                }
                references.requestLayout()
            }
        }
    }

    private fun meaningIsCurrent(binding: MeaningBinding) = meaningBinding === binding &&
        pageEpoch == binding.epoch && binding.generation == learning.generation && !isFinishing

    private fun meaningSource(source: String) = getString(
        when (source) {
            "cloud" -> R.string.words_source_cloud
            "import" -> R.string.words_source_import
            else -> R.string.words_source_offline
        },
    )

    private fun updateMeaningActions(binding: MeaningBinding) {
        if (binding.word.text.toString() != binding.english) {
            meaningScroll?.let { scroll ->
                val position = scroll.scrollY
                scroll.doOnNextLayout { if (meaningIsCurrent(binding)) scroll.scrollTo(0, position) }
            }
            binding.word.text = binding.english
        }
        binding.favoriteButton.setText(if (binding.favorite) R.string.input_footprints_remove_favorite else R.string.input_footprints_add_favorite)
    }

    /** One atomic, generation-checked write; no optimistic toggle or page rebuild. */
    private fun mutateMeaning(binding: MeaningBinding, extraControls: List<View> = emptyList(), succeeded: () -> Unit = {}, write: suspend () -> Unit) {
        if (busy || !meaningIsCurrent(binding)) return
        busy = true
        val controls = listOf(binding.favoriteButton) + extraControls
        controls.forEach { it.isEnabled = false }
        binding.more.isEnabled = false
        lifecycleScope.launch {
            try {
                val updated = store.database.withTransaction {
                    check(binding.generation == learning.generation)
                    write()
                    check(binding.generation == learning.generation)
                    learning.find(binding.chinese, binding.english) to store.isFavorite(binding.chinese)
                }
                if (meaningIsCurrent(binding)) {
                    binding.saved = updated.first
                    binding.legacyFavorite = updated.second
                    updateMeaningActions(binding)
                    succeeded()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (meaningIsCurrent(binding)) toast(R.string.words_error)
            } finally {
                busy = false
                if (meaningIsCurrent(binding)) {
                    controls.forEach { it.isEnabled = true }
                    binding.more.isEnabled = true
                }
            }
        }
    }

    private fun toggleMeaningFavorite(binding: MeaningBinding) {
        val favorite = binding.favorite
        val save = {
            mutateMeaning(binding) {
                learning.saveMeaning(binding.chinese, binding.english, binding.phonetic, binding.source, favorite = !favorite, generation = binding.generation)
                if (favorite && binding.legacyFavorite) store.setFavorite(binding.chinese, false, System.currentTimeMillis())
            }
        }
        if (favorite) save() else confirmMeaning(binding, R.string.words_confirm_save, save = save)
    }

    private fun confirmMeaning(binding: MeaningBinding, title: Int, save: () -> Unit) {
        if (busy || !meaningIsCurrent(binding) || journalSheet?.isShowing == true) return
        showJournalSheet(
            SentenceSheet(this, getString(title)).apply {
                description("${binding.english}\n${binding.chinese}")
                description("${meaningSource(binding.source)}\n${getString(R.string.reading_save_local)}")
                action(getString(android.R.string.ok), true, save)
                action(getString(android.R.string.cancel))
            },
        )
    }

    private fun showMeaningMore(binding: MeaningBinding) {
        if (busy || !meaningIsCurrent(binding) || journalSheet?.isShowing == true) return
        showJournalSheet(
            SentenceSheet(this, getString(R.string.reading_more)).apply {
                description(meaningSource(binding.source))
                if (binding.saved != null) action(getString(R.string.words_correct_case)) { editMeaningCase(binding) }
                action(getString(R.string.sentences_close))
            },
        )
    }

    private fun editMeaningCase(binding: MeaningBinding) {
        if (busy || !meaningIsCurrent(binding)) return
        val edit = AppCompatEditText(this).apply {
            tag = "learning.detail.case.input"
            setText(binding.english)
            textSize = 24f
            minHeight = dp(56)
            setTextColor(color(R.color.keywords_cocoa))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setSelectAllOnFocus(true)
        }
        val sheet = SentenceSheet(this, getString(R.string.words_correct_case)).apply {
            description(getString(R.string.words_correct_case_hint))
            body.addView(edit, LinearLayout.LayoutParams(-1, -2))
        }
        val previous = content
        content = sheet.body
        lateinit var save: AppCompatButton
        save = button(getString(android.R.string.ok), true) {
            val value = edit.text.toString()
            if (normalizeSavedEnglish(value) != normalizeSavedEnglish(binding.english)) {
                edit.error = getString(R.string.words_correct_case_hint)
            } else {
                mutateMeaning(binding, listOf(save, edit), { sheet.dismiss() }) {
                    learning.correctCase(binding.chinese, binding.english, value, binding.generation)
                }
            }
        }.apply { tag = "learning.detail.case.save" }
        content = previous
        sheet.action(getString(android.R.string.cancel))
        showJournalSheet(sheet)
    }

    private fun renderExample(example: com.osfans.trime.data.footprints.StudyExample, terms: List<String> = emptyList(), meaning: String = "") {
        val previous = content
        val pair = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, 0)
            tag = "learning.reading.example"
        }
        previous.addView(pair, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        content = pair
        fun highlighted(text: String, matches: List<IntRange>): CharSequence = android.text.SpannableString(text).apply {
            matches.forEach { range ->
                setSpan(android.text.style.StyleSpan(Typeface.BOLD), range.first, range.last + 1, 0)
                setSpan(android.text.style.BackgroundColorSpan(color(R.color.keywords_honey)), range.first, range.last + 1, 0)
                setSpan(android.text.style.ForegroundColorSpan(color(R.color.keywords_on_honey)), range.first, range.last + 1, 0)
            }
        }
        val englishRanges = com.osfans.trime.data.footprints.studyHighlightRanges(example.english, terms)
        label(highlighted(example.english, englishRanges), 20f).apply {
            setTextColor(color(R.color.keywords_cocoa))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        val chineseRanges = if (englishRanges.isNotEmpty()) com.osfans.trime.data.footprints.studyHighlightRanges(example.chinese, com.osfans.trime.data.footprints.studyChineseTerm(meaning), false) else emptyList()
        label(highlighted(example.chinese, chineseRanges), 17f).apply { setLineSpacing(dp(2).toFloat(), 1f) }
        content = previous
        label("Tatoeba · ${example.englishAuthor} / ${example.chineseAuthor} · ${example.license}", 11f).apply {
            val links = android.text.SpannableString(text)
            val enStart = "Tatoeba · ".length
            val zhStart = enStart + example.englishAuthor.length + 3
            links.setSpan(android.text.style.URLSpan("https://tatoeba.org/en/sentences/show/${example.englishId}"), enStart, enStart + example.englishAuthor.length, 0)
            links.setSpan(android.text.style.URLSpan("https://tatoeba.org/en/sentences/show/${example.chineseId}"), zhStart, zhStart + example.chineseAuthor.length, 0)
            links.setSpan(android.text.style.URLSpan("https://creativecommons.org/licenses/by/2.0/fr/"), text.length - example.license.length, text.length, 0)
            text = links
            setLinkTextColor(color(R.color.keywords_cocoa_secondary))
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
            minHeight = dp(48)
        }
    }

    private fun renderReferences(target: LinearLayout, entry: com.osfans.trime.data.footprints.StudyWord?, meaning: String) {
        val previous = content
        content = target
        if (entry == null) {
            sectionHeading(getString(R.string.learning_other_meanings))
            label(getString(R.string.learning_missing))
        } else {
            sectionHeading(getString(R.string.learning_examples))
            val terms = com.osfans.trime.data.footprints.studyEnglishTerms(entry.word, entry)
            if (entry.examples.isEmpty()) label(getString(R.string.learning_missing)) else renderExample(entry.examples.first(), terms, meaning)
            sectionHeading(getString(R.string.learning_other_meanings))
            fun meanings(values: List<String>) {
                values.forEach { value ->
                    val text = android.text.SpannableString(value)
                    Regex("(?m)^(?:n|v|vt|vi|adj|adv|prep|pron|conj|interj|art)\\.").findAll(value).forEach { match ->
                        text.setSpan(android.text.style.ForegroundColorSpan(color(R.color.learning_word_ink)), match.range.first, match.range.last + 1, 0)
                        text.setSpan(android.text.style.StyleSpan(Typeface.BOLD), match.range.first, match.range.last + 1, 0)
                    }
                    label(text, 18f).apply {
                        setTextColor(color(R.color.keywords_cocoa))
                        setLineSpacing(dp(3).toFloat(), 1f)
                    }
                }
            }
            if (entry.meanings.isEmpty()) label(getString(R.string.learning_missing)) else meanings(entry.meanings.take(3))
            if (entry.meanings.size > 3) {
                readingDisclosure("meanings", R.string.learning_expand, R.string.reading_collapse_meanings) { meanings(entry.meanings.drop(3)) }
            }
            if (entry.definition.isNotBlank()) {
                readingDisclosure("definition", R.string.learning_english_definitions) { label(entry.definition, 17f) }
            }
            if (entry.examples.size > 1) {
                readingDisclosure("examples", R.string.reading_more_examples) {
                    entry.examples.drop(1).forEach { renderExample(it, terms, meaning) }
                }
            }
            readingDisclosure("forms", R.string.learning_forms) {
                val names = mapOf("p" to "过去式", "d" to "过去分词", "i" to "现在分词", "3" to "第三人称", "r" to "比较级", "t" to "最高级", "s" to "复数", "0" to "原形")
                val forms = entry.forms.mapNotNull { form ->
                    val parts = form.split(':', limit = 2)
                    if (parts.size == 2) names[parts[0]]?.let { "$it  ${parts[1]}" } else null
                }
                label(forms.joinToString("\n").ifBlank { getString(R.string.learning_missing) })
            }
            readingAction("ECDICT · MIT · 资料来源") {
                val notice = assets.open("learning/NOTICE.txt").bufferedReader().use { it.readText() }
                val license = assets.open("learning/ECDICT-LICENSE.txt").bufferedReader().use { it.readText() }
                showJournalSheet(
                    SentenceSheet(this, "ECDICT · MIT").apply {
                        description("$notice\n\n$license")
                        action(getString(R.string.sentences_close), true)
                    },
                )
            }.apply {
                textSize = 12f
                setTextColor(color(R.color.keywords_cocoa_secondary))
            }
        }
        content = previous
    }

    private fun readingDisclosure(key: String, title: Int, expandedTitle: Int = title, render: () -> Unit) {
        val parent = content
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            tag = "learning.detail.panel.$key"
            visibility = if (key in meaningExpanded) View.VISIBLE else View.GONE
        }
        lateinit var toggle: AppCompatButton
        fun update() {
            val expanded = key in meaningExpanded
            panel.visibility = if (expanded) View.VISIBLE else View.GONE
            val label = getString(if (expanded) expandedTitle else title)
            toggle.text = "$label   ${if (expanded) "−" else "+"}"
            toggle.contentDescription = getString(R.string.reading_section_state, label, getString(if (expanded) R.string.reading_collapse else R.string.reading_expand))
            toggle.isSelected = expanded
        }
        toggle = readingAction("") {
            if (!meaningExpanded.add(key)) meaningExpanded.remove(key)
            update()
        }.apply { tag = "learning.detail.section.$key" }
        parent.addView(panel, LinearLayout.LayoutParams(-1, -2))
        content = panel
        render()
        content = parent
        update()
    }

    private fun action(block: suspend () -> Unit) {
        if (busy) return
        if (learningGeneration != store.learning.generation) return
        busy = true
        lifecycleScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                toast(R.string.words_error)
            } finally {
                busy = false
            }
        }
    }

    private fun color(id: Int): Int = ContextCompat.getColor(this, id)
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        internal fun taskText(context: Context, summary: com.osfans.trime.data.footprints.WordTaskSummary): String = when {
            summary.active != null -> context.getString(R.string.words_resume, summary.active.cards.size)
            summary.quickCount > 0 -> context.getString(R.string.words_review_count, summary.quickCount)
            summary.learningCount == 0 -> context.getString(R.string.words_empty_learning_hint)
            summary.nextReviewAt != null -> context.getString(R.string.words_next_review, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(summary.nextReviewAt)))
            else -> context.getString(R.string.words_review_empty)
        }

        private const val EXTRA_CHINESE = "words.chinese"
        private const val EXTRA_ENGLISH = "words.english"
        private const val EXTRA_PHONETIC = "words.phonetic"
        private const val EXTRA_SOURCE = "words.source"
        private const val EXTRA_POS = "words.pos"

        fun openMeaning(
            context: Context,
            chinese: String,
            english: String?,
            phonetic: String?,
            source: String,
            pos: String? = null,
        ) {
            context.startActivity(
                Intent(context, WordLearningActivity::class.java)
                    .putExtra(EXTRA_CHINESE, chinese).putExtra(EXTRA_ENGLISH, english)
                    .putExtra(EXTRA_PHONETIC, phonetic).putExtra(EXTRA_SOURCE, source)
                    .putExtra(EXTRA_POS, pos)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }

        internal fun statusText(context: Context, word: SavedWordEntity, now: Long = System.currentTimeMillis()): String = when {
            word.reviewCount == 0 -> context.getString(R.string.words_new)
            (word.nextReviewAt ?: Long.MAX_VALUE) <= now -> context.getString(R.string.words_due)
            else -> context.getString(
                if (word.stage >= 4) R.string.words_familiar else R.string.words_next_review,
                DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(word.nextReviewAt ?: now)),
            )
        }
    }
}
