/*
 * SPDX-FileCopyrightText: 2015 - 2025 Rime community
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main.settings

import android.content.Context
import android.content.res.TypedArray
import android.util.AttributeSet
import android.widget.SeekBar
import androidx.appcompat.app.AlertDialog
import androidx.preference.DialogPreference
import com.osfans.trime.R
import splitties.dimensions.dp
import splitties.resources.resolveThemeAttribute
import splitties.views.dsl.core.add
import splitties.views.dsl.core.horizontalMargin
import splitties.views.dsl.core.lParams
import splitties.views.dsl.core.matchParent
import splitties.views.dsl.core.seekBar
import splitties.views.dsl.core.textView
import splitties.views.dsl.core.verticalLayout
import splitties.views.dsl.core.verticalMargin
import splitties.views.gravityHorizontalCenter
import splitties.views.textAppearance

/**
 * Custom preference which represents a seek bar which shows the current value in the summary. The
 * value can be changed by clicking on the preference, which brings up a dialog which a seek bar.
 * This implementation also allows for a min / max step value, while being backwards compatible.
 *
 * @see R.styleable.DialogSeekBarPreferenceAttrs for which xml attributes this preference accepts
 *  besides the default Preference attributes.
 *
 * @property default The default value of this preference.
 * @property min The minimum value of the seek bar. Must not be greater or equal than [max].
 * @property max The maximum value of the seek bar. Must not be lesser or equal than [min].
 * @property step The step in which the seek bar increases per move. If the provided value is less
 *  than 1, 1 will be used as step. Note that the xml attribute's name for this property is
 *  [R.styleable.DialogSeekBarPreferenceAttrs_seekBarIncrement].
 * @property unit The unit to show after the value. Set to an empty string to disable this feature.
 */
class DialogSeekBarPreference : DialogPreference {
    private var value = 0
    var default: Int
    var systemDefaultText: String? = null
    var min: Int
    var max: Int
    var step: Int
    var unit: String
    var useMinAsDefault: Boolean

    @Suppress("unused")
    constructor(context: Context) : this(context, null)
    constructor(context: Context, attrs: AttributeSet?) :
        this(context, attrs, androidx.preference.R.attr.preferenceStyle)
    constructor(context: Context, attrs: AttributeSet?, defStyleAttr: Int) : super(context, attrs, defStyleAttr) {
        context.theme.obtainStyledAttributes(attrs, R.styleable.DialogSeekBarPreferenceAttrs, 0, 0).run {
            try {
                min = getInt(R.styleable.DialogSeekBarPreferenceAttrs_min, 0)
                max = getInt(R.styleable.DialogSeekBarPreferenceAttrs_max, 100)
                step = getInt(R.styleable.DialogSeekBarPreferenceAttrs_seekBarIncrement, 1)
                default =
                    getInt(R.styleable.DialogSeekBarPreferenceAttrs_android_defaultValue, 0)
                systemDefaultText =
                    getString(R.styleable.DialogSeekBarPreferenceAttrs_systemDefaultValueText)
                unit = getString(R.styleable.DialogSeekBarPreferenceAttrs_unit) ?: ""
                useMinAsDefault = getBoolean(R.styleable.DialogSeekBarPreferenceAttrs_useMinAsDefault, false)
                if (getBoolean(R.styleable.DialogSeekBarPreferenceAttrs_useSimpleSummaryProvider, false)) {
                    summaryProvider = SimpleSummaryProvider
                }
            } finally {
                recycle()
            }
        }
    }

    override fun persistInt(value: Int): Boolean = super.persistInt(value).also {
        if (it) this@DialogSeekBarPreference.value = value
    }

    /**
     * 直接设定内部值，不写 SharedPreferences（2026-11-15 加）。
     *
     * 给「值存在别处、只是借用这根滑杆来调」的调用方用：这类行设 `isPersistent = false`，
     * 于是 [persistInt] 恒返回 false，内部 [value] 永远停在建行时那个数——
     * 症状是拖完回去再点开，弹窗又跳回原位置。
     */
    fun setValueSilently(value: Int) {
        this.value = value
    }

    /**
     * 把当前值显示到行内另一个人 TextView 上（2026-11-15 加）。
     *
     * 通常是 `@id/nested_value`：从属行把「当前数值」放在标题右侧单独一列，
     * 而 `DialogSeekBarPreference` 只会往 `@android:id/summary` 写。
     * 设了这里之后 summary 仍会被框架清空，数值只出现在这一列，不会重复。
     */
    var valueViewId: Int? = null

    override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val id = valueViewId ?: return
        val view = holder.findViewById(id) as? android.widget.TextView ?: return
        view.text = getTextForValue(value)
    }

    override fun setDefaultValue(defaultValue: Any?) {
        super.setDefaultValue(defaultValue)
        default = defaultValue as? Int ?: 0
    }

    override fun onGetDefaultValue(a: TypedArray, index: Int): Any = a.getInteger(index, default)

    override fun onSetInitialValue(defaultValue: Any?) {
        value = getPersistedInt(defaultValue as? Int ?: default)
    }

    override fun onClick() {
        showSeekBarDialog()
    }

    /**
     * Generates the text for the given [value] and adds the defined [unit] at the end.
     * If [systemDefaultText] is not null this method tries to match the given [value] with
     * [default] and returns [systemDefaultText] upon matching.
     */
    private fun getTextForValue(value: Int): String = if (systemDefaultText != null && value == (if (useMinAsDefault) min else default)) {
        systemDefaultText!!
    } else {
        "$value $unit"
    }

    /**
     * Shows the seek bar dialog.
     *
     * 2026-11-15 换用项目统一弹窗骨架（`AppDialog`）：系统 AlertDialog 的直角白底、
     * 纯文字按钮与系统字重标题跟应用内任何一页都不是一个语言，用户反馈
     * 「弹窗太普通，与整体项目 ui 设计不符」。
     * 弹窗内容保持不变——一根滑杆 + 一个大号当前值；变的是外壳与按钮。
     */
    private fun showSeekBarDialog() = with(context) {
        val valueText = textView {
            text = getTextForValue(value)
            textSize = 30f
            gravity = gravityHorizontalCenter
            setTextColor(
                androidx.core.content.ContextCompat.getColor(context, R.color.keywords_cocoa),
            )
        }
        val seekBar = seekBar {
            max = getProgressForValue(this@DialogSeekBarPreference.max)
            progress = getProgressForValue(value)
            // 2026-11-16：轨道/拇指统一到全 App 那套 drawable，和页内滑杆
            // （SliderRow）、云翻译页滑杆同款——此前弹窗里是系统默认样式，
            // 与设置页其余滑杆明显不是一个设计。高度也对齐到 32dp。
            progressDrawable = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.keywords_slider_track)
            thumb = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.keywords_slider_thumb)
            splitTrack = false
            minimumHeight = dp(32)
            setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(
                        seekBar: SeekBar?,
                        progress: Int,
                        fromUser: Boolean,
                    ) {
                        valueText.text = getTextForValue(getValueForProgress(progress))
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                },
            )
        }
        com.osfans.trime.ui.main.AppDialog.build(this, this@DialogSeekBarPreference.title ?: "") { dialog ->
            dialog.content.addView(
                verticalLayout {
                    gravity = gravityHorizontalCenter
                    if (dialogMessage != null) {
                        val messageText = textView { text = dialogMessage }
                        add(
                            messageText,
                            lParams {
                                width = matchParent
                                bottomMargin = dp(4)
                            },
                        )
                    }
                    add(valueText, lParams { verticalMargin = dp(10) })
                    add(
                        seekBar,
                        lParams {
                            width = matchParent
                            topMargin = dp(4)
                            bottomMargin = dp(8)
                        },
                    )
                },
                android.widget.LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            dialog.onClose {
                val actualValue = getValueForProgress(seekBar.progress)
                if (callChangeListener(actualValue)) {
                    persistInt(actualValue)
                    notifyChanged()
                }
            }
            dialog.onPositive {
                val actualValue = getValueForProgress(seekBar.progress)
                if (callChangeListener(actualValue)) {
                    persistInt(actualValue)
                    notifyChanged()
                }
            }
            // 「恢复默认」原来挂在系统的 neutral 按钮上，换外壳后底部只剩
            // 取消/确定两个位置，于是把它挪到标题行——点了不关弹窗，
            // 用户通常还要接着调。语义保持不变：写默认值并通知。
            dialog.onReset(R.string.default_) {
                seekBar.progress = getProgressForValue(default)
                valueText.text = getTextForValue(default)
            }
        }.show()
    }

    /**
     * Converts the actual value to a progress value which the Android SeekBar implementation can
     * handle. (Android's SeekBar step is fixed at 1 and min at 0)
     *
     * @param value The actual value.
     * @return the internal value which is used to allow different min and step values.
     */
    private fun getProgressForValue(value: Int) = (value - min) / step

    /**
     * Converts the Android SeekBar value to the actual value.
     *
     * @param progress The progress value of the SeekBar.
     * @return the actual value which is ready to use.
     */
    private fun getValueForProgress(progress: Int) = (progress * step) + min

    object SimpleSummaryProvider : SummaryProvider<DialogSeekBarPreference> {
        override fun provideSummary(preference: DialogSeekBarPreference): CharSequence = preference.getTextForValue(preference.value)
    }
}
