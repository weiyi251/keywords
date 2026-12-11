/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.bilingual

import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan

/**
 * 词性标注在译词左侧：更小、更淡，正文译词保持原样。
 * 各展示位（候选栏、弹层、词本详情）共用，保证词性写法一致。
 */
fun posTranslationSpan(
    pos: String,
    text: String,
    textColor: Int,
): CharSequence = SpannableStringBuilder(pos).apply {
    setSpan(
        ForegroundColorSpan(Color.argb(150, Color.red(textColor), Color.green(textColor), Color.blue(textColor))),
        0,
        length,
        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
    )
    setSpan(RelativeSizeSpan(0.78f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    append(" ")
    append(text)
}
