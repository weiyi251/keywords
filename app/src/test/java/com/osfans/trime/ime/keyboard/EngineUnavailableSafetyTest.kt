/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val GESTURE_FRAME = "src/main/java/com/osfans/trime/ime/keyboard/GestureFrame.kt"
private const val KEY = "src/main/java/com/osfans/trime/ime/keyboard/Key.kt"
private const val KEY_ACTION = "src/main/java/com/osfans/trime/ime/keyboard/KeyAction.kt"
private const val KEY_VIEW = "src/main/java/com/osfans/trime/ime/keyboard/KeyView.kt"
private const val KEYBOARD_WINDOW = "src/main/java/com/osfans/trime/ime/keyboard/KeyboardWindow.kt"
private const val UNROLLED_WINDOW =
    "src/main/java/com/osfans/trime/ime/candidates/unrolled/window/BaseUnrolledCandidateWindow.kt"

/**
 * 「视图/引擎拿不到就直接 `!!`」这一类崩溃的共同点：只在装机后偶发，JVM 单测跑不出来，
 * 而且本项目无 Robolectric（`app/build.gradle.kts` 只有 junit + kotest）。
 * 所以这里的守护是源码不变量：把 `!!` 挡在外面，并钉住「拿不到时的安全默认值」写在代码里。
 * 来源：out/review/C-ime-ui.md 的 H1 / H2 / H3（2026-10-13 审查）。
 */
class EngineUnavailableSafetyTest :
    StringSpec({
        "rime 会话拿不到时不崩：三处 getFirstSessionOrNull 一律可空" {
            for (path in listOf(KEY, KEY_ACTION, KEY_VIEW)) {
                val source = File(path).readText()
                source shouldNotContain "getFirstSessionOrNull()!!"
                source shouldContain "private val rime get() = RimeDaemon.getFirstSessionOrNull()"
            }
            // 引擎未就绪时的安全默认值必须显式写出来，不能靠 `!!` 崩出「引擎没起来」的假象。
            // Key.getLabel：未就绪按中文态（显示配置里的 label），不是键名。
            File(KEY).readText() shouldContain
                "rime?.run { statusCached }?.let { it.isAsciiMode || it.isAsciiPunct } != true"
            // KeyAction.adjustCase / getLabel：未就绪视为非 ascii，与上面一致。
            File(KEY_ACTION).readText() shouldContain "status?.isAsciiMode == false"
            // Key.checkKeyAction 连读四次状态，未就绪整体返回 null 而不是崩。
            File(KEY).readText() shouldContain "val rime = rime ?: return null"
        }

        "GestureFrame 没有 LifecycleOwner 时禁用手势协程，而不是抛 NPE" {
            val source = File(GESTURE_FRAME).readText()
            source shouldNotContain "findViewTreeLifecycleOwner()?.lifecycleScope!!"
            source shouldContain "private val lifecycleScope: CoroutineScope? by lazy {"
            // 长按与连发两处：拿不到作用域就不起协程。
            source.split("lifecycleScope?.launch").size - 1 shouldBe 2
            // 懒双击是唯一「不处理就等于吞掉这次按键」的地方，必须有兜底：
            // 没有作用域时立即按单击派发，否则用户点一下没反应。
            source shouldContain "if (scope == null) {"
            source shouldContain "doubleTapJob = null"
        }

        "展开候选窗口不因缺 LifecycleOwner 而崩" {
            val source = File(UNROLLED_WINDOW).readText()
            source shouldNotContain "findViewTreeLifecycleOwner()!!"
            source shouldContain "private var lifecycleCoroutineScope: LifecycleCoroutineScope? = null"
            source shouldContain "candidateLayout.findViewTreeLifecycleOwner()?.lifecycleScope"
            source shouldContain "lifecycleCoroutineScope?.launch"
        }

        "键盘视图缓存有上限并按最近使用淘汰" {
            val source = File(KEYBOARD_WINDOW).readText()
            // 原来是 `mutableMapOf` 只增不减：横竖屏各一份、符号页各一份，反复旋转线性涨。
            source shouldNotContain "mutableMapOf<String, Pair<Keyboard, KeyboardView>>"
            source shouldContain "object : LinkedHashMap<String, Pair<Keyboard, KeyboardView>>(16, 0.75f, true)"
            source shouldContain "override fun removeEldestEntry"
            source shouldContain "size > CACHED_KEYBOARDS_LIMIT"
            source shouldContain "const val CACHED_KEYBOARDS_LIMIT = 16"
        }

        "缺 owner 的兜底不许散成新的 `!!`" {
            for (path in listOf(GESTURE_FRAME, KEYBOARD_WINDOW, UNROLLED_WINDOW)) {
                val offenders =
                    File(path).readText()
                        .lineSequence()
                        .filter { "!!" in it && !it.trim().startsWith("//") && !it.trim().startsWith("*") }
                        .toList()
                offenders shouldBe emptyList()
            }
        }
    })
