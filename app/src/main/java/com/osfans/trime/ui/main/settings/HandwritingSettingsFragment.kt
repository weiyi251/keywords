/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.os.Bundle
import android.widget.Toast
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegateFragment
import com.osfans.trime.ime.keyboard.handwriting.MlKitRecognizer
import timber.log.Timber

/**
 * 「手写设置」页（2026-10-26 用户要求「手写下载模型不要放在键盘下，在软件内下载」）。
 *
 * 模型下载入口从手写键盘控制条移到这里：控制条只保留书写时真正要按的键
 * （清屏/退格/空格/回车/键盘），下载这种「一次性、非书写动作用」的东西
 * 放设置里才不占画布旁的黄金位置。
 *
 * 本页同时承载画板高度、全屏书写、第一候选自动上屏三项偏好——它们都是
 * [AppPrefs.handwriting] 的委托项，进页面自动生成控件。
 */
class HandwritingSettingsFragment : PreferenceDelegateFragment(AppPrefs.defaultInstance().handwriting) {
    private var modelRow: Preference? = null

    override fun onPreferenceUiCreated(screen: PreferenceScreen) {
        val ctx = requireContext()
        val downloadRow = Preference(ctx).apply {
            key = KEY_DOWNLOAD
            isIconSpaceReserved = false
            isSingleLineTitle = false
            setTitle(R.string.handwriting_model_download_now)
            setOnPreferenceClickListener {
                downloadModel()
                true
            }
        }
        // 模型状态行排在最后：前面是行为开关，状态与动作放一起更顺。
        screen.addPreference(
            Preference(ctx).apply {
                key = KEY_STATUS
                isIconSpaceReserved = false
                isSingleLineTitle = false
                setTitle(R.string.handwriting_model_title)
                summary = ctx.getString(R.string.handwriting_model_summary_unknown)
                isSelectable = false
            }.also { modelRow = it },
        )
        screen.addPreference(downloadRow)
        refreshModelState()
    }

    override fun onResume() {
        super.onResume()
        refreshModelState()
    }

    /** 把模型状态刷到状态行上；下载按钮在已下载时禁用，避免无意义的重复点击。 */
    private fun refreshModelState() {
        val row = modelRow ?: return
        val ctx = row.context
        MlKitRecognizer.refreshDownloadedState { downloaded ->
            row.summary = ctx.getString(
                if (downloaded) {
                    R.string.handwriting_model_summary_ready
                } else {
                    R.string.handwriting_model_summary_missing
                },
            )
            findPreference<Preference>(KEY_DOWNLOAD)?.isEnabled = !downloaded
        }
    }

    private fun downloadModel() {
        val ctx = requireContext()
        Toast.makeText(ctx, R.string.handwriting_model_downloading, Toast.LENGTH_SHORT).show()
        MlKitRecognizer.downloadModel { ok, error ->
            Toast.makeText(
                ctx,
                if (ok) R.string.handwriting_model_downloaded_toast else R.string.handwriting_model_failed,
                Toast.LENGTH_SHORT,
            ).show()
            if (!ok) Timber.w("ML Kit model download failed: $error")
            refreshModelState()
        }
    }

    private companion object {
        const val KEY_STATUS = "handwriting_model_status"
        const val KEY_DOWNLOAD = "handwriting_model_download"
    }
}
