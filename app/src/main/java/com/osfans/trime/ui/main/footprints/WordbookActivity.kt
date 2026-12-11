package com.osfans.trime.ui.main.footprints

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.graphics.drawable.DrawerArrowDrawable
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.osfans.trime.R
import com.osfans.trime.data.footprints.BUILTIN_BOOK_PREFIX
import com.osfans.trime.data.footprints.BuiltinWordbooks
import com.osfans.trime.data.footprints.HIGHLIGHT_BOOK_PREFIX
import com.osfans.trime.data.footprints.HIGHLIGHT_NONE
import com.osfans.trime.data.footprints.HighlightSelection
import com.osfans.trime.data.footprints.ImportPreview
import com.osfans.trime.data.footprints.ImportWord
import com.osfans.trime.data.footprints.InputFootprints
import com.osfans.trime.data.footprints.WordImport
import com.osfans.trime.data.footprints.WordbookEntity
import com.osfans.trime.data.footprints.WordbookHighlightColors
import com.osfans.trime.data.footprints.normalizeSavedEnglish
import com.osfans.trime.data.footprints.parseHighlightSelection
import com.osfans.trime.data.footprints.shouldSeedBuiltinWordbooks
import com.osfans.trime.data.footprints.validLearningMeaning
import com.osfans.trime.data.prefs.AppPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class WordbookActivity : AppCompatActivity() {
    internal class State : ViewModel() {
        var screen = "home"
        var bookId: String? = null
        var page = 0
        var search = ""
        var bookMode = WordbookViewMode.BROWSE
        var busy = false
        var message = ""
        var generation = -1L
        var raw: String? = null
        var paste = ""
        var csv = true
        var swapped = false
        var preview: ImportPreview? = null
        var existing = emptySet<Pair<String, String>>()
        var catalog: BuiltinWordbooks? = null
        var draftId = UUID.randomUUID().toString()
        val changes = MutableStateFlow(0)
    }
    private val state by lazy { ViewModelProvider(this)[State::class.java] }
    private val store get() = InputFootprints.store.wordbooks
    private val draft get() = File(cacheDir, "word-import-${state.draftId}.csv")
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private var renderJob: kotlinx.coroutines.Job? = null
    private val pick = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            task {
                state.preview = null
                state.raw = null
                draft.delete()
                val raw = requireNotNull(contentResolver.openInputStream(uri)).use(WordImport::read)
                state.csv = true
                state.raw = raw
                draft.writeText(raw, Charsets.UTF_8)
                preparePreview()
            }
        }
    }
    private val template = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            task {
                requireNotNull(contentResolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { it.write("english,chinese,phonetic\r\nhello,你好,\r\nworld,世界,\r\n") }
                state.message = getString(R.string.wordbooks_done)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppCompatDelegate.setDefaultNightMode(
            when (AppPrefs.defaultInstance().advanced.uiMode.getValue()) {
                AppPrefs.Advanced.UiMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                AppPrefs.Advanced.UiMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
                else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            },
        )
        super.onCreate(savedInstanceState)
        if (!InputFootprints.isAvailable) {
            finish()
            return
        }
        if (state.generation < 0) {
            state.generation = savedInstanceState?.getLong("generation", store.generation) ?: store.generation
            savedInstanceState?.let {
                state.screen = it.getString("screen", "home")
                state.bookId = it.getString("book")
                state.page = it.getInt("page")
                state.search = it.getString("search", "")
                state.bookMode = wordbookViewMode(it.getString("bookMode"))
                state.draftId = it.getString("draft", state.draftId)
                state.csv = it.getBoolean("csv", true)
                state.swapped = it.getBoolean("swapped")
            }
            if (savedInstanceState == null && intent.getBooleanExtra("import", false)) state.screen = "import"
        }
        enableEdgeToEdge()
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            setBackgroundColor(color(R.color.keywords_page_background))
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        onBackPressedDispatcher.addCallback(this) { back() }
        lifecycleScope.launch { state.changes.collect { render() } }
        if (state.preview == null && draft.isFile && state.screen in setOf("preview", "errors")) {
            task {
                state.raw = draft.inputStream().use(WordImport::read)
                preparePreview()
            }
        }
    }
    override fun onResume() {
        super.onResume()
        if (InputFootprints.isAvailable && state.generation >= 0 && state.generation != store.generation && !state.busy) {
            state.generation = store.generation
            state.screen = "home"
            state.bookId = null
            state.bookMode = WordbookViewMode.BROWSE
            state.raw = null
            state.preview = null
            draft.delete()
            state.message = getString(R.string.wordbooks_stale)
            state.changes.value++
        } else if (::root.isInitialized) {
            // 第一次进这一页把三本内置词书落库成普通词本；task 自带「正在处理」遮罩。
            if (shouldSeedBuiltinWordbooks(
                    AppPrefs.defaultInstance().candidates.builtinWordbooksSeededGeneration.getValue(),
                    InputFootprints.store.learning.generation,
                )
            ) {
                task { seedBuiltinWordbooks() }
            } else {
                // Details can change favourite/learning flags without a restore generation change.
                render()
            }
        }
    }
    override fun onSaveInstanceState(out: Bundle) {
        out.putString("screen", state.screen)
        out.putString("book", state.bookId)
        out.putInt("page", state.page)
        out.putString("search", state.search)
        out.putString("bookMode", state.bookMode.name)
        out.putString("draft", state.draftId)
        out.putBoolean("csv", state.csv)
        out.putBoolean("swapped", state.swapped)
        out.putLong("generation", state.generation)
        super.onSaveInstanceState(out)
    }
    override fun onDestroy() {
        if (isFinishing && !state.busy) draft.delete()
        super.onDestroy()
    }
    private fun back() {
        if (state.busy) return
        if (state.screen == "book" && state.bookMode != WordbookViewMode.BROWSE) {
            state.bookMode = WordbookViewMode.BROWSE
            render()
            return
        }
        if (state.screen == "home") finish() else show(if (state.screen == "errors") "preview" else "home")
    }
    private fun show(screen: String, book: String? = state.bookId) {
        state.screen = screen
        state.bookId = book
        state.page = 0
        state.search = ""
        state.bookMode = WordbookViewMode.BROWSE
        state.message = ""
        render()
    }
    private fun render() {
        if (!::root.isInitialized) return
        renderJob?.cancel()
        renderJob = lifecycleScope.launch {
            root.removeAllViews()
            root.requestFocus()
            androidx.core.view.WindowCompat.getInsetsController(window, root).hide(WindowInsetsCompat.Type.ime())
            val title = when (state.screen) {
                "import", "preview", "errors" -> R.string.wordbooks_import
                else -> R.string.wordbooks_title
            }
            root.addView(
                Toolbar(this@WordbookActivity).apply {
                    setTitle(title)
                    setTitleTextColor(color(R.color.keywords_cocoa))
                    navigationIcon = DrawerArrowDrawable(this@WordbookActivity).apply {
                        progress = 1f
                        color = color(R.color.keywords_cocoa)
                    }
                    navigationContentDescription = getString(R.string.words_back)
                    setNavigationOnClickListener { back() }
                },
                LinearLayout.LayoutParams(-1, dp(56)),
            )
            content = LinearLayout(this@WordbookActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(8), dp(16), dp(32))
            }
            root.addView(ScrollView(this@WordbookActivity).apply { addView(content) }, LinearLayout.LayoutParams(-1, 0, 1f))
            if (state.message.isNotBlank()) note(state.message).accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            if (state.busy) {
                note(getString(R.string.wordbooks_busy))
                return@launch
            }
            try {
                when (state.screen) {
                    "book" -> book()
                    "import" -> importPage()
                    "preview", "errors" -> preview()
                    else -> home()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note(getString(R.string.wordbooks_failed))
                button(R.string.wordbooks_home) { show("home") }
            }
        }
    }
    private suspend fun home() {
        button(getString(R.string.wordbooks_highlight_action, highlightName(AppPrefs.defaultInstance().candidates.highlightWordbook.getValue()))) { chooseHighlight() }
        note(getString(R.string.wordbooks_highlight_note))
        colorRow()
        button(R.string.wordbooks_import_book) { nameDialog(null, thenImport = true) }
        note(getString(R.string.wordbooks_existing_title))
        // 内置词书排在前，其余按创建时间
        store.dao.books().sortedWith(compareBy({ !it.id.startsWith(BUILTIN_BOOK_PREFIX) }, { it.createdAt })).forEach { book ->
            bookRow(book.name, rowCounts(book.id), manage = {
                chip(this, R.string.wordbooks_rename) { nameDialog(book) }
                chip(this, R.string.wordbooks_delete) {
                    confirm(R.string.wordbooks_delete, R.string.wordbooks_delete_note) {
                        task {
                            store.delete(book.id, state.generation)
                            state.screen = "home"
                            state.bookId = null
                        }
                    }
                }
            }) { show("book", book.id) }
        }
    }

    /** 现有词书一行：左侧名称＋说明（点开看词），右侧是重命名与删除。 */
    private fun bookRow(name: String, summary: String, manage: LinearLayout.() -> Unit = {}, open: () -> Unit) {
        val row = row(card(), horizontal = true)
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(column, LinearLayout.LayoutParams(0, -2, 1f))
        text(column, name, 16f, R.color.keywords_cocoa)
        text(column, summary, 13f, R.color.keywords_cocoa_secondary)
        row.isClickable = true
        row.setOnClickListener { if (!state.busy) open() }
        row.manage()
    }

    /** 首页那一行只报最有用的两个数，完整计数在详情页标题下。 */
    private suspend fun rowCounts(id: String?): String {
        val c = store.dao.counts(id, "", System.currentTimeMillis())
        return getString(R.string.wordbooks_row_counts, c.total, c.learning)
    }
    private suspend fun highlightName(selection: String): String = when (val parsed = parseHighlightSelection(selection)) {
        HighlightSelection.None -> getString(R.string.wordbooks_highlight_none)
        is HighlightSelection.Book -> store.dao.find(parsed.id)?.name
    } ?: getString(R.string.wordbooks_highlight_none)

    private suspend fun catalogData() = state.catalog ?: withContext(Dispatchers.IO) { BuiltinWordbooks.load(applicationContext) }.also { state.catalog = it }

    /** 三本内置词书落库成普通词本：只播一次；恢复备份换了 generation 后会补播（删掉的不复活，find 已挡）。 */
    private suspend fun seedBuiltinWordbooks() {
        val catalog = catalogData()
        catalog.books.forEach { book ->
            val id = "$BUILTIN_BOOK_PREFIX${book.id}"
            if (store.dao.find(id) == null) {
                store.importWords(id, catalog.entries(book), WordbookEntity(id, book.name, System.currentTimeMillis(), book.id), state.generation)
            }
        }
        AppPrefs.defaultInstance().candidates.builtinWordbooksSeededGeneration.setValue(InputFootprints.store.learning.generation)
    }

    private fun chooseHighlight() {
        lifecycleScope.launch {
            val options = buildList {
                add(getString(R.string.wordbooks_highlight_none) to HIGHLIGHT_NONE)
                store.dao.books().forEach { add(it.name to "$HIGHLIGHT_BOOK_PREFIX${it.id}") }
            }
            AlertDialog.Builder(this@WordbookActivity)
                .setTitle(R.string.wordbooks_highlight_chooser)
                .setItems(options.map { it.first }.toTypedArray()) { _, index ->
                    AppPrefs.defaultInstance().candidates.highlightWordbook.setValue(options[index].second)
                    render()
                }
                .setNegativeButton(R.string.learning_backup_cancel, null)
                .show()
        }
    }

    /** 高亮译词的颜色：5 个预置色块，选中的那个套一圈环。改完下一条候选就是新色。 */
    private fun colorRow() {
        val preference = AppPrefs.defaultInstance().candidates.highlightWordbookColor
        val selected = preference.getValue()
        val row = row(card(), horizontal = true)
        val label = TextView(this).apply {
            text = getString(R.string.wordbooks_highlight_color)
            textSize = 16f
            setTextColor(color(R.color.keywords_cocoa))
        }
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        for (index in 0 until WordbookHighlightColors.count) {
            val holder = FrameLayout(this)
            if (index == selected) holder.setBackgroundResource(R.drawable.keywords_highlight_swatch_selected)
            holder.addView(
                View(this).apply {
                    setBackgroundResource(R.drawable.keywords_highlight_swatch)
                    backgroundTintList = android.content.res.ColorStateList.valueOf(color(WordbookHighlightColors.colorRes(index)))
                    contentDescription = getString(R.string.wordbooks_highlight_color_pick, index + 1)
                    setOnClickListener {
                        preference.setValue(index)
                        render()
                    }
                },
                FrameLayout.LayoutParams(dp(28), dp(28), android.view.Gravity.CENTER),
            )
            row.addView(holder, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginStart = dp(4) })
        }
    }

    private suspend fun counts(id: String?): String {
        val c = store.dao.counts(id, "", System.currentTimeMillis())
        return getString(R.string.wordbooks_counts, c.total, c.learning, c.fresh, c.due)
    }
    private suspend fun book() {
        val id = state.bookId ?: return
        val b = if (id.isEmpty()) null else store.dao.find(id)
        if (id.isNotEmpty() && b == null) {
            state.screen = "home"
            home()
            return
        }
        val deleting = state.bookMode == WordbookViewMode.MANAGE
        heading(b?.name ?: getString(R.string.wordbooks_ungrouped), counts(id))
        // 添加／删除单词是这一页仅有的两项管理动作，放在列表上方（放页尾要点很久，已明确否决）。
        if (id.isNotEmpty()) {
            val actions = row(card(), horizontal = true)
            chip(actions, R.string.wordbooks_word_add) { addWordDialog(id) }
            chip(actions, if (deleting) R.string.wordbooks_word_delete_cancel else R.string.wordbooks_word_delete) {
                state.bookMode = if (deleting) WordbookViewMode.BROWSE else WordbookViewMode.MANAGE
                render()
            }
        }
        if (deleting) note(getString(R.string.wordbooks_word_delete_note))
        searchRow()
        val total = store.dao.counts(id, state.search, System.currentTimeMillis()).total
        state.page = state.page.coerceAtMost(((total - 1).coerceAtLeast(0)) / 50)
        val rows = store.dao.page(id, state.search, 50, state.page * 50)
        if (rows.isEmpty()) {
            note(getString(R.string.wordbooks_no_words))
        } else {
            val list = card()
            rows.forEachIndexed { index, word ->
                wordRow(
                    list,
                    "${word.displayEnglish.ifBlank { word.english }} · ${word.chinese}",
                    index == 0,
                    if (deleting && id.isNotEmpty()) {
                        { confirm(R.string.wordbooks_word_delete, R.string.wordbooks_word_delete_note) { task { store.deleteWord(id, word.chinese, word.english, state.generation) } } }
                    } else {
                        null
                    },
                ) { WordLearningActivity.openMeaning(this@WordbookActivity, word.chinese, word.displayEnglish, word.phonetic, word.source) }
            }
        }
        pager(total)
    }

    private fun addWordDialog(bookId: String) {
        val english = wordDialogField(R.string.wordbooks_new_english)
        val chinese = wordDialogField(R.string.wordbooks_new_chinese)
        val phonetic = wordDialogField(R.string.wordbooks_new_phonetic)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        listOf(english, chinese, phonetic).forEach { box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }) }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.wordbooks_word_add)
            .setView(box)
            .setNegativeButton(R.string.learning_backup_cancel, null)
            .setPositiveButton(R.string.learning_backup_confirm, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val en = english.text.toString().trim()
                val zh = chinese.text.toString().trim()
                val bad = normalizeSavedEnglish(en) == null || !validLearningMeaning(zh)
                if (bad) {
                    english.error = getString(R.string.wordbooks_word_invalid)
                    chinese.error = getString(R.string.wordbooks_word_invalid)
                    return@setOnClickListener
                }
                dialog.dismiss()
                task {
                    store.importWords(bookId, listOf(ImportWord(en, zh, phonetic.text.toString().trim().ifBlank { null })), generation = state.generation)
                    state.message = getString(R.string.wordbooks_done)
                }
            }
        }
        dialog.show()
    }

    private fun wordDialogField(hint: Int) = EditText(this).apply {
        this.hint = getString(hint)
        isSingleLine = true
        textSize = 16f
        setTextColor(color(R.color.keywords_cocoa))
        setHintTextColor(color(R.color.keywords_cocoa_secondary))
    }

    private suspend fun importPage() {
        note(getString(R.string.wordbooks_import_note))
        val target = state.bookId?.let { store.dao.find(it) }
        heading(target?.name ?: getString(R.string.wordbooks_need_target), getString(R.string.wordbooks_choose_target))
        button(R.string.wordbooks_choose_target) { chooseTarget() }
        button(R.string.wordbooks_create) { nameDialog(null) }
        if (target == null) return
        button(R.string.wordbooks_pick_csv) { pick.launch(arrayOf("text/csv", "text/plain", "application/octet-stream", "application/vnd.ms-excel")) }
        button(R.string.wordbooks_template) { template.launch("haohao-words-template.csv") }
        button(if (state.swapped) R.string.wordbooks_order_zh else R.string.wordbooks_order_en) {
            state.swapped = !state.swapped
            render()
        }
        val paste = input(getString(R.string.wordbooks_paste_hint), state.paste, true)
        paste.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                state.paste = s.toString()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        button(R.string.wordbooks_paste_preview) {
            task {
                state.csv = false
                state.raw = state.paste
                draft.writeText(state.paste, Charsets.UTF_8)
                preparePreview()
            }
        }
    }
    private fun chooseTarget() {
        lifecycleScope.launch {
            val books = store.dao.books()
            if (books.isEmpty()) {
                nameDialog(null)
                return@launch
            }
            AlertDialog.Builder(this@WordbookActivity).setTitle(R.string.wordbooks_choose_target).setItems(books.map { it.name }.toTypedArray()) { _, index ->
                state.bookId = books[index].id
                render()
            }.setNegativeButton(R.string.learning_backup_cancel, null).show()
        }
    }
    private suspend fun preparePreview() {
        state.preview = null
        state.preview = WordImport.preview(requireNotNull(state.raw), if (state.csv) ',' else '\t', state.swapped)
        state.existing = InputFootprints.store.learning.savedWords().map { it.chinese to it.english }.toSet()
        state.screen = "preview"
        state.page = 0
    }
    private suspend fun preview() {
        val p = state.preview ?: run {
            state.screen = "import"
            importPage()
            return
        }
        val target = state.bookId?.let { store.dao.find(it) } ?: run {
            state.screen = "import"
            importPage()
            return
        }
        heading(target.name, getString(R.string.wordbooks_import_target, target.name))
        if (state.screen == "errors") {
            note(getString(R.string.wordbooks_invalid))
            p.issues.drop(state.page * 50).take(50).forEach { issue ->
                val id = when (issue.reason) {
                    "english" -> R.string.wordbooks_error_english
                    "chinese" -> R.string.wordbooks_error_chinese
                    "phonetic" -> R.string.wordbooks_error_phonetic
                    else -> R.string.wordbooks_error_columns
                }
                note(getString(R.string.wordbooks_invalid_line, issue.line, getString(id)))
            }
            pager(p.issues.size)
            button(R.string.wordbooks_preview) { show("preview") }
            return
        }
        val existing = p.words.count { (it.chinese to normalizeSavedEnglish(it.english)) in state.existing }
        note(getString(R.string.wordbooks_preview_counts, p.words.size - existing, existing, p.duplicates, p.issues.size))
        button(if (state.swapped) R.string.wordbooks_order_zh else R.string.wordbooks_order_en) {
            task {
                state.swapped = !state.swapped
                preparePreview()
            }
        }
        if (p.words.isNotEmpty()) {
            val list = card()
            p.words.drop(state.page * 50).take(50).forEachIndexed { index, word ->
                val line = listRow(list, index == 0)
                text(line, "${word.english} · ${word.chinese}", 16f, R.color.keywords_cocoa)
                if ((word.chinese to normalizeSavedEnglish(word.english)) in state.existing) {
                    text(line, getString(R.string.wordbooks_existing), 13f, R.color.keywords_cocoa_secondary)
                }
            }
        }
        pager(p.words.size)
        if (p.issues.isNotEmpty()) button(R.string.wordbooks_invalid) { show("errors") }
        if (p.words.isNotEmpty()) {
            button(R.string.wordbooks_confirm_import) {
                confirm(R.string.wordbooks_confirm_import, R.string.wordbooks_import_confirm_note) {
                    task {
                        val added = store.importWords(target.id, p.words, generation = state.generation)
                        state.raw = null
                        state.preview = null
                        state.paste = ""
                        draft.delete()
                        state.screen = "book"
                        state.page = 0
                        state.bookMode = WordbookViewMode.BROWSE
                        state.message = getString(R.string.wordbooks_import_done, added)
                    }
                }
            }
        }
        button(R.string.learning_backup_cancel) {
            state.preview = null
            state.raw = null
            draft.delete()
            show("import")
        }
    }
    private fun pager(total: Int) {
        val row = row(card(), horizontal = true)
        if (state.page > 0) {
            chip(row, R.string.learning_weak_previous) {
                state.page--
                render()
            }
        }
        val label = TextView(this).apply {
            text = getString(R.string.wordbooks_page, state.page + 1, total)
            textSize = 13f
            setTextColor(color(R.color.keywords_cocoa_secondary))
            gravity = android.view.Gravity.CENTER
        }
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        if ((state.page + 1) * 50 < total) {
            chip(row, R.string.learning_weak_next) {
                state.page++
                render()
            }
        }
    }
    private fun nameDialog(book: WordbookEntity?, thenImport: Boolean = false) {
        val input = EditText(this).apply {
            hint = getString(R.string.wordbooks_name)
            setText(book?.name.orEmpty())
            isSingleLine = true
        }
        val dialog = AlertDialog.Builder(this).setTitle(
            when {
                book != null -> R.string.wordbooks_rename
                thenImport -> R.string.wordbooks_import_book
                else -> R.string.wordbooks_create
            },
        ).setView(input).setNegativeButton(R.string.learning_backup_cancel, null).setPositiveButton(R.string.learning_backup_confirm, null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.length > 40 || name.any(Char::isISOControl)) {
                    input.error = getString(R.string.wordbooks_name_error)
                    return@setOnClickListener
                }
                dialog.dismiss()
                task {
                    if (book == null) {
                        state.bookId = store.create(name, state.generation).id
                        state.bookMode = WordbookViewMode.BROWSE
                    } else {
                        store.rename(book.id, name, state.generation)
                    }
                    state.screen = if (thenImport || state.screen == "import") "import" else "book"
                    state.page = 0
                }
            }
        }
        dialog.show()
    }
    private fun confirm(title: Int, note: Int, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(note).setNegativeButton(R.string.learning_backup_cancel, null).setPositiveButton(R.string.learning_backup_confirm) { _, _ -> action() }.show()
    }
    private fun task(block: suspend () -> Unit) {
        if (state.busy) return
        state.busy = true
        render()
        state.viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.message = getString(
                    when {
                        e.message == "import_limit" -> R.string.wordbooks_limit
                        e.message == "stale_learning_write" -> R.string.wordbooks_stale
                        e.message?.startsWith("import_syntax") == true || e is java.nio.charset.CharacterCodingException -> R.string.wordbooks_syntax
                        else -> R.string.wordbooks_failed
                    },
                )
                if (state.preview == null && state.screen in setOf("preview", "errors")) state.screen = "import"
            } finally {
                state.busy = false
                state.changes.value++
            }
        }
    }

    // 设置页同款白卡：卡片只管底色与 16dp 左右内距，纵向留白挂在行上（14dp + 40dp 行高 = 68dp）。
    // 与 fragment_main.xml 同一套规则，这样页面看起来和输入设置、主题那些页一致。
    private fun card(): LinearLayout {
        val view = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.keywords_preference_card)
            setPadding(dp(16), 0, dp(16), 0)
        }
        content.addView(
            view,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(6)
                bottomMargin = dp(6)
            },
        )
        return view
    }
    private fun row(parent: LinearLayout, horizontal: Boolean = false, gap: Int = 14): LinearLayout {
        val view = LinearLayout(this).apply {
            orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            isBaselineAligned = false
            minimumHeight = dp(40)
            setBackgroundResource(R.drawable.keywords_row_background)
        }
        parent.addView(
            view,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(gap)
                bottomMargin = dp(gap)
            },
        )
        return view
    }
    private fun text(parent: LinearLayout, value: String, size: Float, colorRes: Int): TextView {
        val view = TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color(colorRes))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        parent.addView(view, LinearLayout.LayoutParams(-1, -2))
        return view
    }
    private fun heading(title: String, summary: String) {
        val row = row(card())
        text(row, title, 20f, R.color.keywords_cocoa).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }
        text(row, summary, 13f, R.color.keywords_cocoa_secondary)
    }
    private fun note(value: String): TextView {
        val view = TextView(this).apply {
            text = value
            textSize = 13f
            setTextColor(color(R.color.keywords_cocoa_secondary))
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        content.addView(
            view,
            LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
                topMargin = dp(2)
                bottomMargin = dp(10)
            },
        )
        return view
    }
    private fun button(id: Int, action: () -> Unit) = button(getString(id), action)
    private fun button(value: String, action: () -> Unit): TextView {
        val view = TextView(this).apply {
            text = value
            textSize = 16f
            setTextColor(color(R.color.keywords_cocoa))
            minHeight = dp(40)
            gravity = android.view.Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.keywords_row_background)
            isClickable = true
            setOnClickListener { if (!state.busy) action() }
        }
        card().addView(
            view,
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(14)
                bottomMargin = dp(14)
            },
        )
        return view
    }
    private fun chip(parent: LinearLayout, id: Int, action: () -> Unit): AppCompatButton {
        val view = AppCompatButton(this).apply {
            text = getString(id)
            isAllCaps = false
            textSize = 14f
            minHeight = dp(40)
            minWidth = dp(48)
            setPadding(dp(10), 0, dp(10), 0)
            setTextColor(color(R.color.keywords_segment_text))
            setBackgroundResource(R.drawable.keywords_segment_background)
            stateListAnimator = null
            elevation = 0f
            setOnClickListener { if (!state.busy) action() }
        }
        parent.addView(view, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        return view
    }
    private fun listRow(parent: LinearLayout, first: Boolean, horizontal: Boolean = false): LinearLayout {
        if (!first) {
            parent.addView(
                View(this).apply { setBackgroundColor(color(R.color.keywords_divider)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply {
                    marginStart = dp(10)
                    marginEnd = dp(10)
                },
            )
        }
        return row(parent, horizontal, 8)
    }
    private fun wordRow(parent: LinearLayout, title: String, first: Boolean, onDelete: (() -> Unit)?, onOpen: () -> Unit) {
        val row = listRow(parent, first, horizontal = true)
        val label = TextView(this).apply {
            text = title
            textSize = 16f
            contentDescription = title
            minHeight = dp(40)
            setTextColor(color(R.color.keywords_cocoa))
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        if (onDelete != null) {
            chip(row, R.string.delete, onDelete)
        } else {
            row.isClickable = true
            row.setOnClickListener { onOpen() }
        }
    }
    private fun searchRow() {
        val row = row(card(), horizontal = true)
        val field = field(getString(R.string.wordbooks_search), state.search, false)
        row.addView(field, LinearLayout.LayoutParams(0, -2, 1f))
        chip(row, R.string.wordbooks_search_action) {
            state.search = field.text.toString().trim()
            state.page = 0
            render()
        }
    }
    private fun input(hint: String, text: String, multiline: Boolean): EditText {
        val view = field(hint, text, multiline)
        row(card()).addView(view, LinearLayout.LayoutParams(-1, -2))
        return view
    }
    private fun field(hint: String, value: String, multiline: Boolean): EditText = EditText(this).apply {
        this.hint = hint
        setText(value)
        textSize = 16f
        setTextColor(color(R.color.keywords_cocoa))
        setHintTextColor(color(R.color.keywords_cocoa_secondary))
        isSingleLine = !multiline
        minHeight = dp(48)
        if (multiline) minLines = 3
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setBackgroundResource(R.drawable.keywords_search_background)
        setPadding(dp(12), dp(8), dp(12), dp(8))
    }
    private fun color(id: Int) = ContextCompat.getColor(this, id)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
}
