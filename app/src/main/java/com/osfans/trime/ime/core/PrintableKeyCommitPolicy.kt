/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

/** 可打印 ASCII 区间（含空格，不含 DEL）。 */
private val PRINTABLE_ASCII = 0x20..0x7E

/**
 * 判断一个「Rime 未消费、被回吐成 `RimeMessage.KeyMessage`」的按键，
 * 是否应该以**文本上屏**（`InputConnection.commitText`）而不是
 * **原始按键事件**（`InputConnection.sendKeyEvent`）的方式投递给目标应用。
 *
 * 背景（2026-10-13 装机实测）：ascii／英文模式下，Rime 对未消费的可打印键回吐
 * `KeyMessage`，本应用原先一律用 `sendKeyEvent` 转发。普通编辑器两条路径等效，
 * 但远程桌面／输入桥接类应用（如 uu 远程）只消费 `commitText`、不处理注入的按键事件，
 * 于是表现为「中文（走 commitText）能进，英文和数字（走 sendKeyEvent）进不去」。
 *
 * 只在没有 Ctrl／Alt／Meta 组合键、且 keysym 落在可打印 ASCII 区间时才改走文本，
 * 保证 Enter／Tab／方向键／快捷键仍按原始按键事件投递。Shift 予以保留：Rime 的
 * keysym 通常已经带出 Shift 后的字符，这里再对小写字母兜一次，避免 Shift+A 落成小写。
 *
 * @return 需要上屏的文本；`null` 表示继续走原始按键事件。
 */
internal fun printableKeyCommitText(
    value: Int,
    ctrl: Boolean,
    alt: Boolean,
    meta: Boolean,
    shift: Boolean,
): String? {
    if (ctrl || alt || meta) return null
    if (value !in PRINTABLE_ASCII) return null
    val ch = value.toChar()
    return if (shift && ch in 'a'..'z') ch.uppercaseChar().toString() else ch.toString()
}
