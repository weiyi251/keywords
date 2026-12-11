/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ui.main

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import com.osfans.trime.R

/**
 * 项目统一的弹窗（2026-11-15 加）。
 *
 * 系统 `AlertDialog` 那套（直角白底、纯文字按钮、系统字重标题）跟应用内任何一页都不是一个语言，
 * 用户反馈「弹窗太普通，与整体项目 ui 设计不符」。这里改成与设置页同一套：
 * 20dp 圆角白卡 + 卡片描边、17sp 加粗标题、底部灰胶囊 / 实心胶囊两个按钮。
 *
 * 背景走 [R.drawable.keywords_dialog_surface]，同时把窗口背景置透明——
 * 不置透明的话系统会在圆角卡外面再套一圈直角白底，圆角等于白做。
 *
 * 用法：
 * ```
 * AppDialog.build(context, title) { dialog ->
 *     dialog.content.addView(...)   // 内容塞进圆角卡
 *     dialog.onPositive { ... }     // 可选；不设就只有关闭叉
 * }.show()
 * ```
 */
internal object AppDialog {
    fun build(
        context: Context,
        title: CharSequence,
        topAligned: Boolean = false,
        body: (AppDialogHandle) -> Unit,
    ): AlertDialog {
        val root = LayoutInflater.from(context).inflate(R.layout.keywords_dialog, FrameLayout(context), false)
        val titleView = root.findViewById<TextView>(R.id.dialog_title)
        val positive = root.findViewById<TextView>(R.id.dialog_positive)
        val negative = root.findViewById<TextView>(R.id.dialog_negative)
        val reset = root.findViewById<TextView>(R.id.dialog_reset)
        val close = root.findViewById<View>(R.id.dialog_close)
        val content = root.findViewById<FrameLayout>(R.id.dialog_body)
        titleView.text = title
        positive.setText(android.R.string.ok)
        negative.setText(android.R.string.cancel)

        val density = context.resources.displayMetrics.density
        fun dp(value: Float) = (value * density).toInt()
        val dialog =
            AlertDialog.Builder(context).setView(root).create().apply {
                setOnShowListener {
                    window?.apply {
                        // 圆角卡之外必须透明：系统默认铺一层直角白底，会把圆角盖掉
                        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                        // 宽度留出页面边距，不要撑满整屏（撑满就没有「浮起来」的感觉）
                        setLayout(
                            (context.resources.displayMetrics.widthPixels - dp(48f)).coerceAtLeast(dp(240f)),
                            WindowManager.LayoutParams.WRAP_CONTENT,
                        )
                        if (topAligned) {
                            // 输入法里的「标签 / 分类名」弹窗要一边看候选词一边打字。
                            // 默认居中会压住候选栏，改成顶部浮层，候选栏始终露出来。
                            setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                            val attrs = attributes
                            attrs.y = dp(56f)
                            attributes = attrs
                        }
                    }
                }
            }
        // 按钮的默认动作就是关弹窗，调用方只管业务逻辑：这样不会出现「点了确定弹窗不消失」
        body(AppDialogHandle(context, dialog, positive, negative, reset, close, content))
        return dialog
    }
}

/** 弹窗内容与按钮的句柄，避免调用方到处 findViewById。 */
@Suppress("MemberVisibilityCanBePrivate")
internal class AppDialogHandle(
    private val context: Context,
    private val dialog: AlertDialog,
    private val positive: TextView,
    private val negative: TextView,
    private val reset: TextView,
    private val close: View,
    /** 内容容器：调用方把自己的控件加进来。 */
    val content: FrameLayout,
) {
    init {
        // 默认两个按钮都藏起来：不是每个弹窗都需要「确定」。
        // 只在调用方真的接了动作时才显示，避免出现一排按了没反应的按钮。
        positive.visibility = View.INVISIBLE
        negative.visibility = View.INVISIBLE
        close.setOnClickListener { dialog.dismiss() }
    }

    /** 关闭弹窗：给「点一行就关掉」的动作行用，等价于点标题行的关闭叉。 */
    fun dismiss() {
        dialog.dismiss()
    }

    /**
     * 标题行右侧的次要动作，用于「恢复默认」这类**不关闭弹窗**的操作。
     *
     * 为什么不放底部第三个胶囊：底部两个按钮是「取消 / 确定」这一组决定去留的动作，
     * 中间塞一个「恢复默认」会让三个按钮看起来同级，而它其实只是个快捷方式——
     * 点了之后用户还要接着调滑杆。放标题行、用次要色，层级才对。
     */
    fun onReset(
        text: Int,
        action: () -> Unit,
    ) {
        reset.visibility = View.VISIBLE
        reset.setText(text)
        reset.setOnClickListener { action() }
    }

    /**
     * 关闭叉：默认只关弹窗。传入 [beforeDismiss] 可以在关之前做点事
     * （例如滑杆弹窗在关闭时把值落盘）。
     */
    fun onClose(beforeDismiss: () -> Unit = {}) {
        close.setOnClickListener {
            beforeDismiss()
            dialog.dismiss()
        }
    }

    fun onPositive(
        text: Int = android.R.string.ok,
        beforeDismiss: () -> Unit = {},
    ) {
        positive.visibility = View.VISIBLE
        positive.setText(text)
        positive.setOnClickListener {
            beforeDismiss()
            dialog.dismiss()
        }
    }

    fun onNegative(
        text: Int = android.R.string.cancel,
        beforeDismiss: () -> Unit = {},
    ) {
        negative.visibility = View.VISIBLE
        negative.setText(text)
        negative.setOnClickListener {
            beforeDismiss()
            dialog.dismiss()
        }
    }
}
