/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.common

import android.content.Context
import android.text.InputType
import android.widget.EditText
import androidx.core.content.ContextCompat
import com.osfans.trime.R
import splitties.dimensions.dp

/** 弹窗里的单行输入框：统一圆角字段外观，输入法内外的标签/分类名共用。 */
internal fun dialogTextInput(
    context: Context,
    preset: String? = null,
    hint: CharSequence? = null,
): EditText =
    EditText(context).apply {
        inputType = InputType.TYPE_CLASS_TEXT
        this.hint = hint
        setText(preset.orEmpty())
        setSelection(text.length)
        textSize = 16f
        isSingleLine = true
        minHeight = context.dp(48)
        setPadding(context.dp(14), context.dp(12), context.dp(14), context.dp(12))
        setTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa))
        setHintTextColor(ContextCompat.getColor(context, R.color.keywords_cocoa_secondary))
        background = ContextCompat.getDrawable(context, R.drawable.keywords_dialog_input)
    }
