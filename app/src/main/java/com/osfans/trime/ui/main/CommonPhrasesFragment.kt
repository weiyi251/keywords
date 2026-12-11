/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ui.main

import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.osfans.trime.R
import com.osfans.trime.data.db.CollectionHelper
import com.osfans.trime.ui.common.dialogTextInput
import com.osfans.trime.util.AppUtils
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import splitties.dimensions.dp

class CommonPhrasesFragment : Fragment() {
    private var list: LinearLayout? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(context, R.color.keywords_page_background))
            setPadding(dp(20), dp(8), dp(20), dp(24))
        }
        val entries = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        list = entries
        root.addView(ScrollView(context).apply { addView(entries) }, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(
            label(R.string.ime_add_phrase).apply {
                gravity = Gravity.CENTER
                setBackgroundResource(R.drawable.keywords_preview_badge_background)
                isEnabled = CollectionHelper.isAvailable
                setOnClickListener { AppUtils.launchClipEdit(context, -1, ClipEditActivity.FROM_COLLECTION) }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        return root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        if (!CollectionHelper.isAvailable) {
            list?.addView(label(R.string.ime_clip_unavailable))
            return
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                CollectionHelper.observeBeans().catch {
                    list?.removeAllViews()
                    list?.addView(label(R.string.ime_clip_unavailable))
                }.collect { phrases ->
                    val entries = list ?: return@collect
                    entries.removeAllViews()
                    if (phrases.isEmpty()) entries.addView(label(R.string.ime_phrase_empty))
                    phrases.forEach { phrase ->
                        val row = LinearLayout(requireContext()).apply { gravity = Gravity.CENTER_VERTICAL }
                        row.addView(
                            LinearLayout(requireContext()).apply {
                                orientation = LinearLayout.VERTICAL
                                addView(
                                    label(R.string.ime_common_phrases).apply {
                                        text = phrase.text
                                        setOnClickListener { AppUtils.launchClipEdit(context, phrase.id, ClipEditActivity.FROM_COLLECTION) }
                                    },
                                )
                                // 标签是这个句子自己的说明（如给网址写「示例网站」）；没设就不占位
                                phrase.tag?.takeIf { it.isNotBlank() }?.let { tag ->
                                    addView(
                                        TextView(requireContext()).apply {
                                            text = tag
                                            textSize = 12f
                                            setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
                                            setPadding(dp(12), 0, dp(12), dp(8))
                                        },
                                    )
                                }
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        row.addView(
                            android.widget.ImageButton(requireContext()).apply {
                                setImageResource(R.drawable.ic_keywords_more_vert_24)
                                imageTintList = android.content.res.ColorStateList.valueOf(ContextCompat.getColor(context, R.color.keywords_cocoa))
                                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                                contentDescription = getString(R.string.ime_item_actions)
                                setOnClickListener { anchor ->
                                    PopupMenu(context, anchor).apply {
                                        menu.add(R.string.edit).setOnMenuItemClickListener {
                                            AppUtils.launchClipEdit(context, phrase.id, ClipEditActivity.FROM_COLLECTION)
                                            true
                                        }
                                        menu.add(R.string.keywords_phrase_label).setOnMenuItemClickListener {
                                            promptSetLabel(phrase)
                                            true
                                        }
                                        menu.add(R.string.delete).setOnMenuItemClickListener {
                                            confirmDelete(phrase)
                                            true
                                        }
                                        show()
                                    }
                                }
                            },
                            LinearLayout.LayoutParams(requireContext().dp(48), requireContext().dp(48)),
                        )
                        entries.addView(row)
                    }
                }
            }
        }
    }

    /** 设置标签：留空即清除。 */
    private fun promptSetLabel(phrase: com.osfans.trime.data.db.DatabaseBean) {
        val input = dialogTextInput(requireContext(), phrase.tag, getString(R.string.keywords_phrase_label_hint))
        AppDialog.build(requireContext(), getString(R.string.keywords_phrase_label)) { dialog ->
            dialog.content.addView(input)
            dialog.onPositive {
                viewLifecycleOwner.lifecycleScope.launch {
                    CollectionHelper.setTag(phrase.id, input.text.toString().trim().ifEmpty { null })
                }
            }
            dialog.onNegative()
        }.show()
    }

    /** 删除确认：与应用内其它弹窗同一套圆角卡片，不再弹系统直角框。 */
    private fun confirmDelete(phrase: com.osfans.trime.data.db.DatabaseBean) {
        AppDialog.build(requireContext(), getString(R.string.delete)) { dialog ->
            dialog.content.addView(
                TextView(requireContext()).apply {
                    setText(R.string.ime_phrase_delete_prompt)
                    textSize = 15f
                    setTextColor(ContextCompat.getColor(requireContext(), R.color.keywords_cocoa_secondary))
                },
            )
            dialog.onPositive(R.string.delete) {
                viewLifecycleOwner.lifecycleScope.launch { CollectionHelper.delete(phrase.id) }
            }
            dialog.onNegative()
        }.show()
    }

    private fun label(res: Int) = TextView(requireContext()).apply {
        setText(res)
        setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
        textSize = 16f
        minHeight = dp(56)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(14), dp(12), dp(14))
    }

    override fun onDestroyView() {
        list = null
        super.onDestroyView()
    }
}
