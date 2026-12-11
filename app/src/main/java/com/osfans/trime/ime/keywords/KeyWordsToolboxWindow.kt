/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.lifecycle.lifecycleScope
import com.osfans.trime.R
import com.osfans.trime.core.CompositionProto
import com.osfans.trime.core.RimeRuntimeState
import com.osfans.trime.core.StatusProto
import com.osfans.trime.daemon.RimeDaemon
import com.osfans.trime.daemon.RimeSession
import com.osfans.trime.data.footprints.InputFootprints
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.data.theme.KeyActionManager
import com.osfans.trime.data.theme.Theme
import com.osfans.trime.data.theme.model.KEYWORDS_TOOLBAR_ACTIONS
import com.osfans.trime.data.theme.model.encodeKeyWordsToolbarActions
import com.osfans.trime.data.theme.model.resolveKeyWordsToolbarActions
import com.osfans.trime.data.translation.CloudTranslationResult
import com.osfans.trime.data.translation.CloudTranslationRuntime
import com.osfans.trime.ime.broadcast.InputBroadcastReceiver
import com.osfans.trime.ime.candidates.bilingual.BILINGUAL_TRANSLATION_DELAY_MAX_MS
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.keyboard.CommonKeyboardActionListener
import com.osfans.trime.ime.window.BoardWindow
import com.osfans.trime.ui.main.AppDialog
import com.osfans.trime.util.InputMethodUtils
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.kodein.di.instance
import splitties.dimensions.dp
import splitties.resources.styledColor

internal const val KEYWORDS_TOOLBOX_KEY = "KeyWordsToolbox"
internal const val KEYWORDS_TOOLBOX_BUTTON_WIDTH_DP = 48
internal const val KEYWORDS_INPUT_FOOTPRINTS_KEY = "KeyWordsInputFootprints"
internal const val KEYWORDS_INPUT_FOOTPRINTS_ACTION = "keywords_input_footprints"
internal const val KEYWORDS_EDITOR_KEY = "KeyWordsEditor"
internal const val KEYWORDS_EDITOR_ACTION = "keywords_editor"
internal const val KEYWORDS_TRANSLATION_KEY = "KeyWordsTranslation"

internal enum class KeyWordsToolboxAction(
    @param:StringRes val labelRes: Int,
    @param:StringRes val summaryRes: Int,
    val actionToken: String,
    @param:DrawableRes val iconRes: Int,
) {
    Clipboard(R.string.keywords_toolbox_clipboard, R.string.keywords_clipboard_summary, "clipboard_window", R.drawable.ic_clipboard_24),
    Phrases(R.string.keywords_phrases, R.string.keywords_phrases_summary, "KeyWordsPhrases", R.drawable.ic_baseline_star_24),
    QuickSettings(R.string.keywords_quick_settings, R.string.keywords_quick_settings_summary, "", R.drawable.ic_baseline_settings_24),
    Toolbar(R.string.keywords_customize_toolbar, R.string.keywords_toolbar_summary, "", R.drawable.ic_baseline_edit_24),
    Editor(
        R.string.keywords_toolbox_editor,
        R.string.keywords_toolbox_editor_summary,
        KEYWORDS_EDITOR_KEY,
        R.drawable.ic_baseline_edit_24,
    ),
    Translation(
        R.string.keywords_translation_tool,
        R.string.keywords_toolbox_translation_summary,
        KEYWORDS_TRANSLATION_KEY,
        R.drawable.ic_baseline_text_fields_24,
    ),
    Footprints(
        R.string.input_footprints_title,
        R.string.input_footprints_toolbox_summary,
        KEYWORDS_INPUT_FOOTPRINTS_KEY,
        R.drawable.ic_baseline_book_24,
    ),
    Voice(
        R.string.keywords_toolbox_voice,
        R.string.keywords_toolbox_voice_summary,
        "VOICE_ASSIST",
        R.drawable.ic_keywords_mic_24,
    ),
    Handwriting(
        R.string.handwriting_tool,
        R.string.handwriting_tool_summary,
        "KeyWordsHandwriting",
        R.drawable.ic_baseline_gesture_24,
    ),
    Settings(
        R.string.keywords_toolbox_settings,
        R.string.keywords_toolbox_settings_summary,
        "Settings",
        R.drawable.ic_baseline_settings_24,
    ),
}

internal enum class KeyWordsToolUnavailableReason(
    @param:StringRes val messageRes: Int,
) {
    RIME_PREPARING(R.string.keywords_tool_unavailable_preparing),
    RIME_FAILED(R.string.keywords_tool_unavailable_failed),
    COMPOSING(R.string.keywords_tool_unavailable_composing),
    NOT_CONFIGURED(R.string.keywords_tool_unavailable_not_configured),
    CONSENT_REQUIRED(R.string.keywords_tool_consent_required),
    UNSUPPORTED(R.string.keywords_tool_unavailable_unsupported),
    LOCAL_DATA_UNAVAILABLE(R.string.keywords_tool_unavailable_local_data),
}

internal data class KeyWordsToolAvailability(
    val enabled: Boolean,
    val reason: KeyWordsToolUnavailableReason? = null,
)

internal fun resolveKeyWordsToolAvailability(
    action: KeyWordsToolboxAction,
    rimeState: RimeRuntimeState,
    composing: Boolean,
    translationFailure: CloudTranslationResult.Failure.Kind?,
    footprintsAvailable: Boolean,
    voiceAvailable: Boolean,
): KeyWordsToolAvailability = when (action) {
    KeyWordsToolboxAction.Editor,
    KeyWordsToolboxAction.Translation,
    -> when {
        rimeState == RimeRuntimeState.PREPARING ->
            KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.RIME_PREPARING)
        rimeState == RimeRuntimeState.FAILED ->
            KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.RIME_FAILED)
        composing -> KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.COMPOSING)
        action == KeyWordsToolboxAction.Translation -> when (translationFailure) {
            null -> KeyWordsToolAvailability(true)
            CloudTranslationResult.Failure.Kind.CONSENT_REQUIRED ->
                KeyWordsToolAvailability(true, KeyWordsToolUnavailableReason.CONSENT_REQUIRED)
            CloudTranslationResult.Failure.Kind.UNSUPPORTED_DEVICE ->
                KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.UNSUPPORTED)
            else -> KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.NOT_CONFIGURED)
        }
        else -> KeyWordsToolAvailability(true)
    }
    KeyWordsToolboxAction.Footprints -> if (footprintsAvailable) {
        KeyWordsToolAvailability(true)
    } else {
        KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.LOCAL_DATA_UNAVAILABLE)
    }
    KeyWordsToolboxAction.Voice -> if (voiceAvailable) {
        KeyWordsToolAvailability(true)
    } else {
        KeyWordsToolAvailability(false, KeyWordsToolUnavailableReason.UNSUPPORTED)
    }
    KeyWordsToolboxAction.Settings,
    KeyWordsToolboxAction.Clipboard,
    KeyWordsToolboxAction.Phrases,
    KeyWordsToolboxAction.QuickSettings,
    KeyWordsToolboxAction.Toolbar,
    KeyWordsToolboxAction.Handwriting,
    -> KeyWordsToolAvailability(true)
}

class KeyWordsToolboxWindow :
    BoardWindow.BarBoardWindow(),
    InputBroadcastReceiver {
    override fun enterAnimation(lastWindow: BoardWindow): androidx.transition.Transition? = null
    override fun exitAnimation(nextWindow: BoardWindow): androidx.transition.Transition? = null

    private data class ToolTile(
        val root: LinearLayout,
        val summary: TextView,
    )

    private val theme: Theme by di.instance()
    private val actionListener: CommonKeyboardActionListener by di.instance()
    private val service: TrimeInputMethodService by di.instance()
    private val rime: RimeSession by di.instance()

    private val tiles = mutableMapOf<KeyWordsToolboxAction, ToolTile>()
    private var runtimeState = RimeDaemon.runtimeState.value
    private var composing = false
    private var translationFailure: CloudTranslationResult.Failure.Kind? = null
    private var footprintsAvailable = false
    private var voiceAvailable = false
    private var recentCount = 0
    private var favoriteCount = 0
    private var runtimeJob: Job? = null
    private var countsJob: Job? = null

    override val title: String
        get() = context.getString(R.string.keywords_toolbox_title)

    private fun createTile(action: KeyWordsToolboxAction): ToolTile {
        val icon = ImageView(context).apply {
            setImageResource(action.iconRes)
            imageTintList = ColorStateList.valueOf(ColorManager.getColor("key_text_color"))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val title = TextView(context).apply {
            text = context.getString(action.labelRes)
            setTextColor(ColorManager.getColor("key_text_color"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.generalStyle.keyLongTextSize)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val summary = TextView(context).apply {
            setTextColor(ColorManager.getColor("comment_text_color"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, theme.generalStyle.commentTextSize)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                title,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            addView(
                summary,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        val content = ColorManager.getDecorDrawable(
            "key_back_color",
            "key_border_color",
            context.dp(theme.generalStyle.keyBorder),
            context.dp(theme.generalStyle.roundCorner),
        )
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = RippleDrawable(
                ColorStateList.valueOf(ColorManager.getColor("hilited_key_back_color")),
                content,
                null,
            )
            addView(icon, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(10) })
            addView(
                labels,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f),
            )
            setOnClickListener {
                when (action) {
                    KeyWordsToolboxAction.Toolbar -> showToolbarSettings()
                    KeyWordsToolboxAction.QuickSettings -> showQuickSettings()
                    else -> actionListener.listener.onAction(KeyActionManager.getAction(action.actionToken))
                }
            }
        }
        return ToolTile(root, summary).also { tiles[action] = it }
    }

    private fun cellParams(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        0,
        LinearLayout.LayoutParams.MATCH_PARENT,
        1f,
    ).apply {
        val margin = context.dp(3)
        setMargins(margin, margin, margin, margin)
    }

    private fun row(vararg actions: KeyWordsToolboxAction): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        actions.forEach { action -> addView(createTile(action).root, cellParams()) }
    }

    private fun rowParams(): LinearLayout.LayoutParams = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        context.dp(76 * context.resources.configuration.fontScale.coerceAtLeast(1f)).toInt(),
    )

    override fun onCreateView(): View = ScrollView(context).apply {
        addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(5), dp(5), dp(5), dp(5))
                addView(row(KeyWordsToolboxAction.Clipboard, KeyWordsToolboxAction.Phrases), rowParams())
                addView(row(KeyWordsToolboxAction.QuickSettings, KeyWordsToolboxAction.Toolbar), rowParams())
                addView(row(KeyWordsToolboxAction.Editor, KeyWordsToolboxAction.Translation), rowParams())
                addView(row(KeyWordsToolboxAction.Footprints, KeyWordsToolboxAction.Voice), rowParams())
                addView(row(KeyWordsToolboxAction.Handwriting, KeyWordsToolboxAction.Settings), rowParams())
            },
        )
        refreshStateSnapshot()
    }

    private fun toolbarLabel(action: String): String = context.getString(
        when (action) {
            "clipboard_window" -> R.string.keywords_toolbox_clipboard
            "KeyWordsTranslation" -> R.string.keywords_translation_tool
            "KeyWordsKeyboardMenu" -> R.string.virtual_keyboard
            "KeyWordsPhrases" -> R.string.keywords_phrases
            "KeyWordsEditor" -> R.string.keywords_toolbox_editor
            "KeyWordsInputFootprints" -> R.string.input_footprints_title
            "KeyWordsHandwriting" -> R.string.handwriting_tool
            else -> R.string.keywords_toolbox_emoji
        },
    )

    private fun showToolbarSettings() {
        val pref = AppPrefs.defaultInstance().internal.toolbarActions
        val editor = ToolbarEditorView(context, pref.getValue(), ::toolbarLabel) { pref.setValue(it) }
        val dialog = AppDialog.build(context, context.getString(R.string.keywords_customize_toolbar)) { dialog ->
            dialog.content.addView(
                ScrollView(context).apply {
                    isFillViewport = true
                    addView(editor)
                },
                android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(340),
                ),
            )
            dialog.onReset(R.string.keywords_toolbar_reset) { editor.reset() }
            dialog.onPositive()
        }
        service.showDialog(dialog)
    }

    private fun showQuickSettings() {
        val prefs = AppPrefs.defaultInstance()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        fun toggle(label: Int, value: Boolean, save: (Boolean) -> Unit) {
            content.addView(
                Switch(context).apply {
                    setText(label)
                    textSize = 15f
                    setTextColor(context.styledColor(android.R.attr.textColorPrimary))
                    minHeight = dp(48)
                    isChecked = value
                    setOnCheckedChangeListener { _, checked -> save(checked) }
                },
            )
        }
        toggle(R.string.bilingual_candidate_phonetic, prefs.candidates.bilingualPhonetic.getValue()) { prefs.candidates.bilingualPhonetic.setValue(it) }
        fun delayControl(label: Int, value: Int, maxValue: Int, save: (Int) -> Unit) {
            val title = TextView(context).apply {
                textSize = 15f
                setTextColor(context.styledColor(android.R.attr.textColorPrimary))
            }
            fun update(value: Int) {
                title.text = "${context.getString(label)} · $value ms"
            }
            update(value)
            content.addView(title)
            content.addView(
                SeekBar(context).apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(48))
                    max = maxValue / 100
                    progress = value.coerceIn(0, maxValue) / 100
                    minimumHeight = dp(48)
                    contentDescription = context.getString(label)
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                            update(progress * 100)
                            if (fromUser) save(progress * 100)
                        }
                        override fun onStartTrackingTouch(bar: SeekBar) {}
                        override fun onStopTrackingTouch(bar: SeekBar) {}
                    })
                },
            )
        }
        delayControl(R.string.bilingual_candidate_translation_delay, prefs.candidates.bilingualTranslationDelay.getValue(), BILINGUAL_TRANSLATION_DELAY_MAX_MS) { prefs.candidates.bilingualTranslationDelay.setValue(it) }
        delayControl(R.string.cloud_candidate_translation_delay, prefs.candidates.cloudTranslationDelay.getValue(), 2000) { prefs.candidates.cloudTranslationDelay.setValue(it) }
        content.addView(
            TextView(context).apply {
                setText(R.string.cloud_candidate_translation_delay_summary)
                textSize = 13f
                setTextColor(context.styledColor(android.R.attr.textColorSecondary))
            },
        )
        content.addView(
            TextView(context).apply {
                setText(R.string.one_hand_mode)
                textSize = 15f
                setTextColor(context.styledColor(android.R.attr.textColorPrimary))
            },
        )
        content.addView(
            RadioGroup(context).apply {
                orientation = RadioGroup.VERTICAL
                AppPrefs.Keyboard.OneHandMode.entries.forEach { mode ->
                    addView(
                        RadioButton(context).apply {
                            id = View.generateViewId()
                            setText(mode.stringRes)
                            textSize = 15f
                            setTextColor(context.styledColor(android.R.attr.textColorPrimary))
                            minHeight = dp(48)
                            isChecked = prefs.keyboard.oneHandMode.getValue() == mode
                            setOnClickListener { prefs.keyboard.oneHandMode.setValue(mode) }
                        },
                    )
                }
            },
        )
        val dialog = AppDialog.build(context, context.getString(R.string.keywords_quick_settings)) { dialog ->
            content.addView(
                TextView(context).apply {
                    setText(R.string.virtual_keyboard)
                    textSize = 15f
                    gravity = Gravity.CENTER
                    minHeight = dp(48)
                    setTextColor(context.styledColor(android.R.attr.textColorPrimary))
                    setBackgroundResource(android.R.drawable.list_selector_background)
                    setOnClickListener {
                        dialog.dismiss()
                        actionListener.listener.onAction(KeyActionManager.getAction("KeyWordsKeyboardMenu"))
                    }
                },
                LinearLayout.LayoutParams(-1, -2),
            )
            dialog.content.addView(
                ScrollView(context).apply { addView(content) },
                android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    context.dp(360),
                ),
            )
            dialog.onPositive()
        }
        service.showDialog(dialog)
    }

    private fun currentTranslationFailure(): CloudTranslationResult.Failure.Kind? = runCatching {
        val manager = CloudTranslationRuntime.manager
        manager.configurationStatus()?.kind ?: manager.status()?.kind
    }.getOrDefault(CloudTranslationResult.Failure.Kind.NOT_CONFIGURED)

    private fun refreshStateSnapshot() {
        runtimeState = RimeDaemon.runtimeState.value
        composing = if (runtimeState == RimeRuntimeState.READY) {
            runCatching { rime.run { statusCached.isComposing } }.getOrDefault(false)
        } else {
            false
        }
        translationFailure = currentTranslationFailure()
        footprintsAvailable = InputFootprints.isAvailable
        voiceAvailable = InputMethodUtils.firstVoiceInput() != null
        renderTiles()
    }

    private fun renderTiles() {
        KeyWordsToolboxAction.entries.forEach { action ->
            val tile = tiles[action] ?: return@forEach
            val availability = resolveKeyWordsToolAvailability(
                action = action,
                rimeState = runtimeState,
                composing = composing,
                translationFailure = translationFailure,
                footprintsAvailable = footprintsAvailable,
                voiceAvailable = voiceAvailable,
            )
            tile.root.isEnabled = availability.enabled
            tile.root.alpha = if (availability.enabled) 1f else 0.45f
            tile.summary.text = when {
                availability.reason != null -> context.getString(availability.reason.messageRes)
                action == KeyWordsToolboxAction.Footprints -> context.getString(
                    R.string.input_footprints_toolbox_summary_compact,
                    recentCount,
                    favoriteCount,
                )
                else -> context.getString(action.summaryRes)
            }
            tile.root.contentDescription = buildString {
                append(context.getString(action.labelRes))
                append('，')
                append(tile.summary.text)
            }
        }
    }

    override fun onAttached() {
        refreshStateSnapshot()
        runtimeJob = service.lifecycleScope.launch {
            RimeDaemon.runtimeState.collect { state ->
                runtimeState = state
                if (state != RimeRuntimeState.READY) composing = false
                renderTiles()
            }
        }
        val store = InputFootprints.storeOrNull
        if (store != null) {
            countsJob = service.lifecycleScope.launch {
                store.counts.collect { counts ->
                    recentCount = counts.recent
                    favoriteCount = counts.favorites
                    renderTiles()
                }
            }
        }
    }

    override fun onCompositionUpdate(data: CompositionProto) {
        composing = data.length > 0
        renderTiles()
    }

    override fun onInputStatusUpdate(value: StatusProto) {
        composing = value.isComposing
        renderTiles()
    }

    override fun onDetached() {
        runtimeJob?.cancel()
        runtimeJob = null
        countsJob?.cancel()
        countsJob = null
        tiles.clear()
    }
}

internal class ToolbarEditorView(
    context: android.content.Context,
    saved: String,
    private val label: (String) -> String,
    private val save: (String) -> Unit,
) : LinearLayout(context) {
    private val selected = resolveKeyWordsToolbarActions(saved).toMutableList()
    private val status =
        TextView(context).apply {
            setText(R.string.product_toolbar_hint)
            textSize = 13f
            setTextColor(context.getColor(R.color.keywords_cocoa_secondary))
            setPadding(0, 0, 0, dp(8))
        }
    private val rows = LinearLayout(context).apply { orientation = VERTICAL }

    init {
        orientation = VERTICAL
        setPadding(0, dp(2), 0, dp(2))
        addView(status, LayoutParams(-1, -2))
        addView(rows, LayoutParams(-1, -2))
        render()
    }

    fun reset() {
        selected.clear()
        selected.addAll(resolveKeyWordsToolbarActions(""))
        save("")
        render()
    }

    private fun persist() {
        save(encodeKeyWordsToolbarActions(selected))
        render()
    }

    private fun render() {
        rows.removeAllViews()
        status.setText(R.string.product_toolbar_hint)
        status.setTextColor(context.getColor(R.color.keywords_cocoa_secondary))
        (selected + KEYWORDS_TOOLBAR_ACTIONS.filterNot { it in selected }).forEach { action ->
            val index = selected.indexOf(action)
            val isSelected = index >= 0
            val row =
                LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(8), 0, dp(2), 0)
                    if (isSelected) {
                        background =
                            GradientDrawable().apply {
                                cornerRadius = dp(12).toFloat()
                                setColor(context.getColor(R.color.keywords_segment_surface))
                            }
                    }
                }
            row.addView(
                CheckBox(context).apply {
                    text = if (isSelected) "${index + 1}. ${label(action)}" else label(action)
                    textSize = 15f
                    setTextColor(context.getColor(R.color.keywords_cocoa))
                    buttonTintList = ColorStateList.valueOf(context.getColor(R.color.keywords_honey))
                    minHeight = dp(48)
                    isChecked = isSelected
                    setOnCheckedChangeListener { _, checked ->
                        if (checked && selected.size == 3) {
                            render()
                            status.setText(R.string.product_toolbar_limit)
                            status.setTextColor(context.getColor(R.color.keywords_wordbook_highlight_3))
                            announceForAccessibility(context.getString(R.string.product_toolbar_limit))
                        } else {
                            if (checked) selected.add(action) else selected.remove(action)
                            persist()
                        }
                    }
                },
                LayoutParams(0, -2, 1f),
            )
            if (isSelected) {
                for (delta in listOf(-1, 1)) {
                    row.addView(
                        ImageButton(context).apply {
                            setImageResource(R.drawable.ic_baseline_arrow_drop_down_24)
                            rotation = if (delta < 0) 180f else 0f
                            imageTintList = ColorStateList.valueOf(context.getColor(R.color.keywords_cocoa))
                            setBackgroundResource(android.R.drawable.list_selector_background)
                            contentDescription = context.getString(if (delta < 0) R.string.product_move_before else R.string.product_move_after, label(action))
                            isEnabled = index + delta in selected.indices
                            alpha = if (isEnabled) 1f else 0.25f
                            setOnClickListener {
                                java.util.Collections.swap(selected, index, index + delta)
                                persist()
                            }
                        },
                        LayoutParams(dp(34), dp(40)),
                    )
                }
            } else {
                row.addView(View(context), LayoutParams(dp(68), 1))
            }
            rows.addView(
                row,
                LayoutParams(-1, -2).apply { bottomMargin = dp(4) },
            )
        }
    }
}
