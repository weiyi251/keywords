// SPDX-FileCopyrightText: 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.bar.ui

import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import com.osfans.trime.R
import com.osfans.trime.data.theme.DEFAULT_THEME_ID
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.ime.candidates.bilingual.candidateSourceRowHeight
import splitties.dimensions.dp
import splitties.views.dsl.constraintlayout.before
import splitties.views.dsl.constraintlayout.centerVertically
import splitties.views.dsl.constraintlayout.constraintLayout
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.core.Ui
import splitties.views.dsl.core.add

/** 打字视图。工具留在闲置工具栏（AlwaysUi），这一行只放候选正文与展开箭头。 */
class CandidateUi(
    override val ctx: Context,
    private val theme: Theme,
    private val compatView: View,
) : Ui {
    private var translationReserved: Boolean? = null

    /**
     * 栏高比候选字那一行高出译文区时调用（译文开着就是，句子优先还多一条整句条）。
     * 此时正文和箭头都要贴着顶边，否则垂直居中会把候选字推进译文区、把箭头丢进空白行。
     */
    internal fun setTranslationReserve(enabled: Boolean) {
        if (translationReserved == enabled) return
        translationReserved = enabled
        val style = theme.generalStyle
        val size = style.compactCandidateTextSize ?: style.candidateTextSize
        val rowHeight = ctx.dp(candidateSourceRowHeight(style.candidateViewHeight, size, ctx.resources.configuration.fontScale))
        // 两个键的中心要落在同一条线上。行高不足箭头那 48dp 时，(行高-键高)/2 会把箭头的
        // margin 钳到 0、中心停在 24dp，而 24dp 的「译」中心在行高一半——差出
        // (24 - 行高/2)dp，装机实测约 10dp，「译」明显偏高。改成共同中心线：
        // 取行高与最高键中较大者的一半，矮的那个补 margin 补到线上。
        val centerLine = maxOf(rowHeight, ctx.dp(UNROLL_BUTTON_SIZE_DP))
        for (control in listOf(unrollButton, translateButton)) {
            control.updateLayoutParams<ConstraintLayout.LayoutParams> {
                topToTop = ConstraintLayout.LayoutParams.PARENT_ID
                bottomToBottom = if (enabled) ConstraintLayout.LayoutParams.UNSET else ConstraintLayout.LayoutParams.PARENT_ID
                this.topMargin = if (enabled) ((centerLine - control.layoutParams.height) / 2).coerceAtLeast(0) else 0
            }
        }
        // 正文是 0dp（MATCH_CONSTRAINT）高，拆掉底约束会直接塌成 0，只能用 bias 贴顶。
        compatView.updateLayoutParams<ConstraintLayout.LayoutParams> {
            verticalBias = if (enabled) 0f else 0.5f
        }
    }

    val unrollButton =
        ToolButton(
            ctx,
            R.drawable.ic_baseline_expand_more_24,
            if (ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID) 32 else theme.toolBar.builtinIconSize,
            theme.toolBar.builtinIconColor,
            theme.toolBar.builtinIconHighlightColor,
            scaleBuiltinIcon = ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID,
        ).apply {
            visibility = View.INVISIBLE
        }

    /** 候选栏右上角的「译」：把正在组的那句整句送云端，结果显示在整句条上。 */
    val translateButton =
        ToolButton(
            ctx,
            R.drawable.ic_keywords_translate_24,
            if (ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID) 24 else theme.toolBar.builtinIconSize,
            theme.toolBar.builtinIconColor,
            theme.toolBar.builtinIconHighlightColor,
            scaleBuiltinIcon = ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID,
        ).apply {
            visibility = View.INVISIBLE
            contentDescription = ctx.getString(R.string.candidate_translate_sentence)
        }

    override val root =
        ctx.constraintLayout {
            add(
                unrollButton,
                lParams(dp(UNROLL_BUTTON_SIZE_DP), dp(UNROLL_BUTTON_SIZE_DP)) {
                    centerVertically()
                    endOfParent()
                },
            )
            add(
                translateButton,
                lParams(dp(TRANSLATE_BUTTON_SIZE_DP), dp(TRANSLATE_BUTTON_SIZE_DP)) {
                    centerVertically()
                    before(unrollButton)
                    // 箭头 48dp 容器里图标居中，左侧天然留出约 8dp，两个键看着隔太远；
                    // 「译」往箭头方向挪一点（负 margin，2026-10-09 用户口径「再向右移动一点」）。
                    marginEnd = -dp(8)
                },
            )
            add(
                compatView,
                lParams {
                    centerVertically()
                    startOfParent(dp(theme.generalStyle.candidatePadding / 2))
                    // 三个控件必须串成一条链：正文←「译」←箭头。少一环就会重叠，
                    // 正文的视图边界盖住右边两个键，装机实测点不到「译」。
                    before(translateButton)
                },
            )
        }

    companion object {
        /**
         * 打字视图右上角两个控件的容器边长。候选栏排版要按这一份预留行尾宽度，
         * 数值只在这里写一次（2026-10-10 之前排版端手抄过一份 72 = 48 + 24）。
         */
        const val UNROLL_BUTTON_SIZE_DP = 48
        const val TRANSLATE_BUTTON_SIZE_DP = 24
    }
}
