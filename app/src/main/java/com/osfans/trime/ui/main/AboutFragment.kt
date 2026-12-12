/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.preference.Preference
import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.data.update.UpdateChecker
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.toast
import kotlinx.coroutines.launch
import splitties.dimensions.dp

class AboutFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(
        savedInstanceState: Bundle?,
        rootKey: String?,
    ) {
        val ctx = requireContext()
        preferenceScreen =
            preferenceManager.createPreferenceScreen(ctx).apply {
                // 2026-12-12：用户要求删掉「好好打字，顺便学英语…」那段说明，只留应用名。
                addPreference(
                    Preference(ctx).apply {
                        layoutResource = R.layout.keywords_preference_entry
                        isIconSpaceReserved = false
                        setTitle(R.string.trime_app_name)
                    },
                )
                addPreference(R.string.current_version, "${BuildConfig.VERSION_NAME} / ${BuildConfig.VERSION_CODE}")
                addPreference(
                    Preference(ctx).apply {
                        layoutResource = R.layout.keywords_preference_entry
                        isIconSpaceReserved = false
                        setTitle(R.string.check_for_updates)
                        setSummary(R.string.check_for_updates_summary)
                        setOnPreferenceClickListener {
                            checkForUpdates()
                            true
                        }
                    },
                )
            }
    }

    private fun checkForUpdates() {
        val ctx = requireContext()
        val checking = AppDialog.build(ctx, ctx.getString(R.string.checking_updates)) {}
        checking.setCancelable(false)
        checking.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val info = UpdateChecker.check().getOrNull()
            checking.dismiss()
            if (info == null) {
                ctx.toast(R.string.update_check_failed)
                return@launch
            }
            if (!UpdateChecker.isUpdateAvailable(ctx, info)) {
                AppDialog.build(ctx, ctx.getString(R.string.already_latest)) { dialog ->
                    dialog.content.addView(message(ctx, "${BuildConfig.VERSION_NAME} / ${BuildConfig.VERSION_CODE}"))
                }.show()
                return@launch
            }
            AppDialog.build(ctx, ctx.getString(R.string.update_available, info.version)) { dialog ->
                dialog.content.addView(scrollableBody(ctx, info.notes))
                dialog.onPositive(R.string.update_download) {
                    downloadAndInstall(ctx, info)
                }
                dialog.onNegative()
            }.show()
        }
    }

    private fun downloadAndInstall(
        ctx: Context,
        info: UpdateChecker.UpdateInfo,
    ) {
        val percent =
            TextView(ctx).apply {
                text = "0%"
                textSize = 15f
                gravity = android.view.Gravity.CENTER
                setPadding(0, dp(8), 0, dp(8))
            }
        val progress = AppDialog.build(ctx, ctx.getString(R.string.downloading_update)) { dialog ->
            dialog.content.addView(percent)
        }
        progress.setCancelable(false)
        progress.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val file =
                runCatching {
                    UpdateChecker.download(ctx, info) { value -> percent.post { percent.text = "$value%" } }
                }.getOrNull()
            progress.dismiss()
            if (file == null) {
                ctx.toast(R.string.update_download_failed)
                return@launch
            }
            runCatching { UpdateChecker.install(ctx, file) }
                .onFailure { ctx.toast(R.string.update_install_failed) }
        }
    }

    private fun message(
        ctx: Context,
        text: String,
    ): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = 15f
            setTextColor(ContextCompat.getColor(ctx, R.color.keywords_cocoa))
        }

    private fun scrollableBody(
        ctx: Context,
        body: String,
    ): View {
        val content =
            TextView(ctx).apply {
                text = body.ifBlank { ctx.getString(R.string.update_no_notes) }
                textSize = 14f
                setTextColor(ContextCompat.getColor(ctx, R.color.keywords_cocoa_secondary))
            }
        return ScrollView(ctx).apply {
            addView(content)
            layoutParams =
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(220),
                )
        }
    }
}
