/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.clipboard

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.updateLayoutParams
import androidx.viewpager2.widget.ViewPager2
import com.osfans.trime.data.theme.Theme
import splitties.views.dsl.constraintlayout.centerInParent
import splitties.views.dsl.constraintlayout.endOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.startOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add
import splitties.views.dsl.core.view
import splitties.views.dsl.core.wrapContent

@SuppressLint("ViewConstructor")
class ClipboardLayout(context: Context, theme: Theme) : ConstraintLayout(context) {

    val viewPager = view(::ViewPager2) {}

    val titleUi = ClipboardTitleUi(context, theme)

    init {
        add(
            viewPager,
            lParams {
                centerInParent()
            },
        )
    }

    /**
     * 分类筛选条钉在顶部，viewPager 从「居中」改成「筛选条之下、父底之上」；
     * 没有分类时筛选条只剩一个「全部」chip，仍占一行，行为统一。
     */
    fun attachFilterBar(filterUi: ClipboardFilterUi) {
        if (filterUi.id == View.NO_ID) filterUi.id = View.generateViewId()
        add(
            filterUi,
            lParams(matchConstraints, wrapContent) {
                topOfParent()
                startOfParent()
                endOfParent()
            },
        )
        viewPager.updateLayoutParams<LayoutParams> {
            topToTop = LayoutParams.UNSET
            topToBottom = filterUi.id
            // init 里的 centerInParent 把 bottom 锚到了父顶部，必须一并解掉，
            // 否则 bottom 同时锚父顶与父底，约束冲突会让 viewPager 垂直居中而非铺满
            bottomToTop = LayoutParams.UNSET
            bottomToBottom = LayoutParams.PARENT_ID
            height = 0
        }
    }
}
