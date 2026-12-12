/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.os.Build
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.paging.PagingDataAdapter
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import com.osfans.trime.R
import com.osfans.trime.data.db.DatabaseBean
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.util.DeviceUtils
import com.osfans.trime.util.item
import splitties.resources.styledColor
import kotlin.math.min

abstract class ClipboardAdapter(
    private val theme: Theme,
    private val categoryNames: () -> List<String> = ::emptyList,
) : PagingDataAdapter<DatabaseBean, ClipboardAdapter.ViewHolder>(diffCallback) {
    companion object {
        private val diffCallback =
            object : DiffUtil.ItemCallback<DatabaseBean>() {
                override fun areItemsTheSame(
                    oldItem: DatabaseBean,
                    newItem: DatabaseBean,
                ): Boolean = oldItem.id == newItem.id

                override fun areContentsTheSame(
                    oldItem: DatabaseBean,
                    newItem: DatabaseBean,
                ): Boolean = oldItem == newItem
            }

        /** 列表里只显示 4 行/每行 128 字；超过就必须给「查看全文」入口。 */
        private fun isTruncated(str: String): Boolean =
            str.length > 4 * 128 || str.count { it == '\n' } >= 4

        private fun excerptText(
            str: String,
            lines: Int = 4,
            chars: Int = 128,
        ): String = buildString {
            val length = str.length
            var lineBreak = -1
            for (i in 1..lines) {
                val start = lineBreak + 1 // skip previous '\n'
                val excerptEnd = min(start + chars, length)
                lineBreak = str.indexOf('\n', start)
                if (lineBreak < 0) {
                    // no line breaks remaining, substring to end of text
                    append(str.substring(start, excerptEnd))
                    break
                } else {
                    val end = min(excerptEnd, lineBreak)
                    // append one line exactly
                    appendLine(str.substring(start, end))
                }
            }
        }
    }

    private var popupMenu: PopupMenu? = null

    class ViewHolder(
        val ui: ClipboardBeanUi,
    ) : RecyclerView.ViewHolder(ui.root)

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): ViewHolder = ViewHolder(ClipboardBeanUi(parent.context, theme))

    override fun onBindViewHolder(
        holder: ViewHolder,
        position: Int,
    ) {
        val bean = getItem(position) ?: return
        with(holder.ui) {
            setBean(excerptText(bean.text ?: ""), bean.pinned, bean.tag)
            root.setOnClickListener {
                onPaste(bean)
            }
            root.setOnLongClickListener {
                val popup = PopupMenu(ctx, it)
                val menu = popup.menu
                val iconTint = ctx.styledColor(android.R.attr.colorControlNormal)
                menu.item(R.string.edit, R.drawable.ic_baseline_edit_24, iconTint) {
                    onEdit(bean.id)
                }
                // 列表正文被截成 4 行，长段内容需要能完整看一眼（2026-12-12）。
                if (isTruncated(bean.text.orEmpty())) {
                    menu.item(R.string.keywords_clip_view_full, R.drawable.ic_baseline_text_fields_24, iconTint) {
                        onViewFullText(bean)
                    }
                }
                menu.item(R.string.share, R.drawable.ic_baseline_share_24, iconTint) {
                    onShare(bean)
                }
                menu.item(R.string.word_segment, R.drawable.ic_baseline_view_comfy_24, iconTint) {
                    onSegment(bean)
                }

                if (enableCollection) {
                    menu.item(R.string.keywords_move_to_phrases, R.drawable.ic_baseline_content_copy_24, iconTint) {
                        onCollect(bean)
                    }
                }
                // 标签是这个句子自己的说明（常用语专属，剪贴板不分标签）。
                if (enableLabeling) {
                    menu.item(R.string.keywords_phrase_label, R.drawable.ic_baseline_text_fields_24, iconTint) {
                        onLabel(bean)
                    }
                }
                // 「归类到…」子菜单：未分类 + 全部自定义分类，当前所属打勾（常用语专属）
                val categories = if (enableCategorization) categoryNames() else emptyList()
                if (categories.isNotEmpty()) {
                    val sub = menu.addSubMenu(R.string.keywords_categorize)
                    sub.item(R.string.keywords_uncategorized).setOnMenuItemClickListener {
                        onCategorize(bean.id, null)
                        true
                    }
                    categories.forEach { name ->
                        val item = sub.item(name).setOnMenuItemClickListener {
                            onCategorize(bean.id, name)
                            true
                        }
                        item.isCheckable = true
                        item.isChecked = bean.category == name
                    }
                }
                if (bean.pinned) {
                    menu.item(R.string.simple_key_unpin, R.drawable.ic_outline_push_pin_24, iconTint) {
                        onUnpin(bean.id)
                    }
                } else {
                    menu.item(R.string.simple_key_pin, R.drawable.ic_baseline_push_pin_24, iconTint) {
                        onPin(bean.id)
                    }
                }
                menu.item(R.string.delete, R.drawable.ic_baseline_delete_24, iconTint) {
                    onDelete(bean.id)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !DeviceUtils.isSamsungOneUI) {
                    popup.setForceShowIcon(true)
                }
                popup.setOnDismissListener { p ->
                    if (p === popupMenu) popupMenu = null
                }
                popupMenu?.dismiss()
                popupMenu = popup
                popup.show()
                true
            }
        }
    }

    abstract fun onPaste(bean: DatabaseBean)

    open fun onPin(id: Int) {}

    open fun onUnpin(id: Int) {}

    abstract fun onEdit(id: Int)

    /** 查看被列表截断的全文（默认不处理；由 ClipboardWindow 弹卡片）。 */
    open fun onViewFullText(bean: DatabaseBean) {}

    abstract fun onShare(bean: DatabaseBean)

    abstract fun onSegment(bean: DatabaseBean)

    open fun onCollect(bean: DatabaseBean) {}

    /** 设置/修改标签（常用语专属）。 */
    open fun onLabel(bean: DatabaseBean) {}

    /** 手动归类；category 为 null 表示退回未分类。 */
    open fun onCategorize(id: Int, category: String?) {}

    abstract fun onDelete(id: Int)

    /** 剪贴板 tab：显示「转到常用语」。 */
    abstract val enableCollection: Boolean

    /** 归类子菜单只给常用语 tab 用；剪贴板的分类已按用户要求移除（2026-10-15）。 */
    open val enableCategorization: Boolean get() = enableCollection.not()

    /** 标签只给常用语 tab 用。 */
    open val enableLabeling: Boolean get() = enableCategorization
}
