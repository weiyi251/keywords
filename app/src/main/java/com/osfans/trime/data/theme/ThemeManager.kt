/*
 * SPDX-FileCopyrightText: 2015 - 2026 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import android.content.res.Configuration
import com.osfans.trime.core.Rime
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.ime.symbol.LiquidData
import com.osfans.trime.util.WeakHashSet
import com.osfans.trime.util.yaml.Yaml
import com.osfans.trime.util.yaml.mapping
import timber.log.Timber
import java.io.File

object ThemeManager {
    fun interface OnThemeChangeListener {
        fun onThemeChange(theme: Theme)
    }

    fun getAllThemes(): List<ThemeItem> {
        val sharedThemes = ThemeFilesManager.listThemes(DataManager.sharedDataDir)
        val userThemes = ThemeFilesManager.listThemes(DataManager.userDataDir)
        return sharedThemes + userThemes
    }

    private var _activeTheme: Theme? = null

    val activeThemeOrNull: Theme?
        get() = _activeTheme

    val isInitialized: Boolean
        get() = _activeTheme != null

    var activeTheme: Theme
        get() = checkNotNull(_activeTheme) { "ThemeManager is not initialized" }
        private set(value) {
            if (_activeTheme == value) return
            _activeTheme = value
            fireChange()
        }

    private val onChangeListeners = WeakHashSet<OnThemeChangeListener>()

    fun addOnChangedListener(listener: OnThemeChangeListener) {
        onChangeListeners.add(listener)
    }

    fun removeOnChangedListener(listener: OnThemeChangeListener) {
        onChangeListeners.remove(listener)
    }

    private fun fireChange() {
        activeThemeOrNull?.let { theme ->
            onChangeListeners.forEach { it.onThemeChange(theme) }
        }
    }

    val prefs = AppPrefs.defaultInstance().registerProvider(::ThemePrefs)

    private data class ResolvedTheme(
        val configId: String,
        val theme: Theme,
    )

    private fun loadThemeByIdOrNull(id: String): Theme? {
        if (!Rime.deployRimeConfigFile(id, "config_version")) {
            Timber.w("Failed to deploy theme config file '$id.yaml'")
        }
        val file = File(DataManager.resolveDeployedResourcePath(id))
        if (!file.exists()) {
            Timber.w("Theme file not found for '$id'")
            return null
        }
        return try {
            val node = Yaml.parseToYamlNode(file.readText())
            val mapping = node.mapping
            if (mapping == null) {
                Timber.w("Failed to load theme '$id': YAML root is not a mapping")
                null
            } else {
                Theme.decode(mapping)
            }
        } catch (e: Exception) {
            Timber.w(e, "Failed to load theme '$id'")
            null
        }
    }

    private fun getThemeById(id: String): ResolvedTheme {
        loadThemeByIdOrNull(id)?.let { return ResolvedTheme(id, it) }

        if (id != "trime") {
            loadThemeByIdOrNull("trime")?.let {
                Timber.w("Theme '$id' is unavailable, fallback to default theme 'trime'")
                return ResolvedTheme("trime", it)
            }
        }

        for (fallbackId in getAllThemes().map { it.configId }.distinct()) {
            loadThemeByIdOrNull(fallbackId)?.let {
                Timber.w("Theme '$id' is unavailable, fallback to available theme '$fallbackId'")
                return ResolvedTheme(fallbackId, it)
            }
        }

        error("No valid theme available")
    }

    private fun evaluateActiveTheme(): Theme {
        val selectedThemeId = prefs.selectedTheme.getValue()
        val resolvedTheme = getThemeById(selectedThemeId)
        val newTheme = resolvedTheme.theme
        if (resolvedTheme.configId != selectedThemeId) {
            prefs.selectedTheme.setValue(resolvedTheme.configId)
        }
        KeyActionManager.resetCache()
        FontManager.resetCache(newTheme)
        ColorManager.switchTheme(newTheme)
        LiquidData.init(newTheme)
        return newTheme
    }

    fun init(configuration: Configuration) {
        val theme = evaluateActiveTheme()
        ColorManager.init(configuration)
        _activeTheme = theme
    }

    /**
     * 只加载主题对象、不碰配色状态机（2026-11-15 加）。
     *
     * 给**设置页进程**用。设置页与输入法服务是两个进程，`ThemeManager.init()` 过去只在
     * `TrimeInputMethodService` 里调，于是从桌面直接进「主题」页时 [activeThemeOrNull] 是 `null`：
     * · `colorSchemes` 取不到，配色色卡画不出各自的颜色（四张缩略图长得一模一样）；
     * · 点色卡时 `?.let { ColorManager.setColorScheme(it) }` 整段被跳过，
     *   于是**点了没反应、也不报错**——用户反馈的「配色预设选择不了」。
     *
     * 这里刻意不调 `ColorManager.init()`：那个方法会读 `resources.configuration` 并把
     * `isNightMode`/位图缓存一起初始化，属于输入法渲染侧的状态；设置页只需要读主题里的
     * 配色方案清单与颜色值。`ColorManager.switchTheme()` 已由 [evaluateActiveTheme] 调过，
     * 因此 `setColorScheme()` 在设置页也能正常算出生效配色。
     *
     * 幂等：已经加载过就直接返回，不会把用户当前选择重置掉。
     */
    fun ensureLoadedForSettings(configuration: Configuration) {
        if (_activeTheme != null) return
        _activeTheme = evaluateActiveTheme()
    }
    fun selectTheme(configId: String) {
        val resolvedTheme = getThemeById(configId)
        val theme = resolvedTheme.theme
        KeyActionManager.resetCache()
        FontManager.resetCache(theme)
        ColorManager.switchTheme(theme)
        LiquidData.init(theme)
        activeTheme = theme
        prefs.selectedTheme.setValue(resolvedTheme.configId)
    }
}
