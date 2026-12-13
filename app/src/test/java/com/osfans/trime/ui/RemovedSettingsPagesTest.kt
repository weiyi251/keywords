/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val NAVIGATION_ROUTE = "src/main/java/com/osfans/trime/ui/main/NavigationRoute.kt"
private const val MAIN_VIEW_MODEL = "src/main/java/com/osfans/trime/ui/main/MainViewModel.kt"
private const val MAIN_ACTIVITY = "src/main/java/com/osfans/trime/ui/main/MainActivity.kt"
private const val SWITCH_OPTION_WINDOW = "src/main/java/com/osfans/trime/ime/switches/SwitchOptionWindow.kt"
private const val ACTION_LISTENER = "src/main/java/com/osfans/trime/ime/keyboard/CommonKeyboardActionListener.kt"
private const val USER_DICT_DIR = "src/main/java/com/osfans/trime/ui/main/settings/userdict/"
private const val PROFILE_FRAGMENT = "src/main/java/com/osfans/trime/ui/main/settings/ProfileSettingsFragment.kt"

/**
 * 「用户词典」「配置」两页入口已从高级设置删除（2026-12-12），本轮把不可达的
 * 路由、Fragment 与配套接线一并清掉，防止以后又被误接线「复活」。
 *
 * 「输入方案」页**不删**：输入法内的「启用方案」按钮和 settings 键的 schema
 * 动作仍在调用它，删路由会让点击直接崩。
 */
class RemovedSettingsPagesTest :
    StringSpec({
        val navigation = File(NAVIGATION_ROUTE).readText()

        "用户词典与配置页的路由和实现都已删除" {
            navigation shouldNotContain "UserDictionaryFragment"
            navigation shouldNotContain "ProfileSettingsFragment"
            navigation shouldNotContain "data object UserDict"
            navigation shouldNotContain "data object Profile"
            File("$USER_DICT_DIR/UserDictionaryFragment.kt").exists() shouldBe false
            File(PROFILE_FRAGMENT).exists() shouldBe false
        }

        "已删除页面不再保留后台同步的重启接线" {
            val viewModel = File(MAIN_VIEW_MODEL).readText()
            viewModel shouldNotContain "restartBackgroundSyncWork"
            val activity = File(MAIN_ACTIVITY).readText()
            activity shouldNotContain "restartBackgroundSyncWork"
            activity shouldNotContain "BackgroundSyncWork"
        }

        "输入方案页仍保留，IME 的启用方案入口仍指向它" {
            navigation shouldContain "fragment<SchemaListFragment, SchemaList>"
            File(SWITCH_OPTION_WINDOW).readText() shouldContain "AppUtils.launchMainToSchemaList"
            File(ACTION_LISTENER).readText() shouldContain "\"schema\" -> AppUtils.launchMainToSchemaList"
        }
    })
