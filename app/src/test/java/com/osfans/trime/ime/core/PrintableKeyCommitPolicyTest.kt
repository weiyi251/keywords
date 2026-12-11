/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.core

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val SERVICE_PATH = "src/main/java/com/osfans/trime/ime/core/TrimeInputMethodService.kt"

private fun serviceSource(): String = File(SERVICE_PATH).readText()

class PrintableKeyCommitPolicyTest :
    FunSpec({
        test("可打印 ASCII 键以文本上屏，供只消费 commitText 的远程应用使用") {
            printableKeyCommitText('a'.code, ctrl = false, alt = false, meta = false, shift = false) shouldBe "a"
            printableKeyCommitText('1'.code, ctrl = false, alt = false, meta = false, shift = false) shouldBe "1"
            printableKeyCommitText(' '.code, ctrl = false, alt = false, meta = false, shift = false) shouldBe " "
            printableKeyCommitText('~'.code, ctrl = false, alt = false, meta = false, shift = false) shouldBe "~"
        }

        test("Shift 的小写 keysym 提升为大写，已大写的 keysym 原样保留") {
            printableKeyCommitText('a'.code, ctrl = false, alt = false, meta = false, shift = true) shouldBe "A"
            printableKeyCommitText('A'.code, ctrl = false, alt = false, meta = false, shift = true) shouldBe "A"
            printableKeyCommitText('1'.code, ctrl = false, alt = false, meta = false, shift = true) shouldBe "1"
        }

        test("控制键组合仍走原始按键事件") {
            listOf(
                Triple(true, false, false),
                Triple(false, true, false),
                Triple(false, false, true),
            ).forEach { (ctrl, alt, meta) ->
                printableKeyCommitText('c'.code, ctrl = ctrl, alt = alt, meta = meta, shift = false) shouldBe null
                printableKeyCommitText('1'.code, ctrl = ctrl, alt = alt, meta = meta, shift = false) shouldBe null
            }
        }

        test("非可打印键（退格/回车/制表/方向键）不走文本上屏") {
            listOf(0x08, 0x0A, 0x0D, 0x09, 0x1B, 0x7F, 0xFF08, 0xFF0D, 0xFF09, 0xFF51).forEach { value ->
                printableKeyCommitText(value, ctrl = false, alt = false, meta = false, shift = false) shouldBe null
            }
        }

        test("虚拟键盘分支先尝试文本上屏，再退回原始按键事件") {
            val body = serviceSource().substringAfter("is RimeMessage.KeyMessage ->")
                .substringBefore("is RimeMessage.DeployMessage ->")
            body shouldContain "printableKeyCommitText("
            body shouldContain "printable != null -> commitText(printable)"
            // 文本上屏的分支必须排在按键事件之前，否则远程应用仍收不到英数
            body.indexOf("printable != null -> commitText(printable)") shouldBeLessThan
                body.indexOf("sendDownUpKeyEvent(")
            // 物理键盘分支保持原样：仍按原始按键事件转发
            body.substringAfter("} else {") shouldContain "sendDownKeyEvent(eventTime, keyCode, it.modifiers.metaState)"
            body shouldNotContain "P_msg"
            body shouldNotContain "P_key"
        }
    })
