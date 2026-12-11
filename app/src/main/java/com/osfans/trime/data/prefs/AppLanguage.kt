/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.prefs

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import timber.log.Timber
import java.util.Locale

/**
 * 应用内界面语言（跟随系统/中文/English）。
 * API 33+ 由框架的 per-app language 落盘，33 以下 AppCompat 不持久化，
 * 由 [applyOnStartup] 从偏好回放。
 */
object AppLanguage {
    fun apply(tag: String) {
        val locales =
            if (tag.isBlank()) {
                LocaleListCompat.getEmptyLocaleList()
            } else {
                LocaleListCompat.forLanguageTags(tag)
            }
        AppCompatDelegate.setApplicationLocales(locales)
    }

    fun applyOnStartup(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return
        val tag = AppPrefs.defaultInstance().general.appLanguage.getValue()
        if (tag.isNotBlank()) {
            apply(tag)
            Timber.d("Restored app language: %s", tag)
        }
    }

    /**
     * 当前应用内语言标签，读不到偏好（AppPrefs 尚未初始化）时按跟随系统处理。
     */
    fun currentTag(): String = runCatching { AppPrefs.defaultInstance().general.appLanguage.getValue() }
        .getOrDefault("")

    /**
     * 输入法（IME）不跟随 per-app language：`AppCompatDelegate.setApplicationLocales` 只作用于
     * Activity 侧，`InputMethodService` 的 context 始终用系统 locale，于是设置页是中文而键盘、
     * 候选栏、各弹层全是英文。这里把 IME 的 base context 包一层，按应用内语言覆盖 [Configuration.locale]，
     * 让 service 派生的所有 View（含 [com.osfans.trime.ime.dependency.InputDependencyManager] 里
     * `bindSingleton { context }` 暴露给全部 BoardWindow 的那份）都拿到中文资源。
     *
     * 语言变化后需重建输入视图才能生效（已构造的 View 持有旧 Resources）。
     */
    fun wrap(base: Context): Context = LocalizedContext(base)

    private class LocalizedContext(base: Context) : ContextWrapper(base) {
        private var cachedTag: String? = null
        private var cachedResources: Resources? = null

        override fun getResources(): Resources {
            val tag = currentTag()
            if (tag.isBlank()) return super.getResources()
            val cached = cachedResources
            if (cached != null && cachedTag == tag) return cached
            val localized =
                createConfigurationContext(
                    Configuration(super.getResources().configuration).apply {
                        setLocale(Locale.forLanguageTag(tag))
                    },
                ).resources
            cachedTag = tag
            cachedResources = localized
            return localized
        }
    }
}
