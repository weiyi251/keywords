/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.osfans.trime.R
import com.osfans.trime.ime.candidates.emoji.EmojiCustomization
import com.osfans.trime.ui.common.dialogTextInput
import com.osfans.trime.ui.main.AppDialog
import com.osfans.trime.util.toast
import splitties.dimensions.dp

/**
 * 自定义候选表情（2026-12-12）。
 *
 * 内置 `emoji-zh.tsv` 的顺序是生成端定的，用户想给某个词换表情/换顺序只能改表。
 * 这一页存一份「词 → emoji 列表」的覆盖，命中后候选栏按这里的顺序显示；
 * 删除该条即回到内置表。改动即时落盘并更新内存缓存，回到键盘就能看到。
 */
class EmojiCustomizationFragment : Fragment() {
    private var entries: MutableList<Pair<String, List<String>>> = mutableListOf()
    private var listContainer: LinearLayout? = null
    private var emptyView: TextView? = null
    private var wordInput: EditText? = null
    private var emojiInput: EditText? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val context = requireContext()
        val root =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(ContextCompat.getColor(context, R.color.keywords_page_background))
            }
        val content =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(context.dp(20), context.dp(16), context.dp(20), context.dp(24))
            }
        root.addView(
            ScrollView(context).apply {
                isFillViewport = true
                addView(content)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f),
        )

        content.addView(
            TextView(context).apply {
                setText(R.string.emoji_customization)
                textSize = 20f
                setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        content.addView(
            TextView(context).apply {
                setText(R.string.emoji_customization_desc)
                textSize = 13f
                setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                setPadding(0, context.dp(6), 0, context.dp(16))
            },
        )

        val wordField = dialogTextInput(context, null, getString(R.string.emoji_customization_hint_word))
        val emojiField = dialogTextInput(context, null, getString(R.string.emoji_customization_hint_emojis))
        wordInput = wordField
        emojiInput = emojiField
        content.addView(
            wordField,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT),
        )
        content.addView(
            emojiField,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8)
            },
        )
        content.addView(
            TextView(context).apply {
                setText(R.string.emoji_customization_add)
                textSize = 16f
                gravity = Gravity.CENTER
                minHeight = context.dp(48)
                setTextColor(ContextCompat.getColor(context, R.color.keywords_on_honey))
                background = ContextCompat.getDrawable(context, R.drawable.keywords_dialog_button_primary)
                setOnClickListener { addEntry() }
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8)
            },
        )

        emptyView =
            TextView(context).apply {
                setText(R.string.emoji_customization_empty)
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                setPadding(0, context.dp(28), 0, context.dp(28))
            }
        content.addView(
            emptyView,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = context.dp(8)
            },
        )

        listContainer =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        content.addView(listContainer)
        return root
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        EmojiCustomization.ensureLoaded(requireContext())
        entries = EmojiCustomization.load().toMutableList()
        render()
    }

    private fun addEntry() {
        val word = wordInput?.text?.toString()?.trim().orEmpty()
        val emojis = parseEmojis(emojiInput?.text?.toString().orEmpty())
        if (word.isEmpty() || emojis.isEmpty()) {
            requireContext().toast(R.string.emoji_customization_hint_word)
            return
        }
        // 同一个词只保留一条；重新添加视为修改，并放到列表最前。
        entries.removeAll { it.first == word }
        entries.add(0, word to emojis)
        wordInput?.setText("")
        emojiInput?.setText("")
        persist()
    }

    private fun move(
        word: String,
        delta: Int,
    ) {
        val index = entries.indexOfFirst { it.first == word }
        val target = index + delta
        if (index < 0 || target !in entries.indices) return
        val item = entries.removeAt(index)
        entries.add(target, item)
        persist()
    }

    private fun remove(word: String) {
        entries.removeAll { it.first == word }
        persist()
    }

    private fun promptEditEmojis(
        word: String,
        emojis: List<String>,
    ) {
        val context = requireContext()
        val input =
            dialogTextInput(
                context,
                emojis.joinToString(" "),
                getString(R.string.emoji_customization_hint_emojis),
            )
        AppDialog.build(context, getString(R.string.edit)) { dialog ->
            dialog.content.addView(input)
            dialog.onPositive {
                val updated = parseEmojis(input.text.toString())
                if (updated.isNotEmpty()) {
                    val index = entries.indexOfFirst { it.first == word }
                    if (index >= 0) entries[index] = word to updated
                    persist()
                }
            }
            dialog.onNegative()
        }.show()
    }

    private fun persist() {
        EmojiCustomization.save(entries)
        render()
    }

    private fun render() {
        val container = listContainer ?: return
        val context = requireContext()
        container.removeAllViews()
        emptyView?.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        entries.forEach { (word, emojis) ->
            container.addView(
                row(context, word, emojis),
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = context.dp(6) },
            )
        }
    }

    private fun row(
        context: android.content.Context,
        word: String,
        emojis: List<String>,
    ): View =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(12), context.dp(8), context.dp(4), context.dp(8))
            background =
                GradientDrawable().apply {
                    cornerRadius = context.dp(12).toFloat()
                    setColor(ContextCompat.getColor(context, R.color.keywords_segment_surface))
                }
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(
                        TextView(context).apply {
                            text = word
                            textSize = 16f
                            setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
                        },
                    )
                    addView(
                        TextView(context).apply {
                            text = emojis.joinToString(" ")
                            textSize = 18f
                            setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                            setOnClickListener { promptEditEmojis(word, emojis) }
                        },
                    )
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            addView(iconButton(context, "↑", R.string.product_move_before) { move(word, -1) })
            addView(iconButton(context, "↓", R.string.product_move_after) { move(word, 1) })
            addView(
                iconButton(context, "✕", R.string.delete, destructive = true) { remove(word) },
            )
        }

    private fun iconButton(
        context: android.content.Context,
        label: String,
        @StringRes description: Int,
        destructive: Boolean = false,
        onClick: () -> Unit,
    ): TextView =
        TextView(context).apply {
            text = label
            textSize = 18f
            gravity = Gravity.CENTER
            contentDescription = context.getString(description)
            setTextColor(
                ContextCompat.getColor(
                    context,
                    if (destructive) R.color.keywords_wordbook_highlight_3 else R.color.keywords_cocoa_secondary,
                ),
            )
            setBackgroundResource(R.drawable.keywords_dialog_tappable)
            layoutParams = LinearLayout.LayoutParams(context.dp(40), context.dp(40))
            setOnClickListener { onClick() }
        }

    /** emoji 串允许空格或逗号分隔；去空白、去重，保持输入顺序。 */
    private fun parseEmojis(raw: String): List<String> =
        raw.split(Regex("[\\s,，]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}
