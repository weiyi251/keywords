/*
 * SPDX-FileCopyrightText: 2015 - 2024 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import androidx.navigation.fragment.findNavController
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ui.main.NavigationRoute
import com.osfans.trime.util.navigateWithAnim

class CandidatesSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().candidates) {
    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        // 2026-12-12：候选窗口页底部的「自定义表情」入口。
        // 用入口卡布局（标题在上、描述在下）而不是单行当前值布局，因为摘要是整句说明。
        val ctx = requireContext()
        screen.addPreference(
            Preference(ctx).apply {
                key = "emoji_customization_entry"
                layoutResource = R.layout.keywords_preference_entry
                isIconSpaceReserved = false
                title = ctx.getString(R.string.emoji_customization)
                summary = ctx.getString(R.string.emoji_customization_summary)
                setOnPreferenceClickListener {
                    findNavController().navigateWithAnim(NavigationRoute.EmojiCustomization)
                    true
                }
            },
        )
    }
}
