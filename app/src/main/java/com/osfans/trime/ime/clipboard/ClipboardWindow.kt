/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.paging.LoadState
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.viewpager2.widget.ViewPager2
import com.osfans.trime.R
import com.osfans.trime.data.db.ClipCategories
import com.osfans.trime.data.db.ClipboardHelper
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.FontManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.core.InlineTextEditor
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.core.categoryNameEditor
import com.osfans.trime.ime.keyboard.KeyboardWindow
import com.osfans.trime.ime.segments.SegmentsWindow
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.main.AppDialog
import com.osfans.trime.ui.main.ClipEditActivity
import com.osfans.trime.util.AppUtils
import com.osfans.trime.util.toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.views.recyclerview.verticalLayoutManager

class ClipboardWindow(private val initialTab: Int = 0) : BoardWindow.BarBoardWindow() {

    private val service: TrimeInputMethodService by di.instance()
    private val windowManager: BoardWindowManager by di.instance()
    private val theme: Theme by di.instance()

    private lateinit var clipboardLayout: ClipboardLayout
    private lateinit var clipboardPagesAdapter: ClipboardPagesAdapter

    private val prefs = AppPrefs.defaultInstance().clipboard
    private val clipboardReturnAfterPaste by prefs.clipboardReturnAfterPaste

    /** 分类筛选只属于常用语 tab（剪贴板的分类已按用户要求移除，2026-10-15）。 */
    private var collectionCategory: String? = null

    private var clipboardBeansSubmitJob: Job? = null
    private var collectionBeansSubmitJob: Job? = null
    private val pageStateJobs = mutableListOf<Job>()

    private val categoryNames: () -> List<String> get() = ClipCategories::list

    // factory 闭包读当前筛选值；换筛选后 adapter.refresh() 就会重建 PagingSource
    private val clipboardBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { ClipboardHelper.allBeans() }
    }
    private val collectionBeansPager by lazy {
        Pager(PagingConfig(pageSize = 16)) { CollectionHelper.beansInCategory(collectionCategory) }
    }

    private val filterUi by lazy {
        ClipboardFilterUi(
            context,
            onPick = { category -> pickCategory(category) },
            onAdd = { promptAddCategory() },
            onManage = { name -> promptManageCategory(name) },
        )
    }

    private val clipboardBeansAdapter by lazy {
        object : ClipboardAdapter(theme, categoryNames) {
            override fun onPaste(bean: DatabaseBean) {
                val text = bean.text ?: return
                service.commitText(text)
                if (clipboardReturnAfterPaste) {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            override fun onPin(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.pin(id) }
            }

            override fun onUnpin(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.unpin(id) }
            }

            override fun onEdit(id: Int) {
                AppUtils.launchClipEdit(context, id, ClipEditActivity.FROM_CLIPBOARD)
            }

            override fun onViewFullText(bean: DatabaseBean) {
                val text = bean.text ?: return
                showFullText(text)
            }

            override fun onShare(bean: DatabaseBean) {
                val text = bean.text ?: return
                launchTextSharing(text)
            }

            override fun onSegment(bean: DatabaseBean) {
                val text = bean.text ?: return
                windowManager.attachWindow(SegmentsWindow(text))
            }

            override fun onCollect(bean: DatabaseBean) {
                moveToPhrases(bean)
            }

            override fun onDelete(id: Int) {
                service.lifecycleScope.launch { ClipboardHelper.delete(id) }
            }

            override val enableCollection: Boolean = true
        }
    }

    private val collectionBeansAdapter by lazy {
        object : ClipboardAdapter(theme, categoryNames) {
            override fun onPaste(bean: DatabaseBean) {
                val text = bean.text ?: return
                service.commitText(text)
                if (clipboardReturnAfterPaste) {
                    windowManager.attachWindow(KeyboardWindow)
                }
            }

            override fun onEdit(id: Int) {
                AppUtils.launchClipEdit(context, id, ClipEditActivity.FROM_COLLECTION)
            }

            override fun onViewFullText(bean: DatabaseBean) {
                val text = bean.text ?: return
                showFullText(text)
            }

            override fun onPin(id: Int) {
                service.lifecycleScope.launch { CollectionHelper.pin(id) }
            }

            override fun onUnpin(id: Int) {
                service.lifecycleScope.launch { CollectionHelper.unpin(id) }
            }

            override fun onShare(bean: DatabaseBean) {
                val text = bean.text ?: return
                launchTextSharing(text)
            }

            override fun onSegment(bean: DatabaseBean) {
                val text = bean.text ?: return
                windowManager.attachWindow(SegmentsWindow(text))
            }

            override fun onCategorize(id: Int, category: String?) {
                service.lifecycleScope.launch { CollectionHelper.setCategory(id, category) }
            }

            override fun onLabel(bean: DatabaseBean) {
                promptSetLabel(bean)
            }

            override fun onDelete(id: Int) {
                service.lifecycleScope.launch { CollectionHelper.delete(id) }
            }

            override val enableCollection: Boolean = false
        }
    }

    /**
     * 「转到常用语」：先把内容确实写进常用语库，成功后再从剪贴板删掉。
     *
     * 顺序不能反，也不能用 fire-and-forget 的 [CollectionHelper.addNewBean]——
     * 那个返回 Unit、异常只打日志，先删就会出现「剪贴板没了、常用语也没有」的丢数据窗口。
     * [CollectionHelper.insertOrTouch] 会等结果并把异常抛出来，抛了就只提示、不删源条目。
     */
    private fun moveToPhrases(bean: DatabaseBean) {
        val text = bean.text ?: return
        service.lifecycleScope.launch {
            val moved =
                runCatching { CollectionHelper.insertOrTouch(text, bean.category) }
                    .getOrNull()
            if (moved == null) {
                context.toast(R.string.keywords_move_to_phrases_failed)
                return@launch
            }
            // 目标已确认落库，这里才动源条目；删失败也只是留着，不会丢内容
            ClipboardHelper.delete(bean.id)
            context.toast(R.string.keywords_move_to_phrases_done)
        }
    }

    private val clipboardPage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = clipboardBeansAdapter
            }
        }
    }

    private val collectionPage by lazy {
        ClipboardPageUi(context).apply {
            recyclerView.apply {
                layoutManager = verticalLayoutManager()
                adapter = collectionBeansAdapter
            }
        }
    }

    override fun onCreateView() = ClipboardLayout(context, theme).apply {
        clipboardLayout = this
        attachFilterBar(filterUi)
        clipboardPagesAdapter = object : ClipboardPagesAdapter() {
            override fun getItemCount(): Int = 2
            override fun onCreatePage(position: Int): ClipboardPageUi = when (position) {
                0 -> clipboardPage
                else -> collectionPage
            }
        }
        viewPager.apply {
            adapter = clipboardPagesAdapter
            registerOnPageChangeCallback(
                object : ViewPager2.OnPageChangeCallback() {
                    override fun onPageSelected(position: Int) {
                        refreshFilterBar()
                        refreshAddButton()
                    }
                },
            )
        }
        titleUi.apply {
            addButton.setOnClickListener {
                // 正按分类筛选时，新建的常用语直接落进该分类
                AppUtils.launchClipEdit(context, -1, ClipEditActivity.FROM_COLLECTION, collectionCategory)
            }
            tabLayout.onConfigureTab(viewPager) { tabUi, position ->
                val label = when (position) {
                    0 -> R.string.clipboard
                    else -> R.string.keywords_phrases
                }
                tabUi.label.apply {
                    setText(label)
                    textSize = theme.generalStyle.candidateTextSize
                    setTypeface(FontManager.getTypeface("candidate_font"), Typeface.BOLD)
                    setTextColor(ColorManager.getColor("key_text_color"))
                }
            }
            deleteAllButton.setOnClickListener {
                val currentItem = viewPager.currentItem
                when (currentItem) {
                    0 -> promptDeleteAll {
                        ClipboardHelper.deleteAll(ClipboardHelper.haveUnpinned())
                    }
                    else -> promptDeleteAll {
                        CollectionHelper.deleteAll(CollectionHelper.haveUnpinned())
                    }
                }
            }
        }
        refreshFilterBar()
        refreshAddButton()
    }

    private fun currentCategory(): String? = collectionCategory

    /** 筛选条只服务常用语 tab：剪贴板没有分类，切到它时整条收起来。 */
    private fun refreshFilterBar() {
        val phrasesTab = clipboardLayout.viewPager.currentItem != 0
        filterUi.isVisible = phrasesTab
        if (phrasesTab) filterUi.refresh(ClipCategories.list(), collectionCategory)
    }

    /** 「＋新建」只属于常用语：剪贴板的条目来自系统剪贴板，不该手动造。 */
    private fun refreshAddButton() {
        clipboardLayout.titleUi.addButton.isVisible = clipboardLayout.viewPager.currentItem != 0
    }

    private fun pickCategory(category: String?) {
        collectionCategory = category
        refreshFilterBar()
        service.lifecycleScope.launch {
            collectionBeansAdapter.refresh()
        }
    }

    private fun promptAddCategory() {
        val (editor, capture) = categoryNameEditor(context, null, context.getString(R.string.keywords_clip_category_name))
        val dialog = AppDialog.build(context, context.getString(R.string.keywords_clip_category_add), topAligned = true) { dialog ->
            dialog.content.addView(editor)
            dialog.onPositive {
                service.lifecycleScope.launch {
                    if (ClipCategories.add(capture.text) == null) {
                        context.toast(R.string.keywords_clip_category_exists)
                    }
                    refreshFilterBar()
                }
            }
            dialog.onNegative()
        }
        showCategoryDialog(dialog, capture)
    }

    /**
     * 给一条常用语设置标签（如给网址写「示例网站」）。
     *
     * 和分类名对话框同一套路：它弹在输入法自己的窗口里，系统输入法服务不了它的 EditText，
     * 所以要把键盘换上来并把文本接管到 [InlineTextEditor]。留空 = 清除标签。
     */
    private fun promptSetLabel(bean: DatabaseBean) {
        val (editor, capture) = categoryNameEditor(context, bean.tag, context.getString(R.string.keywords_phrase_label_hint))
        val dialog = AppDialog.build(context, context.getString(R.string.keywords_phrase_label), topAligned = true) { dialog ->
            dialog.content.addView(editor)
            dialog.onPositive {
                service.lifecycleScope.launch {
                    CollectionHelper.setTag(bean.id, capture.text.trim().ifEmpty { null })
                    collectionBeansAdapter.refresh()
                }
            }
            dialog.onNegative()
        }
        showCategoryDialog(dialog, capture)
    }

    /** 长按已有分类：改名或删除。 */
    private fun promptManageCategory(name: String) {
        val dialog = AppDialog.build(context, name) { dialog ->
            val body =
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                }
            body.addView(
                dialogActionRow(R.string.keywords_clip_category_rename) {
                    dialog.dismiss()
                    promptRenameCategory(name)
                },
            )
            body.addView(
                dialogActionRow(R.string.keywords_clip_category_delete, destructive = true) {
                    dialog.dismiss()
                    promptDeleteCategory(name)
                },
            )
            dialog.content.addView(body)
        }
        service.showDialog(dialog)
    }

    private fun dialogActionRow(
        label: Int,
        destructive: Boolean = false,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            setText(label)
            textSize = 16f
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(52)
            setPadding(dp(4), 0, dp(4), 0)
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (destructive) R.color.keywords_wordbook_highlight_3 else R.color.keywords_cocoa,
                ),
            )
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { onClick() }
        }

    private fun dialogMessage(label: Int): TextView =
        TextView(context).apply {
            setText(label)
            textSize = 15f
            setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
        }

    private fun promptRenameCategory(name: String) {
        val (editor, capture) = categoryNameEditor(context, name, context.getString(R.string.keywords_clip_category_name))
        val dialog = AppDialog.build(context, context.getString(R.string.keywords_clip_category_rename), topAligned = true) { dialog ->
            dialog.content.addView(editor)
            dialog.onPositive {
                service.lifecycleScope.launch {
                    if (!ClipCategories.rename(name, capture.text)) {
                        context.toast(R.string.keywords_clip_category_exists)
                        refreshFilterBar()
                    } else if (currentCategory() == name) {
                        // 正在按旧名筛选：筛选值要跟着改名走，否则新建的条目会落进已不存在的分类
                        pickCategory(capture.text.trim())
                    } else {
                        refreshFilterBar()
                        clipboardBeansAdapter.refresh()
                        collectionBeansAdapter.refresh()
                    }
                }
            }
            dialog.onNegative()
        }
        showCategoryDialog(dialog, capture)
    }

    /**
     * 分类名对话框弹在输入法自己的窗口里，系统输入法服务不了它的 EditText，
     * 键盘敲出的字会落到目标应用（用户看到的就是「分类名输不进去」）。
     *
     * 因此打开对话框时做两件事：把剪贴板面板换成键盘（面板会盖住键盘，用户没地方敲），
     * 再把文本接管到 [InlineTextEditor]；关闭时还原面板。
     */
    private fun showCategoryDialog(dialog: AlertDialog, capture: InlineTextEditor) {
        val tab = clipboardLayout.viewPager.currentItem
        windowManager.attachWindow(KeyboardWindow)
        service.beginInlineTextCapture(capture)
        service.showDialog(dialog, keyboardTouchable = true) {
            service.endInlineTextCapture(capture)
            windowManager.attachWindow(ClipboardWindow(tab))
        }
    }

    private fun promptDeleteCategory(name: String) {
        val dialog = AppDialog.build(context, context.getString(R.string.keywords_clip_category_delete)) { dialog ->
            dialog.content.addView(dialogMessage(R.string.keywords_clip_category_delete_confirm))
            dialog.onPositive {
                service.lifecycleScope.launch {
                    if (currentCategory() == name) {
                        pickCategory(null)
                    }
                    ClipCategories.remove(name)
                    refreshFilterBar()
                    collectionBeansAdapter.refresh()
                }
            }
            dialog.onNegative()
        }
        service.showDialog(dialog)
    }

    /**
     * 列表里一段长文本只显示前 4 行；这里用可滚动的卡片显示全文（2026-12-12）。
     * 文本设为可选中，方便用户只复制其中一段。
     */
    private fun showFullText(text: String) {
        val body =
            TextView(context).apply {
                setText(text)
                textSize = 15f
                setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
                setTextIsSelectable(true)
                setPadding(dp(2), dp(2), dp(2), dp(2))
            }
        val screenHeight = context.resources.displayMetrics.heightPixels
        val scroll =
            ScrollView(context).apply {
                addView(
                    body,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ),
                )
                layoutParams =
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        (screenHeight * 0.45f).toInt().coerceIn(dp(180), dp(420)),
                    )
            }
        val dialog =
            AppDialog.build(context, context.getString(R.string.keywords_clip_view_full)) { dialog ->
                dialog.content.addView(scroll)
            }
        service.showDialog(dialog)
    }

    private fun launchTextSharing(text: String) {
        val target = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(target, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        service.startActivity(chooser)
    }

    private fun promptDeleteAll(action: suspend () -> Unit) {
        val dialog = AppDialog.build(context, context.getString(R.string.delete_all)) { dialog ->
            dialog.content.addView(dialogMessage(R.string.ask_to_delete_all))
            dialog.onPositive {
                service.lifecycleScope.launch {
                    action()
                }
            }
            dialog.onNegative()
        }
        service.showDialog(dialog)
    }

    override fun onAttached() {
        clipboardLayout.viewPager.setCurrentItem(initialTab, false)
        // 清了剪贴板历史分类之后，筛选条与「＋」要按当前 tab 重新定显隐
        refreshFilterBar()
        refreshAddButton()
        listOf(clipboardBeansAdapter to clipboardPage, collectionBeansAdapter to collectionPage).forEachIndexed { index, (adapter, page) ->
            pageStateJobs += service.lifecycleScope.launch {
                adapter.loadStateFlow.collect { state ->
                    page.emptyView.isVisible = adapter.itemCount == 0 && state.refresh !is LoadState.Loading
                    // 只有常用语 tab 会按分类筛选（剪贴板没有分类了）
                    val filtered = index == 1 && collectionCategory != null
                    page.emptyView.setText(
                        when {
                            state.refresh is LoadState.Error -> R.string.optional_feature_unavailable
                            filtered -> R.string.keywords_clip_category_empty
                            index == 1 -> R.string.keywords_phrases_empty
                            !prefs.clipboardListening.getValue() -> R.string.keywords_clipboard_paused
                            else -> R.string.keywords_clipboard_empty
                        },
                    )
                }
            }
        }
        clipboardBeansSubmitJob = service.lifecycleScope.launch {
            clipboardBeansPager.flow.collect {
                clipboardBeansAdapter.submitData(it)
            }
        }
        collectionBeansSubmitJob = service.lifecycleScope.launch {
            collectionBeansPager.flow.collect {
                collectionBeansAdapter.submitData(it)
            }
        }
    }

    override fun onDetached() {
        pageStateJobs.forEach { it.cancel() }
        pageStateJobs.clear()
        clipboardBeansSubmitJob?.cancel()
        collectionBeansSubmitJob?.cancel()
    }

    override fun onCreateBarView(): View = clipboardLayout.titleUi.root
}
