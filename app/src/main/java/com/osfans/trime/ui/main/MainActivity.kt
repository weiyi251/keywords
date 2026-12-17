/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.Menu
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.graphics.drawable.DrawerArrowDrawable
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.forEach
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.fragment.NavHostFragment
import com.osfans.trime.BuildConfig
import com.osfans.trime.R
import com.osfans.trime.daemon.launchOnReady
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.soundeffect.SoundEffectManager
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.databinding.ActivityMainBinding
import com.osfans.trime.ui.setup.SetupActivity
import com.osfans.trime.ui.setup.SetupLaunchPolicy
import com.osfans.trime.util.item
import com.osfans.trime.util.parcelable
import com.osfans.trime.util.startActivity
import splitties.views.topPadding
import timber.log.Timber

class MainActivity : AppCompatActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val uiMode by AppPrefs.defaultInstance().advanced.uiMode

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController
    private var testInputPanel: TestInputPanel? = null
    private var defaultNavigationBarColor: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        val uiMode =
            when (uiMode) {
                AppPrefs.Advanced.UiMode.AUTO -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
                AppPrefs.Advanced.UiMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
                AppPrefs.Advanced.UiMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            }
        AppCompatDelegate.setDefaultNightMode(uiMode)
        super.onCreate(savedInstanceState)
        viewModel.rime // Start preparing offline data before inflating the settings UI.
        // 设置页与输入法服务是两个进程：ThemeManager 过去只在 TrimeInputMethodService 里 init，
        // 于是从桌面直接进「主题」页时 ThemeManager.activeThemeOrNull 是 null，
        // 配色色卡取不到颜色、点了也没反应（2026-11-15「配色预设选择不了」的真因）。
        // 这里补一次「只读」加载；真正的渲染侧初始化仍由输入法服务负责。
        runCatching { ThemeManager.ensureLoadedForSettings(resources.configuration) }
            .onFailure { Timber.w(it, "Unable to load theme for settings") }
        enableEdgeToEdge()
        defaultNavigationBarColor = window.navigationBarColor
        binding = ActivityMainBinding.inflate(layoutInflater)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, windowInsets ->
            val systemBars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            binding.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                leftMargin = systemBars.left
                rightMargin = systemBars.right
                bottomMargin = maxOf(systemBars.bottom, ime.bottom)
            }
            binding.mainToolbar.root.topPadding = systemBars.top
            windowInsets
        }
        ViewCompat.setWindowInsetsAnimationCallback(
            binding.root,
            object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_STOP) {
                override fun onProgress(
                    insets: WindowInsetsCompat,
                    runningAnimations: List<WindowInsetsAnimationCompat?>,
                ): WindowInsetsCompat {
                    val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
                    val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
                    binding.root.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                        bottomMargin = maxOf(systemBars.bottom, ime.bottom)
                    }
                    return insets
                }
            },
        )
        WindowCompat
            .getInsetsController(window, window.decorView)
            .isAppearanceLightStatusBars = false

        setContentView(binding.root)
        // always show toolbar back arrow icon
        binding.mainToolbar.toolbar.navigationIcon =
            DrawerArrowDrawable(this).apply {
                progress = 1f
                color = ContextCompat.getColor(this@MainActivity, R.color.toolbarForegroundColor)
            }
        // show menu icon and other action icons on toolbar
        // don't use `setSupportActionBar(binding.toolbar)` here,
        // because navController would change toolbar title, we need to control it by ourselves
        setupToolbarMenu(binding.mainToolbar.toolbar.menu)
        navController = binding.navHostFragment.getFragment<NavHostFragment>().navController
        navController.graph = NavigationRoute.createGraph(navController)
        setupFloatingNavBar()
        binding.mainToolbar.toolbar.setNavigationOnClickListener {
            // prevent navigate up when child fragment has enabled `OnBackPressedCallback`
            if (onBackPressedDispatcher.hasEnabledCallbacks()) {
                onBackPressedDispatcher.onBackPressed()
                return@setNavigationOnClickListener
            }
            // "minimize" the activity if we can't go back
            navController.navigateUp() || onSupportNavigateUp() || moveTaskToBack(false)
        }
        onBackPressedDispatcher.addCallback {
            if (binding.testInputPanel.isVisible) {
                binding.testInputPanel.dismiss()
            } else {
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        }
        testInputPanel = binding.testInputPanel
        testInputPanel?.onDismiss = { binding.floatingNavBar.setBarVisible(true) }
        // 面板可见性以布局为准：dismiss 动画结束才翻 isVisible，这里在翻转当帧就把导航栏滑回。
        binding.testInputPanel.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            binding.floatingNavBar.setBarVisible(!v.isVisible)
        }
        viewModel.toolbarTitle.observe(this) {
            binding.mainToolbar.toolbar.title = it
        }
        navController.addOnDestinationChangedListener { _, dest, _ ->
            dest.label?.let { viewModel.setToolbarTitle(it.toString()) }
            val isMain = dest.hasRoute<NavigationRoute.Main>()
            val isWords = !isMain
            binding.mainToolbar.root.isVisible = !isMain
            binding.mainToolbar.toolbar.subtitle = ""
            val toolbarColor = ContextCompat.getColor(this, if (isWords) R.color.keywords_cocoa else R.color.toolbarForegroundColor)
            binding.mainToolbar.root.setBackgroundColor(ContextCompat.getColor(this, if (isWords) R.color.keywords_page_background else R.color.colorPrimary))
            binding.mainToolbar.toolbar.setBackgroundColor(ContextCompat.getColor(this, if (isWords) R.color.keywords_page_background else R.color.colorPrimary))
            binding.mainToolbar.toolbar.setTitleTextColor(toolbarColor)
            binding.mainToolbar.toolbar.navigationIcon?.setTint(toolbarColor)
            (binding.mainToolbar.toolbar.navigationIcon as? DrawerArrowDrawable)?.color = toolbarColor
            binding.mainToolbar.toolbar.overflowIcon?.setTint(toolbarColor)
            for (index in 0 until binding.mainToolbar.toolbar.menu.size()) {
                binding.mainToolbar.toolbar.menu.getItem(index).icon?.setTint(toolbarColor)
            }
            updateSystemBars(isMain, isWords)
            updateFloatingNavBar(dest)
        }
        // 监听器只回调后续变化；首次进入（含 deep link）主动同步一次选中态。
        navController.currentDestination?.let(::updateFloatingNavBar)

        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        processIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        processIntent(intent)
    }

    private fun processIntent(intent: Intent?): Boolean {
        val showTestInput = intent?.getBooleanExtra(EXTRA_SHOW_TEST_INPUT, false) == true
        val action = intent?.action
        if (SetupLaunchPolicy.shouldOpenSetup(action, showTestInput, SetupActivity.shouldSetup())) {
            startActivity<SetupActivity>()
            return true
        }
        if (showTestInput) {
            intent.removeExtra(EXTRA_SHOW_TEST_INPUT)
            navController.popBackStack(NavigationRoute.Main, false)
            testInputPanel?.post(::showTestInputPanel)
            return true
        }
        return when (action) {
            Intent.ACTION_RUN -> {
                intent.parcelable<NavigationRoute>(EXTRA_SETTINGS_ROUTE)?.let { route ->
                    testInputPanel?.dismiss()
                    navController.popBackStack(NavigationRoute.Main, false)
                    navController.navigate(route)
                    true
                } ?: false
            }
            else -> false
        }
    }

    private fun setupToolbarMenu(menu: Menu) {
        val optionMenuItems = listOf(
            menu.item(R.string.home_try, R.drawable.ic_baseline_keyboard_24, showAsAction = true) {
                showTestInputPanel()
            },
            menu.item(R.string.about) {
                navController.navigate(NavigationRoute.About)
            },
        )
        optionMenuItems.forEach { item ->
            viewModel.topOptionsMenu.observe(this) { enabled ->
                item.isVisible = enabled
            }
        }
        menu.item(R.string.edit, R.drawable.ic_baseline_edit_24, showAsAction = true) {
            viewModel.toolbarEditButtonOnClickListener.value?.invoke()
        }.apply {
            viewModel.toolbarEditButtonVisible.observe(this@MainActivity) {
                isVisible = it
            }
        }
        menu.item(R.string.delete, R.drawable.ic_baseline_delete_24, showAsAction = true) {
            viewModel.toolbarDeleteButtonOnClickListener.value?.invoke()
        }.apply {
            viewModel.toolbarDeleteButtonOnClickListener.observe(this@MainActivity) {
                isVisible = it != null
            }
        }
        menu.forEach { item ->
            // show menu item on demand
            item.isVisible = false
        }
    }

    override fun onResume() {
        super.onResume()
        SoundEffectManager.init()
    }

    override fun onStop() {
        super.onStop()
        testInputPanel?.dismiss()
    }

    override fun onDestroy() {
        testInputPanel = null
        super.onDestroy()
    }

    internal fun showTestInputPanel() {
        binding.floatingNavBar.setBarVisible(false)
        testInputPanel?.show(window)
    }

    /** 底部悬浮导航：首页 / 常用语 / 主题 / 设置，四个顶层页。 */
    private fun setupFloatingNavBar() {
        binding.floatingNavBar.setItems(
            listOf(R.string.nav_home, R.string.nav_phrases, R.string.nav_theme, R.string.nav_settings),
            listOf(
                R.drawable.ic_nav_home_24,
                R.drawable.ic_baseline_book_24,
                R.drawable.ic_baseline_color_lens_24,
                R.drawable.ic_baseline_settings_24,
            ),
        ) { index -> navigateTab(index) }
    }

    private fun navigateTab(index: Int) {
        val route =
            when (index) {
                0 -> NavigationRoute.Main
                1 -> NavigationRoute.CommonPhrases
                2 -> NavigationRoute.Appearance
                3 -> NavigationRoute.AllSettings
                else -> return
            }
        navController.navigate(route) {
            popUpTo(NavigationRoute.Main) { inclusive = false }
            launchSingleTop = true
        }
    }

    /** 子页面归属于哪个顶层标签；不在清单里的保持当前选中。 */
    private fun updateFloatingNavBar(dest: NavDestination) {
        val tab =
            when {
                dest.hasRoute<NavigationRoute.Main>() -> 0
                dest.hasRoute<NavigationRoute.TypingStats>() -> 0
                dest.hasRoute<NavigationRoute.InputFootprints>() -> 0
                dest.hasRoute<NavigationRoute.CommonPhrases>() -> 1
                dest.hasRoute<NavigationRoute.Appearance>() -> 2
                dest.hasRoute<NavigationRoute.AllSettings>() -> 3
                dest.hasRoute<NavigationRoute.InputPreferences>() -> 3
                dest.hasRoute<NavigationRoute.Expert>() -> 3
                dest.hasRoute<NavigationRoute.PrivacyData>() -> 3
                dest.hasRoute<NavigationRoute.PrivacyPolicy>() -> 3
                dest.hasRoute<NavigationRoute.About>() -> 3
                dest.hasRoute<NavigationRoute.License>() -> 3
                dest.hasRoute<NavigationRoute.SchemaList>() -> 3
                dest.hasRoute<NavigationRoute.General>() -> 3
                dest.hasRoute<NavigationRoute.VirtualKeyboard>() -> 3
                dest.hasRoute<NavigationRoute.CandidatesWindow>() -> 3
                dest.hasRoute<NavigationRoute.EmojiCustomization>() -> 3
                dest.hasRoute<NavigationRoute.Clipboard>() -> 3
                dest.hasRoute<NavigationRoute.CloudTranslation>() -> 3
                dest.hasRoute<NavigationRoute.LanguageSettings>() -> 3
                dest.hasRoute<NavigationRoute.Handwriting>() -> 3
                else -> null
            }
        tab?.let { binding.floatingNavBar.select(it) }
    }

    private fun updateSystemBars(isMain: Boolean, isWords: Boolean = false) {
        val isNightMode =
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
                Configuration.UI_MODE_NIGHT_YES
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        // 首页与「我的单词」用同一套页面底色，两个分支逐行相同；其余页面（设置等）走深色品牌头。
        if (isMain || isWords) {
            window.statusBarColor = ContextCompat.getColor(this, R.color.keywords_page_background)
            window.navigationBarColor = ContextCompat.getColor(this, R.color.keywords_page_background)
            controller.isAppearanceLightStatusBars = !isNightMode
            controller.isAppearanceLightNavigationBars = !isNightMode
        } else {
            window.statusBarColor = ContextCompat.getColor(this, R.color.colorPrimaryDark)
            window.navigationBarColor = defaultNavigationBarColor
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = isNightMode.not()
        }
    }

    companion object {
        const val EXTRA_SETTINGS_ROUTE = "${BuildConfig.APPLICATION_ID}.EXTRA_SETTINGS_ROUTE"
        const val EXTRA_SHOW_TEST_INPUT = "${BuildConfig.APPLICATION_ID}.EXTRA_SHOW_TEST_INPUT"
    }
}
