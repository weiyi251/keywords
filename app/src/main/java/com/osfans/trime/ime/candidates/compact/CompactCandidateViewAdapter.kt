/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.compact

import android.content.Context
import android.graphics.Rect
import android.view.ViewGroup
import androidx.core.view.updateLayoutParams
import androidx.recyclerview.widget.RecyclerView
import com.chad.library.adapter4.BaseQuickAdapter
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.ime.candidates.CandidateItemUi
import com.osfans.trime.ime.candidates.CandidateViewHolder
import com.osfans.trime.ime.candidates.bilingual.defaultBilingualCandidatePresenter
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.wrapContent

internal class CompactCandidateViewAdapter(
    val theme: Theme,
) : BaseQuickAdapter<CompactCandidateCell, CandidateViewHolder>() {
    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = items.getOrNull(position)?.item.hashCode().toLong()

    var total: Int = -1
        private set

    var highlightedIdx: Int = -1
        private set

    /** 某一格被下滑。位置由候选栏决定怎么处理。 */
    var onItemSwipeDown: ((Int) -> Unit)? = null

    /** 某一格进入「松手就输入」的预选态，带上这一格在窗口里的位置。 */
    var onItemSwipeDownPreview: ((Int, Rect) -> Unit)? = null

    /** 预选态结束。 */
    var onItemSwipeDownPreviewEnd: (() -> Unit)? = null

    fun updateCandidates(
        data: List<CompactCandidateCell>,
        total: Int,
        highlightedIndex: Int,
    ) {
        super.submitList(data, null)
        this.total = total
        this.highlightedIdx = highlightedIndex
    }

    override fun onCreateViewHolder(
        context: Context,
        parent: ViewGroup,
        viewType: Int,
    ): CandidateViewHolder {
        val ui = CandidateItemUi(context, theme)
        ui.root.apply {
            // 高度跟整栏：候选框要填满候选栏，不能按内容收——收了之后框与栏之间就是一条白边。
            layoutParams = RecyclerView.LayoutParams(wrapContent, matchParent)
        }
        return CandidateViewHolder(ui)
    }

    override fun onBindViewHolder(
        holder: CandidateViewHolder,
        position: Int,
        item: CompactCandidateCell?,
    ) {
        item ?: return
        val candidate = item.item.candidate
        val globalIndex = item.item.globalIndex
        val isHighlighted = globalIndex == highlightedIdx
        // 宽度必须先落到 LayoutParams：候选格是复用的，updateCompact 里要按这一格的宽度算
        // 文本视口，晚一步就只能读到上一格留下的测量值，汉字会被挤到视口外裁掉半个字。
        holder.ui.root.updateLayoutParams<RecyclerView.LayoutParams> {
            width = item.width
        }
        // 译文与词性/音标由排版端一次查库后随格子带过来，视图端不再各查一次。
        // 兜底那一次正常情况下不会发生：cell 全部出自 renderCandidates 或 loadMoreCandidates。
        holder.ui.updateCompact(
            candidate,
            isHighlighted,
            item.presentation ?: defaultBilingualCandidatePresenter.present(candidate),
            item.compactTranslation,
            firstCandidate = position == 0,
        )
        holder.text = candidate.text
        holder.comment = candidate.comment
        holder.idx = globalIndex
        // 候选格是复用的，每次绑定都要重挂，否则下滑会填成上一格留下的译词。
        holder.ui.onSwipeDown = { onItemSwipeDown?.invoke(position) }
        holder.ui.onSwipeDownPreview = { bounds -> onItemSwipeDownPreview?.invoke(position, bounds) }
        holder.ui.onSwipeDownPreviewEnd = { onItemSwipeDownPreviewEnd?.invoke() }
    }
}
