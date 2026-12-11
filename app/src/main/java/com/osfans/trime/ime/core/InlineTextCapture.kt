/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import android.text.InputType
import android.widget.EditText
import splitties.dimensions.dp

/**
 * 输入法自己窗口里的输入框（例如弹在键盘上的分类名对话框）永远拿不到输入连接：
 * 输入法只服务目标应用的编辑器，`dumpsys input_method` 里 `mServedView` 始终是目标应用的
 * EditText，键盘敲出来的字会全部落到应用输入框，用户看到的就是「分类名输不进去」。
 *
 * 所以这类输入框的文本必须由输入法自己接管：提交与预编辑改本机缓冲，退格改本机缓冲。
 * 接线见 [TrimeInputMethodService.beginInlineTextCapture] 与
 * `CommonKeyboardActionListener.handleInlineTextCapture`。
 */
internal interface InlineTextCapture {
    /** 返回 true 表示文本已被接管，不再提交给目标应用。 */
    fun onCommit(text: String): Boolean

    /** 返回 true 表示预编辑文本已被接管，不再写给目标应用。 */
    fun onComposing(text: String): Boolean

    /** 返回 true 表示退格已被接管。 */
    fun onDelete(): Boolean
}

/**
 * 把 [InlineTextCapture] 落到一个只做展示的 [EditText] 上：
 * 已上屏文本 + 当前组字串（拼音）实时拼出来给用户看，光标始终停在末尾。
 */
internal class InlineTextEditor(private val view: EditText) : InlineTextCapture {
    private var committed = ""
    private var composing = ""

    /** 已上屏文本（不含正在输入的拼音）。 */
    val text: String get() = committed

    fun reset(initial: String) {
        committed = initial
        composing = ""
        render()
    }

    override fun onCommit(text: String): Boolean {
        committed += text
        composing = ""
        render()
        return true
    }

    override fun onComposing(text: String): Boolean {
        composing = text
        render()
        return true
    }

    override fun onDelete(): Boolean {
        if (composing.isNotEmpty()) return true // 交给 rime 自己退格组字串
        if (committed.isEmpty()) return true
        committed = committed.substring(0, committed.offsetByCodePoints(committed.length, -1))
        render()
        return true
    }

    private fun render() {
        view.setText(committed + composing)
        view.setSelection(view.text.length)
    }
}

/**
 * 分类名/改名对话框用的单行输入框：输入由 [InlineTextEditor] 驱动，
 * 因此这里只负责外观，不指望系统输入法。
 */
internal fun categoryNameEditor(context: android.content.Context, preset: String?, hint: String): Pair<EditText, InlineTextEditor> {
    val view = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT
        this.hint = hint
        val padding = context.dp(16)
        setPadding(padding, padding, padding, padding)
    }
    val editor = InlineTextEditor(view)
    editor.reset(preset.orEmpty())
    return view to editor
}
