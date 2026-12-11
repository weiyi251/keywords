/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords

import android.text.InputType
import android.view.KeyEvent
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class KeyWordsEditorStateTest :
    StringSpec({
        "selection availability follows range and password state" {
            KeyWordsEditorState().withSelection(2, 5).canCutOrCopy shouldBe true
            KeyWordsEditorState().withSelection(5, 5).canCutOrCopy shouldBe false
            KeyWordsEditorState(passwordEditor = true).withSelection(2, 5).canCutOrCopy shouldBe false
        }

        "selection mode transitions follow editing actions" {
            val selecting = KeyWordsEditorState().afterSuccessfulAction(KeyWordsEditorAction.SelectAll)
            selecting.selectionMode shouldBe true

            selecting.afterSuccessfulAction(KeyWordsEditorAction.MoveLeft).selectionMode shouldBe true
            selecting.afterSuccessfulAction(KeyWordsEditorAction.Copy).selectionMode shouldBe false
            selecting.afterSuccessfulAction(KeyWordsEditorAction.Cut).selectionMode shouldBe false
            selecting.afterSuccessfulAction(KeyWordsEditorAction.Paste).selectionMode shouldBe false
            selecting.afterSuccessfulAction(KeyWordsEditorAction.Backspace).selectionMode shouldBe false
            selecting.afterSuccessfulAction(KeyWordsEditorAction.ForwardDelete).selectionMode shouldBe false
        }

        "input switch resets transient editor state" {
            KeyWordsEditorState(
                selectionStart = 2,
                selectionEnd = 5,
                selectionMode = true,
            ).resetForEditor(passwordEditor = true) shouldBe KeyWordsEditorState(passwordEditor = true)
        }

        "password input variations are detected without reading text" {
            isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD) shouldBe true
            isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) shouldBe true
            isPasswordInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD) shouldBe true
            isPasswordInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_NORMAL) shouldBe false
            isPasswordInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_NORMAL) shouldBe false
        }

        "only navigation and deletion actions repeat" {
            KeyWordsEditorAction.entries.filter { it.repeatable } shouldBe listOf(
                KeyWordsEditorAction.MoveUp,
                KeyWordsEditorAction.MoveDown,
                KeyWordsEditorAction.MoveLeft,
                KeyWordsEditorAction.MoveRight,
                KeyWordsEditorAction.Backspace,
                KeyWordsEditorAction.ForwardDelete,
            )
            KEYWORDS_EDITOR_REPEAT_INITIAL_DELAY_MS shouldBe 350L
            KEYWORDS_EDITOR_REPEAT_INTERVAL_MS shouldBe 50L
        }

        "action executor maps selection movement and editing shortcuts" {
            val sentKeys = mutableListOf<Pair<Int, Boolean>>()
            val menuActions = mutableListOf<Triple<Int, Int, Boolean>>()
            val executor = KeyWordsEditorActionExecutor(
                sendKey = { keyCode, shift ->
                    sentKeys += keyCode to shift
                    true
                },
                performMenuAction = { menuAction, fallbackKeyCode, shift ->
                    menuActions += Triple(menuAction, fallbackKeyCode, shift)
                    true
                },
            )

            executor.execute(KeyWordsEditorAction.MoveLeft, KeyWordsEditorState(selectionMode = true)) shouldBe true
            executor.execute(KeyWordsEditorAction.Redo, KeyWordsEditorState()) shouldBe true

            sentKeys shouldBe listOf(KeyEvent.KEYCODE_DPAD_LEFT to true)
            menuActions shouldBe listOf(Triple(android.R.id.redo, KeyEvent.KEYCODE_Z, true))
        }

        "action executor blocks cut and copy in password fields" {
            var menuCalls = 0
            val executor = KeyWordsEditorActionExecutor(
                sendKey = { _, _ -> true },
                performMenuAction = { _, _, _ ->
                    menuCalls += 1
                    true
                },
            )
            val passwordSelection = KeyWordsEditorState(passwordEditor = true).withSelection(1, 3)

            executor.execute(KeyWordsEditorAction.Cut, passwordSelection) shouldBe false
            executor.execute(KeyWordsEditorAction.Copy, passwordSelection) shouldBe false
            menuCalls shouldBe 0
        }

        "repeat controller cancels pending callbacks when stopped" {
            val scheduled = mutableListOf<Pair<Runnable, Long>>()
            val removed = mutableListOf<Runnable>()
            val performed = mutableListOf<KeyWordsEditorAction>()
            val controller = KeyWordsEditorRepeatController(
                postDelayed = { runnable, delay -> scheduled += runnable to delay },
                removeCallback = { removed += it },
                perform = {
                    performed += it
                    true
                },
            )

            controller.start(KeyWordsEditorAction.MoveRight) shouldBe true
            performed shouldBe listOf(KeyWordsEditorAction.MoveRight)
            scheduled.map { it.second } shouldBe listOf(KEYWORDS_EDITOR_REPEAT_INITIAL_DELAY_MS)
            controller.isRunning shouldBe true

            val pending = scheduled.single().first
            pending.run()
            performed shouldBe listOf(
                KeyWordsEditorAction.MoveRight,
                KeyWordsEditorAction.MoveRight,
            )
            scheduled.last().second shouldBe KEYWORDS_EDITOR_REPEAT_INTERVAL_MS
            controller.stop()
            controller.isRunning shouldBe false
            removed.last() shouldBe pending
        }
    })
