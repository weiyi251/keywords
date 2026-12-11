/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.prefs

import android.content.SharedPreferences
import androidx.annotation.Keep
import com.osfans.trime.R
import com.osfans.trime.data.base.DataManager
import com.osfans.trime.data.footprints.BUILTIN_WORDBOOKS_NEVER_SEEDED
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DEBOUNCE_MS
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DELAY_MAX_MS
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DELAY_STEP_MS
import com.osfans.trime.data.translation.CandidateTranslationSourceMode
import com.osfans.trime.data.translation.CloudTranslationProviderType
import com.osfans.trime.data.translation.resolveCandidateTranslationSourceMode
import com.osfans.trime.ime.candidates.bilingual.BILINGUAL_TRANSLATION_DELAY_DEFAULT_MS
import com.osfans.trime.ime.candidates.bilingual.BILINGUAL_TRANSLATION_DELAY_MAX_MS
import com.osfans.trime.ime.candidates.bilingual.BILINGUAL_TRANSLATION_DELAY_MIN_MS
import com.osfans.trime.ime.candidates.bilingual.BILINGUAL_TRANSLATION_DELAY_STEP_MS
import com.osfans.trime.ime.candidates.bilingual.BilingualCandidateSource
import com.osfans.trime.ime.candidates.bilingual.DEFAULT_BILINGUAL_SOURCE
import com.osfans.trime.ime.candidates.compact.CompactCandidateMode
import com.osfans.trime.ime.candidates.compact.CompactTranslationMode
import com.osfans.trime.ime.candidates.compact.DEFAULT_COMPACT_TRANSLATION_MODE
import com.osfans.trime.ime.candidates.emoji.DEFAULT_EMOJI_CANDIDATE_COUNT
import com.osfans.trime.ime.candidates.popup.PopupCandidatesLayout
import com.osfans.trime.ime.candidates.popup.PopupCandidatesMode
import com.osfans.trime.ime.composition.PopupPosition
import com.osfans.trime.ime.core.InlinePreeditMode
import com.osfans.trime.util.InputMethodUtils

/**
 * 手写第一候选「停顿自动上屏」的延时范围与默认值（毫秒）。
 *
 * 上限 3000ms 是刻意的：再长就失去「自动」的意义，用户会以为坏了；
 * 下限 300ms 防止选项被调成几乎没有停顿就上屏，那等于没有确认环节。
 *
 * 默认值 2026-10-26 从 1200 降到 700：用户复测「自动上屏没用」时，默认档已改为
 * 停顿上屏，1200ms 的等待在真机上会被读成「没反应」。700ms 刚好卡在
 * 「写完一个字手还没离开屏」与「想再改主意」之间；嫌快的可以在设置页调回 1200。
 */
const val MIN_AUTO_COMMIT_DELAY_MS = 300
const val MAX_AUTO_COMMIT_DELAY_MS = 3000
const val DEFAULT_AUTO_COMMIT_DELAY_MS = 700
const val AUTO_COMMIT_DELAY_STEP_MS = 100

/**
 * 抬笔后多久开始**预识别**（毫秒）。
 *
 * 这是「候选出来慢」的真因所在：原实现只用一个 [DEFAULT_AUTO_COMMIT_DELAY_MS] 级别的
 * 800ms 定时器，抬笔后必须干等 800ms 才**开始**识别，加上识别本身的耗时，
 * 用户感知就是「卡一下才出候选」。现在拆成两级：
 * - 抬笔 [HANDWRITING_PREVIEW_DELAY_MS] 后先识别一次、只显示候选（不上屏）；
 * - 上屏时机由 [AppPrefs.Handwriting.AutoCommit] 单独决定。
 *
 * 取 200ms 的依据：正常连写两笔之间的间隔约 100~250ms，小于它就可能在字没写完时
 * 抢跑识别；200ms 是「不抢跑」与「候选快」之间的折中，且预识别只显示不上屏，
 * 即使抢跑也只是候选跳一下，不会写错字。
 */
const val HANDWRITING_PREVIEW_DELAY_MS = 200L

/**
 * 抬笔后安静多久才把第一候选送进编辑器（毫秒），**离屏书写**（默认档）用这个值。
 *
 * 2026-10-27 第二轮实测教训：这个值上一版定的是 350ms，用户立刻反馈
 * 「没写完，就停顿一点就上屏了」。350ms 比「一个字内部两笔之间」的自然停顿还短
 * （写「王」四笔，笔与笔之间常停 400~600ms），于是第一笔刚停就被当成写完，
 * 识别成「一」直接送进去。
 *
 * 800ms 的依据：它是本项目最早用过的停顿阈值（`COMMIT_DELAY_MS`），当时真机 probe
 * 实测「挺顺手的」；笔间停顿几乎不会超过它，而写完一个字之后人自然会停更久。
 * 候选仍然在 200ms 时就显示出来了，所以「反应快」由预识别负责，
 * 这个值只决定「什么时候算写完」，两者不再互相牵制。
 */
const val HANDWRITING_COMMIT_SETTLE_MS = 800L

/**
 * 「写完就上屏」档（[AppPrefs.Handwriting.AutoCommit.ON_RECOGNITION]）的静默窗口。
 *
 * 这档要的是**最快**进去，但**不能是 0**：单字常有多笔（「十」两笔、「王」四笔），
 * 抬笔就上屏会把第一笔识别成「一」直接送进去——那正是 2026-10-27 第一版的做法
 * （350ms）被用户否掉的原因，0 只会更糟。
 *
 * 500ms 是「比默认档明显快、又不至于在正常笔间停顿上抢跑」的折中：
 * 刻意写字的人笔间停顿多在 300~450ms，500ms 刚好跨过去；
 * 真嫌慢可以在设置页的「停顿多久后上屏」调，或干脆用默认档。
 */
const val HANDWRITING_FAST_COMMIT_SETTLE_MS = 500L

/**
 * Helper class for an organized access to the shared preferences.
 */
class AppPrefs(
    private val shared: SharedPreferences,
) {
    private val providers = mutableListOf<PreferenceDelegateProvider>()

    fun <T : PreferenceDelegateProvider> registerProvider(providerF: (SharedPreferences) -> T): T {
        val provider = providerF(shared)
        providers.add(provider)
        return provider
    }

    private fun <T : PreferenceDelegateProvider> T.register() = this.apply {
        registerProvider { this }
    }

    val internal = Internal(shared)
    val general = General(shared).register()
    val pinyin = Pinyin(shared).register()
    val profile = Profile(shared).register()
    val keyboard = Keyboard(shared).register()
    val candidates = Candidates(shared).register()
    val cloudTranslation = CloudTranslation(shared).register()
    val clipboard = Clipboard(shared).register()
    val handwriting = Handwriting(shared).register()
    val advanced = Advanced(shared).register()

    @Keep
    private val onSharedPreferenceChangeListener =
        SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null) return@OnSharedPreferenceChangeListener
            providers.forEach {
                it.notifyChange(key)
            }
        }

    companion object {
        private var defaultInstance: AppPrefs? = null

        fun initDefault(sharedPreferences: SharedPreferences): AppPrefs {
            val instance = AppPrefs(sharedPreferences)
            defaultInstance = instance
            sharedPreferences.registerOnSharedPreferenceChangeListener(
                defaultInstance().onSharedPreferenceChangeListener,
            )
            return instance
        }

        fun defaultInstance(): AppPrefs = defaultInstance
            ?: throw UninitializedPropertyAccessException(
                """
                    Default preferences not initialized! Make sure to call initDefault()
                    before accessing the default preferences.
                """.trimIndent(),
            )
    }

    class Internal(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared) {
        companion object {
            const val PID = "general__pid"
            const val PRIVATE_RIME_DATA_MIGRATED = "internal_private_rime_data_migrated"
            const val PINYIN_CORRECTION_CONFIG_HASH = "internal_pinyin_correction_config_hash"

            /** 剪贴板分类移除（2026-10-15）的一次性数据清理标记。 */
            const val CLIPBOARD_CATEGORIES_CLEARED = "internal_clipboard_categories_cleared"
        }

        val pid = int(PID, 0)
        val privateRimeDataMigrated = bool(PRIVATE_RIME_DATA_MIGRATED, false)
        val pinyinCorrectionConfigHash = string(PINYIN_CORRECTION_CONFIG_HASH, "")
        val clipboardCategoriesCleared = bool(CLIPBOARD_CATEGORIES_CLEARED, false)
        val chineseKeyboardSchema = string("chinese_keyboard_schema", "luna_pinyin_simp")
        val toolbarActions = string("keywords_toolbar_actions", "")
    }

    class Pinyin(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared) {
        companion object {
            const val SMART_CORRECTION = "pinyin_smart_correction"
        }

        // 智能纠错走 Rime 选项（Rime.kt 每次按键前写 _keywords_smart_correction），
        // 模糊音/相邻键的偏好与 patch 写入链已随「模糊音设置」死页一起删除。
        val smartCorrection = bool(SMART_CORRECTION, false)
    }

    class General(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared, R.string.general) {
        companion object {
            const val INLINE_PREEDIT_MODE = "inline_preedit_mode"
            const val ASCII_SWITCH_TIPS = "ascii_switch_tips"
            const val INLINE_SUGGESTIONS = "inline_suggestions"
            const val PREFERRED_VOICE_INPUT = "preferred_voice_input"
            const val APP_LANGUAGE = "app_language"

            /**
             * 自动联想（下一词预测）开关；数据来自用户自己的上屏历史，全程离线。
             *
             * 2026-12-09 从 `Clipboard` 迁到这里：联想是输入行为，不是剪贴板功能。
             * key 保持不变，老用户的开关状态继续生效。
             */
            const val ASSOCIATION_SUGGESTION = "association_suggestion"

            /** 联想条展示时长（秒），到点自动收起。 */
            const val ASSOCIATION_SUGGESTION_TIMEOUT = "association_suggestion_timeout"
        }

        // ── 组一：输入行为 ──（2026-11-15 分组，见 PreferenceDelegateProvider.group）
        init { group(R.string.settings_group_general_input) }
        val inlinePreeditMode = enum(R.string.inline_preedit_mode, INLINE_PREEDIT_MODE, InlinePreeditMode.DISABLE)
        val asciiSwitchTips = switch(R.string.ascii_switch_tips, ASCII_SWITCH_TIPS, true)
        val inlineSuggestions = switch(R.string.inline_suggestions, INLINE_SUGGESTIONS, true)

        /**
         * 自动联想开关（默认开，2026-12-08 改）。
         *
         * 原先默认关，是因为它只从用户上屏历史里学，新装用户打开只会看到空白。
         * 现在内置了常用搭配词库与静态词表，冷启动也有内容可显示，因此对齐青简改为默认开。
         * 用户历史只存本地 `association.db`，关掉开关即停止学习。
         */
        val associationSuggestion = switch(
            R.string.association_suggestion,
            ASSOCIATION_SUGGESTION,
            true,
        )
        val associationSuggestionTimeout = int(
            R.string.association_suggestion_timeout,
            ASSOCIATION_SUGGESTION_TIMEOUT,
            8,
            2,
            60,
            "s",
        ) { associationSuggestion.getValue() }

        // ── 组二：输入方式与外观 ──（2026-11-15 分组）
        init { group(R.string.settings_group_general_app) }
        val preferredVoiceInput = list(
            R.string.preferred_voice_input,
            PREFERRED_VOICE_INPUT,
            "",
            { InputMethodUtils.voiceInputMethods().map { it.first.packageName } },
            { ctx ->
                InputMethodUtils.voiceInputMethods().map { it.first.loadLabel(ctx.packageManager) }
            },
        )

        // 持有引用避免 WeakHashSet 把监听器回收（见 PreferenceDelegate.OnChangeListener 的说明）
        private val appLanguageListener = PreferenceDelegate.OnChangeListener<String> { _, tag -> AppLanguage.apply(tag) }

        val appLanguage =
            list(
                R.string.app_display_language,
                APP_LANGUAGE,
                "",
                { listOf("", "zh-CN", "en") },
                { ctx ->
                    listOf(
                        ctx.getString(R.string.app_display_language_follow_system),
                        "简体中文",
                        "English",
                    )
                },
            ).also { it.registerOnChangeListener(appLanguageListener) }
    }

    /**
     *  Wrapper class of keyboard settings.
     */
    class Keyboard(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared, R.string.virtual_keyboard) {
        companion object {
            const val LANDSCAPE_MODE = "keyboard_landscape_mode"
            const val SPLIT_SPACE_PERCENT = "keyboard_split_space"

            const val USE_SOFT_CURSOR = "use_soft_cursor"
            const val HIDE_INPUT_BAR = "hide_input_bar"
            const val HIDE_KEY_SYMBOL = "hide_key_symbol"
            const val HIDE_KEY_HINT = "hide_key_hint"

            const val SPACEBAR_SLIDE_CURSOR = "spacebar_slide_cursor_enabled"
            const val BACKSPACE_SLIDE_DELETE = "backspace_slide_delete_enabled"
            const val HEIGHT_MODE = "keywords_keyboard_height_mode"
            const val KEYCAP_STYLE = "keywords_keycap_style"
            val DEFAULT_HEIGHT_MODE = KeyboardHeightMode.COMPACT
            const val ONE_HAND_MODE = "keywords_one_hand_mode"

            const val FEEDBACK_PRESET = "keyboard_feedback_preset"
            const val DEFAULT_SOUND_VOLUME = 10
            const val SOUND_ON_KEYPRESS = "sound_on_keypress"
            const val KEY_SOUND_VOLUME = "sound_volume"
            const val USE_CUSTOM_SOUND_EFFECT = "custom_sound_effect_enabled"
            const val CUSTOM_SOUND_EFFECT = "custom_sound_effect_name"
            const val VIBRATE_ON_KEY_PRESS = "vibrate_on_key_press"
            const val VIBRATE_ON_KEY_RELEASE = "vibrate_on_key_release"
            const val VIBRATE_ON_KEY_REPEAT = "vibrate_on_key_repeat"
            const val VIBRATION_DURATION = "vibration_duration"
            const val VIBRATION_AMPLITUDE = "vibration_amplitude"
            const val SPEAK_ON_KEYPRESS = "speak_on_keypress"
            const val SPEAK_ON_COMMIT = "speak_on_commit"
            const val POPUP_ON_KEY_PRESS = "show_key_popup"
            const val EXPAND_KEYPRESS_AREA = "expand_keypress_area"
            const val SWIPE_TRAVEL = "key_swipe_travel"
            const val SWIPE_VELOCITY = "key_swipe_velocity"
            const val LONG_PRESS_TIMEOUT = "key_long_press_timeout"
            const val REPEAT_INTERVAL = "key_repeat_interval"
            const val DOUBLE_TAP_TIMEOUT = "key_double_tap_timeout"
            const val SLIDE_STEP_SIZE = "key_slide_step_size"

            const val HOOK_CTRL_A = "hook_ctrl_a"
            const val HOOK_CTRL_CV = "hook_ctrl_cv"
            const val HOOK_CTRL_LR = "hook_ctrl_lr"
            const val HOOK_CTRL_ZY = "hook_ctrl_zy"
            const val HOOK_SHIFT_SPACE = "hook_shift_space"
            const val HOOK_SHIFT_NUM = "hook_shift_num"
            const val HOOK_SHIFT_SYMBOL = "hook_shift_symbol"
            const val HOOK_SHIFT_ARROW = "hook_shift_arrow"

            const val HORIZONTAL_CANDIDATE_MODE = "horizontal_candidate_mode"
        }

        enum class LandscapeMode(override val stringRes: Int) : PreferenceDelegateEnum {
            NEVER(R.string.never),
            LANDSCAPE(R.string.landscape_only),
            WIDE(R.string.wide_or_landscape),
            ALWAYS(R.string.always),
        }

        enum class KeyboardHeightMode(
            override val stringRes: Int,
            val percent: Int,
        ) : PreferenceDelegateEnum {
            COMPACT(R.string.keyboard_height_compact, 90),
            STANDARD(R.string.keyboard_height_standard, 100),
            ROOMY(R.string.keyboard_height_roomy, 110),
        }

        enum class OneHandMode(override val stringRes: Int) : PreferenceDelegateEnum {
            OFF(R.string.one_hand_mode_off),
            LEFT(R.string.one_hand_mode_left),
            RIGHT(R.string.one_hand_mode_right),
        }

        enum class KeycapStyle(override val stringRes: Int) : PreferenceDelegateEnum {
            CLASSIC(R.string.keycap_style_classic),
            RAISED(R.string.keycap_style_raised),
        }

        data class FeedbackSettings(
            val soundEnabled: Boolean,
            val soundVolume: Int,
            val customSoundEnabled: Boolean,
            val vibrationEnabled: Boolean,
            val vibrateOnRelease: Boolean,
            val vibrateOnRepeat: Boolean,
            val vibrationDuration: Int,
            val vibrationAmplitude: Int,
        ) {
            fun normalized(): FeedbackSettings = copy(
                soundVolume = if (soundEnabled) soundVolume else DEFAULT_SOUND_VOLUME,
                customSoundEnabled = soundEnabled && customSoundEnabled,
                vibrateOnRelease = vibrationEnabled && vibrateOnRelease,
                vibrateOnRepeat = vibrationEnabled && vibrateOnRepeat,
                vibrationDuration = if (vibrationEnabled) vibrationDuration else 0,
                vibrationAmplitude = if (vibrationEnabled) vibrationAmplitude else 0,
            )
        }

        enum class FeedbackPreset(
            override val stringRes: Int,
            val settings: FeedbackSettings?,
        ) : PreferenceDelegateEnum {
            SILENT(
                R.string.keyboard_feedback_silent,
                FeedbackSettings(false, DEFAULT_SOUND_VOLUME, false, false, false, false, 0, 0),
            ),
            SOFT_SOUND(
                R.string.keyboard_feedback_soft_sound,
                FeedbackSettings(true, DEFAULT_SOUND_VOLUME, false, false, false, false, 0, 0),
            ),
            SOFT_HAPTIC(
                R.string.keyboard_feedback_soft_haptic,
                FeedbackSettings(false, DEFAULT_SOUND_VOLUME, false, true, false, false, 0, 0),
            ),
            SOUND_HAPTIC(
                R.string.keyboard_feedback_sound_haptic,
                FeedbackSettings(true, DEFAULT_SOUND_VOLUME, false, true, false, false, 0, 0),
            ),
            CUSTOM(R.string.keyboard_feedback_custom, null),
            ;

            companion object {
                fun resolve(settings: FeedbackSettings): FeedbackPreset = entries.firstOrNull {
                    it.settings == settings.normalized()
                } ?: CUSTOM
            }
        }

        // ── 组一：显示 ──
        // 2026-11-15 重排：此前 40 项按「属性定义顺序」平铺一屏，混着显示开关、
        // 震动三连、7 个快捷键钩子与 5 个超时参数。现在按「用户此刻想做什么」分五组，
        // 组标记由 PreferenceDelegateProvider.group() 记录，声明顺序即显示顺序。
        init { group(R.string.settings_group_display) }
        val hideInputBar = switch(R.string.hide_input_bar, HIDE_INPUT_BAR, false)
        val hideKeySymbol = switch(R.string.hide_key_symbol, HIDE_KEY_SYMBOL, false)
        val hideKeyHint = switch(R.string.hide_key_hint, HIDE_KEY_HINT, false)
        val useSoftCursor = switch(R.string.use_soft_cursor, USE_SOFT_CURSOR, true)

        // ── 组二：尺寸与布局 ──
        init { group(R.string.settings_group_size_layout) }
        val heightMode = enum(
            R.string.keyboard_height_mode,
            HEIGHT_MODE,
            DEFAULT_HEIGHT_MODE,
        )
        val keycapStyle = enum(R.string.keycap_style, KEYCAP_STYLE, KeycapStyle.CLASSIC)
        val oneHandMode = enum(
            R.string.one_hand_mode,
            ONE_HAND_MODE,
            OneHandMode.OFF,
        )
        val landscapeMode = enum(R.string.enable_landscape_mode, LANDSCAPE_MODE, LandscapeMode.NEVER)
        val horizontalCandidateMode = enum(R.string.horizontal_candidate_style, HORIZONTAL_CANDIDATE_MODE, CompactCandidateMode.NEVER_FILL)
        val splitSpacePercent = int(
            R.string.split_space_percent,
            SPLIT_SPACE_PERCENT,
            100,
            0,
            200,
            "%",
        )

        // ── 组三：手势 ──
        init { group(R.string.settings_group_gestures) }
        val spacebarSlideCursor = switch(
            R.string.spacebar_slide_cursor,
            SPACEBAR_SLIDE_CURSOR,
            true,
        )
        val backspaceSlideDelete = switch(
            R.string.backspace_slide_delete,
            BACKSPACE_SLIDE_DELETE,
            true,
        )

        // ── 组四：手感与反馈 ──
        // 注意声明顺序有依赖：soundVolume / useCustomSoundEffect / customSoundEffect
        // 的 enableUiOn 读 soundOnKeyPress；vibrateOnKeyRelease 等读 vibrateOnKeyPress。
        init { group(R.string.settings_group_feel_feedback) }
        val feedbackPreset = enum(
            R.string.keyboard_feedback_preset,
            FEEDBACK_PRESET,
            FeedbackPreset.SOFT_SOUND,
        )
        val soundOnKeyPress = switch(R.string.sound_on_keypress, SOUND_ON_KEYPRESS, true)
        val soundVolume = int(
            R.string.sound_volume,
            KEY_SOUND_VOLUME,
            DEFAULT_SOUND_VOLUME,
            0,
            100,
            "%",
            defaultLabel = R.string.system_default,
        ) { soundOnKeyPress.getValue() }

        val useCustomSoundEffect = switch(
            R.string.custom_sound_effect_enabled,
            USE_CUSTOM_SOUND_EFFECT,
            false,
        ) { soundOnKeyPress.getValue() }
        val customSoundEffect = string(
            R.string.custom_sound_effect_name,
            CUSTOM_SOUND_EFFECT,
            "",
        ) { soundOnKeyPress.getValue() && useCustomSoundEffect.getValue() }

        val vibrateOnKeyPress = switch(R.string.vibrate_on_key_press, VIBRATE_ON_KEY_PRESS, false)
        val vibrateOnKeyRelease = switch(
            R.string.vibrate_on_key_release,
            VIBRATE_ON_KEY_RELEASE,
            false,
        ) { vibrateOnKeyPress.getValue() }

        val vibrateOnKeyRepeat = switch(
            R.string.vibrate_on_key_repeat,
            VIBRATE_ON_KEY_REPEAT,
            false,
        ) { vibrateOnKeyPress.getValue() }

        val vibrationDuration = int(
            R.string.vibration_duration,
            VIBRATION_DURATION,
            0,
            0,
            100,
            "ms",
            defaultLabel = R.string.system_default,
        ) { vibrateOnKeyPress.getValue() }

        val vibrationAmplitude = int(
            R.string.vibration_amplitude,
            VIBRATION_AMPLITUDE,
            0,
            0,
            255,
            defaultLabel = R.string.system_default,
        ) { vibrateOnKeyPress.getValue() }

        val popupOnKeyPress = switch(R.string.popup_on_key_press, POPUP_ON_KEY_PRESS, true)
        val expandKeypressArea = switch(R.string.expand_keypress_area_to_edge, EXPAND_KEYPRESS_AREA, false)
        val speakOnKeyPress = switch(R.string.speak_on_keypress, SPEAK_ON_KEYPRESS, false)
        val speakOnCommit = switch(R.string.speak_on_commit, SPEAK_ON_COMMIT, false)

        // ── 组五：高级参数 ──
        // 这些是手感微调与按键钩子，普通用户不需要动，压到页尾一组，
        // 不删（有进阶用户在用），也不和「键盘高度」这种高频项同级。
        init { group(R.string.settings_group_advanced_params) }
        val swipeTravel = int(
            R.string.key_swipe_travel,
            SWIPE_TRAVEL,
            60,
            0,
            400,
            "dp",
            10,
            R.string.disable,
            useMinAsDefault = true,
        )

        val swipeVelocity = int(
            R.string.key_swipe_velocity,
            SWIPE_VELOCITY,
            0,
            0,
            10000,
            "dp/s",
            100,
            R.string.disable,
        )

        val longPressTimeout = int(
            R.string.key_long_press_timeout,
            LONG_PRESS_TIMEOUT,
            300,
            100,
            1000,
            "ms",
            10,
        )

        val repeatInterval = int(
            R.string.key_repeat_interval,
            REPEAT_INTERVAL,
            30,
            10,
            100,
            "ms",
            10,
        )

        val doubleTapTimeout = int(
            R.string.key_double_tap_timeout,
            DOUBLE_TAP_TIMEOUT,
            300,
            100,
            1000,
            "ms",
            10,
        )

        val slideStepSize = int(
            R.string.key_slide_step_size,
            SLIDE_STEP_SIZE,
            24,
            1,
            100,
            "dp",
        )

        val hookCtrlA = switch(R.string.hook_ctrl_a, HOOK_CTRL_A, false)
        val hookCtrlCV = switch(R.string.hook_ctrl_cv, HOOK_CTRL_CV, false)
        val hookCtrlLR = switch(R.string.hook_ctrl_lr, HOOK_CTRL_LR, false)
        val hookCtrlZY = switch(R.string.hook_ctrl_zy, HOOK_CTRL_ZY, false)
        val hookShiftSpace = switch(R.string.hook_shift_space, HOOK_SHIFT_SPACE, false)
        val hookShiftNum = switch(R.string.hook_shift_num, HOOK_SHIFT_NUM, false)
        val hookShiftSymbol = switch(R.string.hook_shift_symbol, HOOK_SHIFT_SYMBOL, false)
        val hookShiftArrow = switch(R.string.hook_shift_arrow, HOOK_SHIFT_ARROW, true)

        init {
            if (!sharedPreferences.contains(FEEDBACK_PRESET)) {
                feedbackPreset.setValue(FeedbackPreset.resolve(currentFeedbackSettings()))
            }
        }

        fun applyFeedbackPreset(preset: FeedbackPreset) {
            val settings = preset.settings ?: return
            soundOnKeyPress.setValue(settings.soundEnabled)
            soundVolume.setValue(settings.soundVolume)
            useCustomSoundEffect.setValue(settings.customSoundEnabled)
            vibrateOnKeyPress.setValue(settings.vibrationEnabled)
            vibrateOnKeyRelease.setValue(settings.vibrateOnRelease)
            vibrateOnKeyRepeat.setValue(settings.vibrateOnRepeat)
            vibrationDuration.setValue(settings.vibrationDuration)
            vibrationAmplitude.setValue(settings.vibrationAmplitude)
        }

        private fun currentFeedbackSettings() = FeedbackSettings(
            soundEnabled = soundOnKeyPress.getValue(),
            soundVolume = soundVolume.getValue(),
            customSoundEnabled = useCustomSoundEffect.getValue(),
            vibrationEnabled = vibrateOnKeyPress.getValue(),
            vibrateOnRelease = vibrateOnKeyRelease.getValue(),
            vibrateOnRepeat = vibrateOnKeyRepeat.getValue(),
            vibrationDuration = vibrationDuration.getValue(),
            vibrationAmplitude = vibrationAmplitude.getValue(),
        )
    }

    class Candidates(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared, R.string.candidates_window) {
        companion object {
            const val MODE = "show_candidates_window"
            const val LAYOUT = "candidates_layout"
            const val POSITION = "candidates_window_position"
            const val BILINGUAL_TRANSLATION = "bilingual_candidate_translation"
            const val BILINGUAL_TRANSLATION_DELAY = "bilingual_candidate_translation_delay_ms"
            const val CLOUD_TRANSLATION_DELAY = "cloud_candidate_translation_delay_ms"
            const val BILINGUAL_PHONETIC = "bilingual_candidate_phonetic"
            const val BILINGUAL_SOURCE = "bilingual_candidate_source"
            const val COMPACT_TRANSLATION_MODE = "compact_translation_mode"
            const val HIGHLIGHT_WORDBOOK = "highlight_wordbook"
            const val HIGHLIGHT_WORDBOOK_COLOR = "highlight_wordbook_color"
            const val BUILTIN_WORDBOOKS_SEEDED_GENERATION = "builtin_wordbooks_seeded_generation"
            const val LEARNING_HISTORY_ENABLED = "learning_history_enabled"
            const val EMOJI_CANDIDATE_COUNT = "emoji_candidate_count"
        }

        // 下面 10 项刻意用不注册 UI 的重载：它们在「输入设置」页各有自己的控件，
        // 再进「高级设置 → 候选窗口」就是同一件事两个入口。要恢复自动生成的行，
        // 换回带 @StringRes title 的重载即可（switch / int(title,...) / enum(title,...)）。
        val bilingualTranslation = bool(BILINGUAL_TRANSLATION, true)
        val bilingualTranslationDelay = int(BILINGUAL_TRANSLATION_DELAY, BILINGUAL_TRANSLATION_DELAY_DEFAULT_MS)
        val cloudTranslationDelay = int(CLOUD_TRANSLATION_DELAY, CLOUD_CANDIDATE_DEBOUNCE_MS.toInt())
        val bilingualPhonetic = bool(BILINGUAL_PHONETIC, false)

        // 显式给 T：默认值的静态类型是 DEFAULT_* （声明为 val），Kotlin 从它反推不出 T。
        // 不注册 UI 的 enum 重载不会自己 register()，补上，否则「重置全部设置」会漏掉它。
        val bilingualSource = enum<BilingualCandidateSource>(BILINGUAL_SOURCE, DEFAULT_BILINGUAL_SOURCE).apply { register() }
        val compactTranslationMode = enum<CompactTranslationMode>(COMPACT_TRANSLATION_MODE, DEFAULT_COMPACT_TRANSLATION_MODE).apply { register() }

        // 刻意用不注册 UI 的 string(key, default) 重载：选择器在「单词本」页里，
        // 不该在「全部设置」的偏好列表里再冒出一行文本偏好。
        val highlightWordbook = string(HIGHLIGHT_WORDBOOK, "")

        // 高亮译词的颜色索引（WordbookHighlightColors.presets 下标），同样不注册 UI。
        val highlightWordbookColor = int(HIGHLIGHT_WORDBOOK_COLOR, 0)

        // 同样是不注册 UI 的 long 重载：只记「三本内置词书已经为哪个代次落过库」，删了不再自动回来。
        // 恢复备份会换 generation，此时内置词书要重新播一次。
        // 键名带 _generation 后缀、且不沿用旧的 bool 键：旧键存的是 Boolean，用 long 读会
        // ClassCastException（被 PreferenceDelegate 吞掉后写回默认值），默认值又必须是 -1 而不是 0，
        // 否则「没播过」与 generation 初值 0 相等，三本内置词书永不入库。
        val builtinWordbooksSeededGeneration = long(BUILTIN_WORDBOOKS_SEEDED_GENERATION, BUILTIN_WORDBOOKS_NEVER_SEEDED)
        val learningHistoryEnabled = bool(LEARNING_HISTORY_ENABLED, true)
        // ── 候选窗口（2026-11-15 分组）：上面那个 learningHistoryEnabled 是不注册 UI 的
        //    bool 重载，只有下面三项会出现在设置页里。 ──
        init { group(R.string.settings_group_candidates_window) }
        val mode = enum(R.string.show_candidates_window, MODE, PopupCandidatesMode.DISABLED)
        val layout = enum(R.string.candidates_layout, LAYOUT, PopupCandidatesLayout.AUTOMATIC)
        val position = enum(R.string.candidates_window_position, POSITION, PopupPosition.BOTTOM_LEFT)

        /**
         * 候选旁最多挂几个 emoji（0 = 关闭）。
         *
         * 照青简的缺省：一次最多 3 个。它同时是「关掉这个功能」的开关——
         * 用 int 而不是另配一个 bool，避免出现「开关开着但数量是 0」这种互相矛盾的组合。
         */
        val emojiCandidateCount =
            int(
                R.string.emoji_candidate_count,
                EMOJI_CANDIDATE_COUNT,
                DEFAULT_EMOJI_CANDIDATE_COUNT,
                min = 0,
                max = 3,
            )
    }

    class CloudTranslation(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared) {
        companion object {
            const val PROVIDER = "cloud_translation_provider"
            const val CANDIDATE_FALLBACK = "cloud_candidate_translation_fallback"
            const val CANDIDATE_SOURCE = "cloud_candidate_translation_source"
            const val CONSENT_GRANTED = "cloud_translation_consent_granted"
            const val CUSTOM_ENDPOINT = "cloud_translation_custom_endpoint"
            const val OPENAI_ENDPOINT = "cloud_translation_openai_endpoint"
            const val OPENAI_MODEL = "cloud_translation_openai_model"
        }

        // provider 由「翻译与发音」页的服务商分段写入，得注册进重置表，
        // 否则「重置全部设置」会留着用户自己选的第三方服务商。
        val provider = enum(PROVIDER, CloudTranslationProviderType.KEYWORDS).apply { register() }
        val candidateFallback = bool(CANDIDATE_FALLBACK, false)
        internal val candidateSource =
            enum(CANDIDATE_SOURCE, CandidateTranslationSourceMode.LOCAL_ONLY).apply { register() }
        val consentGranted = bool(CONSENT_GRANTED, false)
        val customEndpoint = string(CUSTOM_ENDPOINT, "")
        val openaiEndpoint = string(OPENAI_ENDPOINT, "")
        val openaiModel = string(OPENAI_MODEL, "")

        init {
            if (!sharedPreferences.contains(CANDIDATE_SOURCE)) {
                candidateSource.setValue(
                    resolveCandidateTranslationSourceMode(
                        persistedMode = null,
                        legacyFallbackEnabled = candidateFallback.getValue(),
                    ),
                )
            }
        }
    }

    /**
     *  Wrapper class of profile settings.
     */
    class Profile(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared) {
        companion object {
            const val USER_DATA_DIR = "profile_user_data_dir"
            const val PERIODIC_BACKGROUND_SYNC = "periodic_background_sync"
            const val PERIODIC_BACKGROUND_SYNC_INTERVAL = "periodic_background_sync_interval"
            const val LAST_BACKGROUND_SYNC_STATUS = "last_background_sync_status"
            const val LAST_BACKGROUND_SYNC_TIME = "last_background_sync_time"
        }

        val userDataDir = string(USER_DATA_DIR, DataManager.defaultDataDir.path)
        val periodicBackgroundSync = bool(PERIODIC_BACKGROUND_SYNC, false)
        val periodicBackgroundSyncInterval = int(PERIODIC_BACKGROUND_SYNC_INTERVAL, 30)
        val lastBackgroundSyncStatus = bool(LAST_BACKGROUND_SYNC_STATUS, false)
        val lastBackgroundSyncTime = long(LAST_BACKGROUND_SYNC_TIME, 0L)
    }

    class Clipboard(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared, R.string.clipboard) {
        companion object {
            const val CLIPBOARD_LISTENING = "clipboard_listening"
            const val CLIPBOARD_LIMIT = "clipboard_clipboard_limit"
            const val CLIPBOARD_COMPARE_RULES = "clipboard_clipboard_compare"
            const val CLIPBOARD_OUTPUT_RULES = "clipboard_clipboard_output"
            const val CLIPBOARD_SUGGESTION = "clipboard_suggestion"
            const val CLIPBOARD_SUGGESTION_TIMEOUT = "clipboard_suggestion_timeout"
            const val CLIPBOARD_RETURN_AFTER_PASTE = "clipboard_return_after_paste"
            const val CLIP_CATEGORIES = "clip_categories"
        }
        // ── 组一：剪贴板 ──（2026-11-15 分组）
        init { group(R.string.clipboard) }
        val clipboardListening = switch(R.string.clipboard_listening, CLIPBOARD_LISTENING, true)

        /** 用户自定义分类清单（剪贴板/常用语共用），每行一个名字；在键盘的剪贴板面板里管理，不进设置页。 */
        val clipCategories = string(CLIP_CATEGORIES, "")
        val clipboardLimit = int(
            R.string.clipboard_limit,
            CLIPBOARD_LIMIT,
            10,
        ) { clipboardListening.getValue() }
        val clipboardCompareRules = editText(
            R.string.clipboard_compare_rules,
            CLIPBOARD_COMPARE_RULES,
            "",
            R.string.a_regular_expression_per_line,
        ) { clipboardListening.getValue() }
        val clipboardOutputRules = editText(
            R.string.clipboard_output_rules,
            CLIPBOARD_OUTPUT_RULES,
            "",
            R.string.a_regular_expression_per_line,
        ) { clipboardListening.getValue() }
        val clipboardSuggestion = switch(
            R.string.clipboard_suggestion,
            CLIPBOARD_SUGGESTION,
            true,
        ) { clipboardListening.getValue() }
        val clipboardSuggestionTimeout = int(
            R.string.clipboard_suggestion_timeout,
            CLIPBOARD_SUGGESTION_TIMEOUT,
            20,
            0,
            100,
            "s",
        ) { clipboardListening.getValue() && clipboardSuggestion.getValue() }
        val clipboardReturnAfterPaste = switch(
            R.string.clipboard_return_after_paste,
            CLIPBOARD_RETURN_AFTER_PASTE,
            true,
        ) { clipboardListening.getValue() }
    }

    class Advanced(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared, R.string.advanced) {
        companion object {
            const val UI_MODE = "ui_mode"
            const val SHOW_APP_ICON = "show_app_icon"
            const val IGNORE_SYSTEM_GESTURE_INSETS = "ignore_system_gesture_insets"
        }

        enum class UiMode(override val stringRes: Int) : PreferenceDelegateEnum {
            AUTO(R.string.automatic),
            LIGHT(R.string.light),
            DARK(R.string.dark),
        }

        val uiMode = enum(R.string.ui_mode, UI_MODE, UiMode.AUTO)
        val showAppIcon = switch(
            R.string.show_app_icon,
            SHOW_APP_ICON,
            true,
            R.string.only_available_on_some_roms,
        )
        val ignoreSystemGestureInsets = switch(
            R.string.ignore_system_gesture_insets,
            IGNORE_SYSTEM_GESTURE_INSETS,
            false,
        )
    }

    /**
     * 手写键盘设置（2026-10-26 用户要求「手写下载模型不要放在键盘下，在软件内下载」
     * 「手写画板太小，加自定义调节大小和全屏书写」「手写第一个候选自动上屏」）。
     *
     * 三个量分别落到：画布高度档位 / 是否全屏书写 / 第一候选自动上屏的触发方式。
     * 全部放进设置页而不是键盘控制条，控制条只留书写时会用到的键。
     */
    class Handwriting(
        shared: SharedPreferences,
    ) : PreferenceDelegateOwner(shared, R.string.handwriting_tool) {
        companion object {
            /** 画布高度档位（[BoardHeight]）。 */
            const val BOARD_HEIGHT = "handwriting_board_height"

            /** 全屏书写：隐藏候选栏与主键盘，画布吃满输入区域。 */
            const val FULLSCREEN = "handwriting_fullscreen"

            /** 第一候选自动上屏（[AutoCommit]）。 */
            const val AUTO_COMMIT = "handwriting_auto_commit"

            /** 自动上屏的等待时长（毫秒），短了会误伤「想一想再选」。 */
            const val AUTO_COMMIT_DELAY = "handwriting_auto_commit_delay"

            const val DEFAULT_BOARD_HEIGHT_PERCENT = 140

            /**
             * 「写完即上屏」迁移标记（2026-10-27）。
             *
             * 旧默认 [AutoCommit.ON_STROKE] 和旧默认 [AutoCommit.ON_TIMEOUT] 都放进过用户手机，
             * 而 SharedPreferences 里的**旧值会盖住新默认**：用户即使装上带新默认的包，
             * 读写仍按存着的 `ON_STROKE` 走，表现就是「写完一个字不上屏，非得写下一笔」。
             * 2026-10-27 用户复测原话正是这句，所以这一次做一次性迁移：
             * 把存着的旧默认档（ON_STROKE / ON_TIMEOUT）都升到新的
             * [AutoCommit.ON_RECOGNITION]。标记位保证只迁一次，此后用户在设置页
             * 显式选回的档位不会被再次改掉。
             */
            const val AUTO_COMMIT_MIGRATED_TO_RECOGNITION = "handwriting_auto_commit_migrated_to_recognition"

            /**
             * 自动上屏的默认档位名（写完立刻上屏）。
             *
             * 用字符串常量而不是 `const val ... = AutoCommit.ON_RECOGNITION`：Kotlin 的 `const`
             * 只接受基本类型与 String。测试需要能断言「默认档位是什么」，
             * 所以这里存名字，构造委托时再 `valueOf` 回去。
             *
             * 2026-10-27 用户第三次反馈同一件事：「现在是写下个字的时候才会上屏，
             * 我希望写完就上屏」。前两轮都在**时机**上打转（ON_STROKE → ON_TIMEOUT 700ms），
             * 但用户要的是「识别出候选就进去，不要等」——所以新增
             * [AutoCommit.ON_RECOGNITION]：候选一回来就上屏第一候选，零额外等待。
             * 误识别的补救靠「候选仍留在栏上，点别的候选替换刚上屏的那个字」。
             */
            const val DEFAULT_AUTO_COMMIT_NAME = "ON_RECOGNITION"
        }

        /**
         * 画布高度档位：决定手写窗口占输入区域多高。
         *
         * 旧实现里窗口高度被主键盘高度锁死（`InputView` 把 `windowManager.view` 的高度
         * 绑在 `keyboardWindow.currentKeyboardHeight`），所以画布只能是键盘那么高——
         * 「画板太小」的结构性原因。这一档值给手写窗口一个独立的请求高度。
         */
        enum class BoardHeight(
            override val stringRes: Int,
            /** 相对主键盘高度的百分比；[FULLSCREEN] 由独立开关处理。 */
            val percent: Int,
        ) : PreferenceDelegateEnum {
            COMPACT(R.string.handwriting_board_height_compact, 100),
            STANDARD(R.string.handwriting_board_height_standard, 140),
            ROOMY(R.string.handwriting_board_height_roomy, 180),
            HUGE(R.string.handwriting_board_height_huge, 220),
        }

        /**
         * 第一候选自动上屏的时机。
         *
         * 用户原话是「手写字要**保证**的一个候选词自动上屏」——「保证」意味着这是
         * **默认就成立**的行为，不是需要用户自己去设置页打开的开关。
         *
         * 四档（2026-10-27 新增 [ON_RECOGNITION]）：
         * - [OFF]：完全不自动，每字都要手点候选（给「候选常错、必须人工挑」的用户）；
         * - [ON_RECOGNITION]：识别出候选就上屏（默认）。用户第三次反馈的原话是
         *   「现在是写下个字的时候才会上屏，我希望写完就上屏」，要的就是这一档：
         *   不再等下一笔、也不再多等一个计时器；
         * - [ON_STROKE]：下一次落笔即把上一字的第一候选上屏（连写手感）；
         * - [ON_TIMEOUT]：停顿满 [autoCommitDelay] 毫秒自动上屏（想多看一眼再决定的人）。
         *
         * 安全性：落笔时若候选还没出来（识别仍在进行），[HandwritingWindow] 什么都不做，
         * 所以「写得快」不会误上屏；只有候选真的挂在栏上时才会被采纳。
         */
        enum class AutoCommit(
            override val stringRes: Int,
        ) : PreferenceDelegateEnum {
            OFF(R.string.handwriting_auto_commit_off),
            ON_RECOGNITION(R.string.handwriting_auto_commit_on_recognition),
            ON_STROKE(R.string.handwriting_auto_commit_on_stroke),
            ON_TIMEOUT(R.string.handwriting_auto_commit_on_timeout),
        }

        // ── 组一：画板与输入 ──（2026-11-15 分组：四项都是手写键盘的直接调节，不再细分）
        init { group(R.string.settings_group_handwriting_board) }
        val boardHeight = enum(
            R.string.handwriting_board_height,
            BOARD_HEIGHT,
            BoardHeight.STANDARD,
        )

        val fullscreen = switch(
            R.string.handwriting_fullscreen,
            FULLSCREEN,
            false,
            R.string.handwriting_fullscreen_summary,
        )

        val autoCommit = enum(
            R.string.handwriting_auto_commit,
            AUTO_COMMIT,
            AutoCommit.valueOf(DEFAULT_AUTO_COMMIT_NAME),
        )

        val autoCommitDelay = int(
            R.string.handwriting_auto_commit_delay,
            AUTO_COMMIT_DELAY,
            DEFAULT_AUTO_COMMIT_DELAY_MS,
            MIN_AUTO_COMMIT_DELAY_MS,
            MAX_AUTO_COMMIT_DELAY_MS,
            "ms",
            AUTO_COMMIT_DELAY_STEP_MS,
            useMinAsDefault = true,
        ) { autoCommit.getValue() == AutoCommit.ON_TIMEOUT }

        init {
            // 必须早于任何 getValue()：委托是懒读的，但字段一旦被别处读过就固化在内存里，
            // 所以迁移放在构造期做，避免「先读后迁」读到旧档。
            migrateAutoCommitToRecognition()
        }

        /**
         * 一次性把旧的自动上屏档位升到 [AutoCommit.ON_RECOGNITION]（2026-10-27）。
         *
         * 为什么必须迁移、不能只改默认值：SharedPreferences 里已存的旧值会**盖住**新默认。
         * 用户手机上前两版分别存过 `ON_STROKE`（第二笔才上屏）与 `ON_TIMEOUT`（停顿 700ms），
         * 不改存量的话，装上新包仍然是「写下一笔才上屏」——正是他这次的原话。
         *
         * 只迁这两档：`OFF` 是用户显式关掉的，不能替他改；已经是 `ON_RECOGNITION` 的自然不动。
         * 标记位（[AUTO_COMMIT_MIGRATED_TO_RECOGNITION]）保证只跑一次，此后用户在设置页
         * 选回的旧档不会被再次覆盖。
         */
        private fun migrateAutoCommitToRecognition() {
            val migrated = bool(AUTO_COMMIT_MIGRATED_TO_RECOGNITION, false)
            if (!migrated.getValue()) {
                val raw = runCatching { sharedPreferences.getString(AUTO_COMMIT, null) }.getOrNull()
                if (raw == AutoCommit.ON_STROKE.name || raw == AutoCommit.ON_TIMEOUT.name) {
                    autoCommit.setValue(AutoCommit.ON_RECOGNITION)
                }
                migrated.setValue(true)
            }
        }
    }
}
