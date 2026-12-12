/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.content.ClipData
import android.os.Bundle
import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import com.osfans.trime.R
import com.osfans.trime.core.RimeRuntimeSnapshot
import com.osfans.trime.core.RimeRuntimeState
import com.osfans.trime.core.statusTextRes
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.prefs.PreferenceDelegate
import com.osfans.trime.data.theme.DEFAULT_THEME_ID
import com.osfans.trime.data.theme.ThemeManager
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DELAY_MAX_MS
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DELAY_STEP_MS
import com.osfans.trime.databinding.FragmentMainBinding
import com.osfans.trime.ime.candidates.bilingual.BilingualCandidateSource
import com.osfans.trime.ui.common.PaddingPreferenceFragment
import com.osfans.trime.util.addCategory
import com.osfans.trime.util.addPreference
import com.osfans.trime.util.navigateWithAnim
import com.osfans.trime.util.setup
import com.osfans.trime.util.toast
import kotlinx.coroutines.launch
import splitties.systemservices.clipboardManager

class MainFragment : Fragment(R.layout.fragment_main) {
    private val prefs = AppPrefs.defaultInstance()
    private val viewModel: MainViewModel by activityViewModels()

    private var viewBinding: FragmentMainBinding? = null
    private val binding: FragmentMainBinding
        get() = requireNotNull(viewBinding)

    private var updatingUi = false

    private val learningHistoryListener = PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
        renderLearningSetting()
    }
    private val feedbackListener =
        PreferenceDelegate.OnChangeListener<AppPrefs.Keyboard.FeedbackPreset> { _, _ ->
            renderFeedbackSetting()
        }
    private val spacebarSlideListener = PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
        renderErgonomicsSettings()
    }
    private val backspaceSlideListener = PreferenceDelegate.OnChangeListener<Boolean> { _, _ ->
        renderErgonomicsSettings()
    }
    private val heightModeListener =
        PreferenceDelegate.OnChangeListener<AppPrefs.Keyboard.KeyboardHeightMode> { _, _ ->
            renderErgonomicsSettings()
        }
    private val oneHandModeListener =
        PreferenceDelegate.OnChangeListener<AppPrefs.Keyboard.OneHandMode> { _, _ ->
            renderErgonomicsSettings()
        }
    private val themeListener = PreferenceDelegate.OnChangeListener<String> { _, _ ->
        renderErgonomicsSettings()
    }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewBinding = FragmentMainBinding.bind(view)
        setupEngineStatus()
        setupCandidateSettings()
        setupLearningSettings()
        setupErgonomicsSettings()
        setupFeedbackSettings()
        setupHandwritingEntry()
        registerPreferenceListeners()
        renderAllSettings()
        viewModel.disableTopOptionsMenu()
    }

    override fun onStart() {
        super.onStart()
        renderAllSettings()
    }

    override fun onDestroyView() {
        unregisterPreferenceListeners()
        viewBinding = null
        super.onDestroyView()
    }

    private fun setupCandidateSettings() {
        binding.smartCorrectionSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) prefs.pinyin.smartCorrection.setValue(checked)
        }
    }

    private fun setupEngineStatus() {
        binding.repairEngineButton.setOnClickListener { RimeDaemon.repairRime() }
        binding.copyDiagnosticsButton.setOnClickListener {
            clipboardManager.setPrimaryClip(
                ClipData.newPlainText(
                    getString(R.string.rime_runtime_diagnostics_label),
                    RimeDaemon.diagnosticText(),
                ),
            )
            requireContext().toast(R.string.rime_runtime_diagnostics_copied)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                RimeDaemon.runtimeSnapshot.collect(::renderEngineStatus)
            }
        }
    }

    private fun renderEngineStatus(snapshot: RimeRuntimeSnapshot) {
        if (viewBinding == null) return
        val state = RimeDaemon.runtimeState.value
        // 引擎行只在失败时亮出；藏的时候连外层白卡一起藏，不然卡片的上下 margin
        // 会在页顶留一条空壳（同候选数行的做法）。
        (binding.engineStatusCard.parent as View).isVisible = state == RimeRuntimeState.FAILED
        binding.engineStatusCard.isVisible = state == RimeRuntimeState.FAILED
        when (state) {
            RimeRuntimeState.PREPARING -> {
                binding.engineStatusTitle.setText(R.string.rime_runtime_preparing)
                binding.engineStatusSummary.setText(snapshot.phase.statusTextRes)
                binding.repairEngineButton.isVisible = false
            }
            RimeRuntimeState.READY -> {
                binding.engineStatusTitle.setText(R.string.rime_runtime_ready)
                binding.engineStatusSummary.setText(R.string.rime_runtime_ready_summary)
                binding.repairEngineButton.isVisible = false
            }
            RimeRuntimeState.FAILED -> {
                binding.engineStatusTitle.setText(R.string.rime_runtime_failed)
                binding.engineStatusSummary.setText(R.string.rime_runtime_failed_summary)
                binding.repairEngineButton.isVisible = true
            }
        }
    }

    private fun setupFeedbackSettings() {
        bindSegmentButtons(
            listOf(
                binding.feedbackSilent to AppPrefs.Keyboard.FeedbackPreset.SILENT,
                binding.feedbackSoftSound to AppPrefs.Keyboard.FeedbackPreset.SOFT_SOUND,
                binding.feedbackSoftHaptic to AppPrefs.Keyboard.FeedbackPreset.SOFT_HAPTIC,
                binding.feedbackSoundHaptic to AppPrefs.Keyboard.FeedbackPreset.SOUND_HAPTIC,
            ),
        ) { preset ->
            prefs.keyboard.applyFeedbackPreset(preset)
            prefs.keyboard.feedbackPreset.setValue(preset)
        }
        binding.customFeedbackAction.setOnClickListener {
            findNavController().navigateWithAnim(NavigationRoute.VirtualKeyboard)
        }
    }

    /** 手写设置入口（2026-11-16）：从软件首页挪进来，单独占一组。 */
    private fun setupHandwritingEntry() {
        binding.handwritingSettingsAction.setOnClickListener {
            findNavController().navigateWithAnim(NavigationRoute.Handwriting)
        }
    }

    private fun setupErgonomicsSettings() {
        binding.spacebarSlideCursorSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) prefs.keyboard.spacebarSlideCursor.setValue(checked)
        }
        binding.backspaceSlideDeleteSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) prefs.keyboard.backspaceSlideDelete.setValue(checked)
        }
        bindSegmentButtons(
            listOf(
                binding.heightCompact to AppPrefs.Keyboard.KeyboardHeightMode.COMPACT,
                binding.heightStandard to AppPrefs.Keyboard.KeyboardHeightMode.STANDARD,
                binding.heightRoomy to AppPrefs.Keyboard.KeyboardHeightMode.ROOMY,
            ),
        ) { prefs.keyboard.heightMode.setValue(it) }
        bindSegmentButtons(
            listOf(
                binding.oneHandOff to AppPrefs.Keyboard.OneHandMode.OFF,
                binding.oneHandLeft to AppPrefs.Keyboard.OneHandMode.LEFT,
                binding.oneHandRight to AppPrefs.Keyboard.OneHandMode.RIGHT,
            ),
        ) { prefs.keyboard.oneHandMode.setValue(it) }
    }

    private fun setupLearningSettings() {
        binding.learningHistorySwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingUi) prefs.candidates.learningHistoryEnabled.setValue(checked)
        }
    }

    private fun registerPreferenceListeners() {
        prefs.candidates.learningHistoryEnabled.registerOnChangeListener(learningHistoryListener)
        prefs.keyboard.feedbackPreset.registerOnChangeListener(feedbackListener)
        prefs.keyboard.spacebarSlideCursor.registerOnChangeListener(spacebarSlideListener)
        prefs.keyboard.backspaceSlideDelete.registerOnChangeListener(backspaceSlideListener)
        prefs.keyboard.heightMode.registerOnChangeListener(heightModeListener)
        prefs.keyboard.oneHandMode.registerOnChangeListener(oneHandModeListener)
        ThemeManager.prefs.selectedTheme.registerOnChangeListener(themeListener)
    }

    private fun unregisterPreferenceListeners() {
        prefs.candidates.learningHistoryEnabled.unregisterOnChangeListener(learningHistoryListener)
        prefs.keyboard.feedbackPreset.unregisterOnChangeListener(feedbackListener)
        prefs.keyboard.spacebarSlideCursor.unregisterOnChangeListener(spacebarSlideListener)
        prefs.keyboard.backspaceSlideDelete.unregisterOnChangeListener(backspaceSlideListener)
        prefs.keyboard.heightMode.unregisterOnChangeListener(heightModeListener)
        prefs.keyboard.oneHandMode.unregisterOnChangeListener(oneHandModeListener)
        ThemeManager.prefs.selectedTheme.unregisterOnChangeListener(themeListener)
    }

    private fun renderAllSettings() {
        if (viewBinding == null) return
        renderCandidateSettings()
        renderLearningSetting()
        renderErgonomicsSettings()
        renderFeedbackSetting()
    }

    private fun renderCandidateSettings() {
        if (viewBinding == null) return
        updatingUi = true
        binding.smartCorrectionSwitch.isChecked = prefs.pinyin.smartCorrection.getValue()
        // 候选数没有可选项了：首屏按栏宽能放几个放几个，见 fitCompactCandidateRow
        updatingUi = false
    }

    private fun renderFeedbackSetting() {
        if (viewBinding == null) return
        val preset = prefs.keyboard.feedbackPreset.getValue()
        selectSegment(
            listOf(
                binding.feedbackSilent to AppPrefs.Keyboard.FeedbackPreset.SILENT,
                binding.feedbackSoftSound to AppPrefs.Keyboard.FeedbackPreset.SOFT_SOUND,
                binding.feedbackSoftHaptic to AppPrefs.Keyboard.FeedbackPreset.SOFT_HAPTIC,
                binding.feedbackSoundHaptic to AppPrefs.Keyboard.FeedbackPreset.SOUND_HAPTIC,
            ),
            preset,
        )
        binding.customFeedbackAction.isVisible = preset == AppPrefs.Keyboard.FeedbackPreset.CUSTOM
        // 分隔线跟这行同生同灭：行 GONE 时留着线会在卡底露一条孤线（2026-11-15 一卡一组重组）。
        binding.customFeedbackDivider.isVisible = preset == AppPrefs.Keyboard.FeedbackPreset.CUSTOM
    }

    private fun renderErgonomicsSettings() {
        if (viewBinding == null) return
        val keyboard = prefs.keyboard
        val controlsEnabled = ThemeManager.prefs.selectedTheme.getValue() == DEFAULT_THEME_ID
        updatingUi = true
        binding.spacebarSlideCursorSwitch.isChecked = keyboard.spacebarSlideCursor.getValue()
        binding.backspaceSlideDeleteSwitch.isChecked = keyboard.backspaceSlideDelete.getValue()
        selectSegment(
            listOf(
                binding.heightCompact to AppPrefs.Keyboard.KeyboardHeightMode.COMPACT,
                binding.heightStandard to AppPrefs.Keyboard.KeyboardHeightMode.STANDARD,
                binding.heightRoomy to AppPrefs.Keyboard.KeyboardHeightMode.ROOMY,
            ),
            keyboard.heightMode.getValue(),
        )
        selectSegment(
            listOf(
                binding.oneHandOff to AppPrefs.Keyboard.OneHandMode.OFF,
                binding.oneHandLeft to AppPrefs.Keyboard.OneHandMode.LEFT,
                binding.oneHandRight to AppPrefs.Keyboard.OneHandMode.RIGHT,
            ),
            keyboard.oneHandMode.getValue(),
        )
        ergonomicsControls().forEach { it.isEnabled = controlsEnabled }
        binding.ergonomicsOptions.alpha = if (controlsEnabled) ENABLED_ALPHA else DISABLED_ALPHA
        updatingUi = false
    }

    private fun ergonomicsControls(): List<View> = listOf(
        binding.spacebarSlideCursorSwitch,
        binding.backspaceSlideDeleteSwitch,
        binding.heightCompact,
        binding.heightStandard,
        binding.heightRoomy,
        binding.oneHandOff,
        binding.oneHandLeft,
        binding.oneHandRight,
    )

    private fun renderLearningSetting() {
        if (viewBinding == null) return
        updatingUi = true
        binding.learningHistorySwitch.isChecked = prefs.candidates.learningHistoryEnabled.getValue()
        updatingUi = false
    }

    private fun <T> bindSegmentButtons(
        choices: List<Pair<AppCompatButton, T>>,
        onSelected: (T) -> Unit,
    ) {
        choices.forEach { (button, value) ->
            button.setOnClickListener { onSelected(value) }
        }
    }

    private fun <T> selectSegment(
        choices: List<Pair<AppCompatButton, T>>,
        selected: T,
    ) {
        choices.forEach { (button, value) ->
            button.isSelected = value == selected
        }
    }

    private companion object {
        const val TRANSLATION_DELAY_STEP_MS = 100
        const val TRANSLATION_DELAY_STEPS = 10
        const val ENABLED_ALPHA = 1f
        const val DISABLED_ALPHA = 0.42f
    }
}

class AllSettingsFragment : PaddingPreferenceFragment() {
    // 设置首页的 7 行是平级导航入口，不是同一组设置项：各自独立成卡，不加组标题
    // （2026-11-15 用户明确要求「设置首页不用加，都分开就行」）。
    override val separateEveryRow: Boolean = true

    private val prefs = AppPrefs.defaultInstance()
    private var appearanceRow: Preference? = null
    private var translationRow: Preference? = null

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        val ctx = requireContext()
        fun row(
            @StringRes title: Int,
            @StringRes summary: Int,
            @DrawableRes icon: Int,
            route: NavigationRoute,
        ): Preference = Preference(ctx).apply {
            // 2026-12-12：设置首页 6 行的摘要是整句描述，必须用专门的入口卡布局
            // （标题在上、描述在下、统一高度）。用默认的单行偏好布局会把标题挤成竖排、
            // 各卡高度不一。条目详情见 res/layout/keywords_preference_entry.xml。
            layoutResource = R.layout.keywords_preference_entry
            setup(ctx.getString(title), ctx.getString(summary), icon) {
                findNavController().navigateWithAnim(route)
            }
        }
        // 行序就是原来「基础／数据／关于」三组的顺序，只是不再显示组名
        preferenceScreen = preferenceManager.createPreferenceScreen(ctx).apply {
            appearanceRow = row(
                R.string.product_theme,
                R.string.product_theme_summary,
                R.drawable.ic_baseline_color_lens_24,
                NavigationRoute.Appearance,
            ).also { addPreference(it) }
            addPreference(
                row(
                    R.string.home_input_preferences,
                    R.string.home_input_summary,
                    R.drawable.ic_baseline_keyboard_24,
                    NavigationRoute.InputPreferences,
                ),
            )
            translationRow = row(
                R.string.home_translation,
                R.string.home_cloud_optional,
                R.drawable.ic_keywords_translate_24,
                NavigationRoute.LanguageSettings,
            ).also { addPreference(it) }
            // 2026-11-16：「我的单词」入口只留在软件首页，设置首页不再重复放一份。
            // 设置页是「改参数」的地方，词表是「看数据」的地方，两个入口并存只会让人
            // 分不清该去哪；首页那张学习卡已经直达 InputFootprints。
            addPreference(
                row(
                    R.string.product_privacy_data,
                    R.string.product_privacy_data_summary,
                    R.drawable.ic_baseline_lock_24,
                    NavigationRoute.PrivacyData,
                ),
            )
            addPreference(
                row(
                    R.string.product_expert,
                    R.string.product_expert_summary,
                    R.drawable.ic_baseline_settings_24,
                    NavigationRoute.Expert,
                ),
            )
            addPreference(
                row(
                    R.string.about,
                    R.string.product_about_summary,
                    R.drawable.ic_baseline_info_24,
                    NavigationRoute.About,
                ),
            )
        }
        renderValues()
    }

    override fun onResume() {
        super.onResume()
        renderValues()
    }

    // 「值」列：配色与译词模式是用户最常回头确认的两项，不值得为它们进二级页
    private fun renderValues() {
        val ctx = requireContext()
        keyboardThemeName(ctx, ThemeManager.prefs.normalModeColor.getValue())
            .let { appearanceRow?.summary = it }
        translationRow?.summary = ctx.getString(prefs.candidates.compactTranslationMode.getValue().stringRes)
    }
}

class ExpertSettingsFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        // 2026-11-15 加组标题：此前 5 个入口挤在一张卡里，读起来是一串无分类的清单。
        // 分成「输入与方案」「高级」两组动静分开（前三个是配置，后两个是低频/实验项）。
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.settings_group_input_config) {
                for ((title, route) in listOf(
                    R.string.schemata to NavigationRoute.SchemaList,
                    R.string.user_dictionary to NavigationRoute.UserDict,
                    R.string.profile to NavigationRoute.Profile,
                )) {
                    addPreference(title) { findNavController().navigateWithAnim(route) }
                }
            }
            addCategory(R.string.settings_group_advanced) {
                for ((title, route) in listOf(
                    R.string.general to NavigationRoute.General,
                    R.string.candidates_window to NavigationRoute.CandidatesWindow,
                )) {
                    addPreference(title) { findNavController().navigateWithAnim(route) }
                }
            }
        }
    }
}

class PrivacyDataFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        // 2026-11-15 加组标题：隐私声明 / 系统通知 与 剪贴板 / 常用语 是两类东西。
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addCategory(R.string.settings_group_privacy) {
                // 两行的摘要都是整句，用两行入口卡（标题上、描述下），单行布局会把它们挤短。
                addPreference(
                    Preference(context).apply {
                        layoutResource = R.layout.keywords_preference_entry
                        setup(context.getString(R.string.privacy_policy), context.getString(R.string.product_privacy_summary)) {
                            findNavController().navigateWithAnim(NavigationRoute.PrivacyPolicy)
                        }
                    },
                )
                addPreference(
                    Preference(context).apply {
                        layoutResource = R.layout.keywords_preference_entry
                        setup(context.getString(R.string.product_notifications), context.getString(R.string.product_notifications_summary)) {
                            val ctx = requireContext()
                            val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                            } else {
                                android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${ctx.packageName}"))
                            }
                            startActivity(intent)
                        }
                    },
                )
            }
            addCategory(R.string.settings_group_data_manage) {
                addPreference(R.string.ime_clip_settings) { findNavController().navigateWithAnim(NavigationRoute.Clipboard) }
                addPreference(R.string.ime_common_phrases) { findNavController().navigateWithAnim(NavigationRoute.CommonPhrases) }
            }
        }
    }
}

class PrivacyPolicyFragment : PaddingPreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        preferenceScreen = preferenceManager.createPreferenceScreen(requireContext()).apply {
            addPreference(R.string.privacy_policy, R.string.keywords_privacy_policy)
            getPreference(0).isSelectable = false
        }
    }
}
