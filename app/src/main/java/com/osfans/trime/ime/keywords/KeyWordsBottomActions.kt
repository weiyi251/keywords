/* SPDX-License-Identifier: GPL-3.0-or-later */
package com.osfans.trime.ime.keywords

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.osfans.trime.R
import com.osfans.trime.data.theme.ColorManager
import com.osfans.trime.ime.clipboard.ClipboardWindow
import com.osfans.trime.ime.core.TrimeInputMethodService
import com.osfans.trime.ime.window.BoardWindowManager
import com.osfans.trime.ui.main.NavigationRoute
import com.osfans.trime.util.AppUtils
import splitties.dimensions.dp

/**
 * Two shortcuts in the existing bottom spacer.
 *
 * 输入法选择器仍是悬浮弹层；剪贴板入口改成直接挂 [ClipboardWindow]，
 * 与工具栏入口共用同一个界面（悬浮弹层半透明、看不清字，且两套列表/分类代码重复）。
 */
class KeyWordsBottomActions(
    private val service: TrimeInputMethodService,
    private val context: Context,
    private val windowManager: () -> BoardWindowManager,
    private val keyboard: () -> View,
) {
    private var popup: PopupWindow? = null

    private val textColor get() = ColorManager.getColor("key_text_color")
    private val accent get() = ColorManager.getColor("hilited_candidate_text_color")
    private val surface get() = ColorManager.getColor("key_back_color")

    val view = LinearLayout(context).apply {
        id = View.generateViewId()
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), 0, dp(16), 0)
        addView(icon(R.drawable.ic_baseline_keyboard_24, R.string.ime_switch_keyboard) { showInputMethods() })
        addView(View(context), LinearLayout.LayoutParams(0, 1, 1f))
        addView(icon(R.drawable.ic_clipboard_24, R.string.ime_clips_phrases) { showClipboard() })
    }

    private fun icon(drawable: Int, label: Int, action: () -> Unit) = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(48), ViewGroup.LayoutParams.MATCH_PARENT)
        setImageResource(drawable)
        imageTintList = ColorStateList.valueOf(textColor)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        background = ripple()
        contentDescription = context.getString(label)
        setOnClickListener { action() }
    }

    private fun ripple() = RippleDrawable(
        ColorStateList.valueOf(accent and 0x00ffffff or 0x22000000),
        null,
        GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            cornerRadius = context.dp(12).toFloat()
        },
    )

    private fun label(text: CharSequence, action: (() -> Unit)? = null) = TextView(context).apply {
        this.text = text
        textSize = 15f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setTextColor(this@KeyWordsBottomActions.textColor)
        gravity = Gravity.CENTER_VERTICAL
        minHeight = dp(48)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        if (action != null) {
            background = ripple()
            isFocusable = true
            setOnClickListener { action() }
        }
    }

    private fun column() = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    private fun open(content: View, alignEnd: Boolean = true, requestedHeight: Int = context.dp(320)) {
        val board = keyboard()
        if (!board.isAttachedToWindow || board.width == 0 || board.height == 0) return
        val margin = context.dp(8)
        val location = IntArray(2)
        val footerLocation = IntArray(2)
        // A popup is positioned relative to its parent IME window, not the physical screen.
        board.getLocationInWindow(location)
        view.getLocationInWindow(footerLocation)
        val size = bottomPopoverSize(board.width, footerLocation[1] - location[1] + view.height, view.height, margin, context.dp(336), requestedHeight)
        if (size.width <= 0 || size.height <= 0) return
        popup = PopupWindow(content, size.width, size.height, true).apply {
            setBackgroundDrawable(
                GradientDrawable().apply {
                    setColor(surface)
                    cornerRadius = context.dp(18).toFloat()
                },
            )
            elevation = context.dp(8).toFloat()
            isOutsideTouchable = true
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            setOnDismissListener { popup = null }
            showAtLocation(
                board,
                Gravity.TOP or Gravity.LEFT,
                location[0] + if (alignEnd) board.width - size.width - margin else margin,
                footerLocation[1] - size.height - margin,
            )
        }
    }

    fun dismiss() {
        popup?.dismiss()
        popup = null
    }

    private fun showInputMethods() {
        dismiss()
        val manager = service.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val body = column()
        val entries = column()
        manager.enabledInputMethodList.forEach { info ->
            entries.addView(
                label(if (info.packageName == service.packageName) context.getString(R.string.app_name_release) else info.loadLabel(service.packageManager)) {
                    dismiss()
                    runCatching { service.switchInputMethod(info.id) }.onFailure { manager.showInputMethodPicker() }
                }.apply {
                    if (info.packageName == service.packageName) {
                        setTextColor(accent)
                        isSelected = true
                    }
                },
                LinearLayout.LayoutParams(-1, -2),
            )
        }
        body.addView(ScrollView(context).apply { addView(entries) }, LinearLayout.LayoutParams(-1, 0, 1f))
        body.addView(
            label(context.getString(R.string.ime_keyboard_settings)) {
                dismiss()
                AppUtils.launchMainToDest(service, NavigationRoute.InputPreferences)
            },
        )
        open(body, alignEnd = false, requestedHeight = context.dp((manager.enabledInputMethodList.size + 1) * 52))
    }

    /** 与工具栏入口共用同一个界面，不再自建悬浮弹层。 */
    private fun showClipboard() {
        dismiss()
        windowManager().attachWindow(ClipboardWindow())
    }
}

internal data class BottomPopoverSize(val width: Int, val height: Int)

internal fun bottomPopoverSize(boardWidth: Int, boardHeight: Int, footerHeight: Int, margin: Int, preferredWidth: Int, preferredHeight: Int) = BottomPopoverSize(minOf(preferredWidth, (boardWidth - 2 * margin).coerceAtLeast(0)), minOf(preferredHeight, (boardHeight - footerHeight - 2 * margin).coerceAtLeast(0)))
