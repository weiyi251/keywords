/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ui.main

import android.content.Context
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder
import com.osfans.trime.R

/**
 * 页内滑杆行（2026-11-15 加）：滑杆直接躺在行里，拖动即生效，不弹窗。
 *
 * 为什么换掉 [com.osfans.trime.ui.main.settings.DialogSeekBarPreference]：
 * 自定义主题的取景预览就在同一页上，而弹窗会把预览整个盖住——每调一根参数都要
 * 「点开 → 拖 → 确定 → 看预览 → 再点开」，用户反馈「交互不好看，有点乱」。
 * 页内滑杆拖动时右侧数字与上方预览同步刷新，一次成型。
 *
 * **两个回调必须分开**（这是换成页内滑杆的必要设计，不是可选优化）：
 * · [onValueChanged] 在拖动中每一格都调用，只做便宜的事（重画预览、改几个颜色值）；
 * · [onValueCommitted] 只在**抬手**时调用，做贵的事（把参数落盘、重跑整条图片处理链）。
 * 合成一个回调的话，拖一次滑杆会触发几十次模糊运算，预览卡成幻灯片。
 *
 * 值不写 SharedPreferences（这些参数的真身在 `CustomAppearance`），所以 `isPersistent = false`。
 */
internal class SliderRow(
    context: Context,
    private val minValue: Int,
    private val maxValue: Int,
    initial: Int,
    private val unit: String = "",
) : Preference(context) {
    /** 拖动中（每一格）：只做便宜的事。 */
    var onValueChanged: (Int) -> Unit = {}

    /** 抬手时（一次拖动只一次）：落盘 + 重跑处理链。 */
    var onValueCommitted: (Int) -> Unit = {}

    private var current = initial.coerceIn(minValue, maxValue)

    /** 行下方那行说明文字；为空则不占位。用于解释「为什么这根滑杆拖不动」。 */
    private var summaryText: CharSequence? = null

    init {
        layoutResource = R.layout.keywords_preference_slider
        isIconSpaceReserved = false
        isSingleLineTitle = false
        isPersistent = false
        // 行本身不可点：能操作的是里面那根滑杆。不设这一条，点标题会触发水波纹却什么也不发生，
        // 看起来像「点不动」
        isSelectable = false
    }

    /** 外部（换图、重置）要求把滑杆挪到某个值。不触发回调，否则会把调用方刚写的值又写回去。 */
    fun showValue(value: Int) {
        val next = value.coerceIn(minValue, maxValue)
        if (next == current) return
        current = next
        notifyChanged()
    }

    fun snapshot(): Int = current

    /**
     * 设置行下方那行说明。**不走** `setSummary()`：那个会 `notifyChanged()`，
     * 在拖动路径上调用就会把正在拖的滑杆重绑掉（见 [SliderDragTest]）。
     */
    fun setHint(text: CharSequence?) {
        if (summaryText == text) return
        summaryText = text
        notifyChanged()
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val valueText = holder.findViewById(R.id.slider_value) as? TextView ?: return
        val bar = holder.findViewById(R.id.slider_bar) as? SeekBar ?: return
        valueText.text = format(current)
        // 不可用时整行降到半透明：否则用户看到一根长得完全正常的滑杆，
        // 手指在上面拖半天没反应，只能得出「这个设置坏了」的结论
        // （装机反馈「有的参数滑不动」就是这个）。
        val alpha = if (isEnabled) 1f else DISABLED_ALPHA
        bar.alpha = alpha
        valueText.alpha = alpha
        bar.isEnabled = isEnabled
        bar.max = (maxValue - minValue).coerceAtLeast(1)
        bar.progress = current - minValue
        // 说明文字（没选背景图 / 没开毛玻璃时才由调用方设置）。空串就藏起来，
        // 免得留一行空白把卡片撑高。
        val summary = holder.findViewById(android.R.id.summary) as? TextView
        summary?.let {
            val text = summaryText
            it.text = text
            it.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        bar.setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(
                    seekBar: SeekBar?,
                    progress: Int,
                    fromUser: Boolean,
                ) {
                    if (!fromUser) return
                    val value = progress + minValue
                    if (value == current) return
                    current = value
                    // 只改文字，**不** notifyChanged：bind 过程中重排会把正在拖的视图换掉，
                    // 手指还在滑杆上时拖动直接中断（装机表现为「拖一格就弹回去」）
                    valueText.text = format(value)
                    onValueChanged(value)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    onValueCommitted(snapshot())
                }
            },
        )
    }

    private fun format(value: Int) = if (unit.isEmpty()) "$value" else "$value$unit"

    companion object {
        /** 不可用时的透明度：看得出来变灰，但仍读得清数字。 */
        private const val DISABLED_ALPHA = 0.35f
    }
}
