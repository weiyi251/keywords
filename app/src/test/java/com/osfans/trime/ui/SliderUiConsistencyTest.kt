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

/**
 * 所有滑动调节_ui_一致（2026-11-16 用户要求）。
 *
 * 项目里此前有三套滑杆外观：自定义主题的页内 SliderRow、偏好弹窗的
 * DialogSeekBarPreference（系统默认样式）、云翻译页两根 AppCompatSeekBar
 * （brand 色 tint）。三种颜色、三种拇指大小摆在不同设置页里，观感不一致。
 * 统一到同一套 drawable（keywords_slider_track / keywords_slider_thumb）与 32dp 高度。
 *
 * 这类「外观不一致」不会报错、不崩溃，只有把所有设置页并排看才发现，
 * 所以按源码字面量守住，防某页又换回 tint 或系统默认。
 */
private val SLIDER_ROW_LAYOUT = File("src/main/res/layout/keywords_preference_slider.xml")
private val CLOUD_LAYOUT = File("src/main/res/layout/fragment_cloud_translation_settings.xml")
private val DIALOG_PREF = File("src/main/java/com/osfans/trime/ui/main/settings/DialogSeekBarPreference.kt")

class SliderUiConsistencyTest :
    StringSpec({

        "页内滑杆是基准：用统一 drawable 与 32dp 高度" {
            val source = SLIDER_ROW_LAYOUT.readText()
            source shouldContain "@drawable/keywords_slider_track"
            source shouldContain "@drawable/keywords_slider_thumb"
            source shouldContain """android:layout_height="32dp""""
        }

        "云翻译两根滑杆同款：drawable 一致、高度一致、不再用 brand tint" {
            val source = CLOUD_LAYOUT.readText()
            val trackCount = Regex(Regex.escape("@drawable/keywords_slider_track")).findAll(source).count()
            val thumbCount = Regex(Regex.escape("@drawable/keywords_slider_thumb")).findAll(source).count()
            (trackCount >= 2) shouldBe true
            (thumbCount >= 2) shouldBe true
            source shouldNotContain "android:progressTint="
            source shouldNotContain "android:thumbTint="
        }

        "弹窗滑杆同款：代码里设了统一 drawable 与 32dp" {
            val source = DIALOG_PREF.readText()
            source shouldContain "R.drawable.keywords_slider_track"
            source shouldContain "R.drawable.keywords_slider_thumb"
            source shouldContain "dp(32)"
        }

        "统一 drawable 本身深浅色都走 @color 引用，不写死色值" {
            val track = File("src/main/res/drawable/keywords_slider_track.xml").readText()
            val thumb = File("src/main/res/drawable/keywords_slider_thumb.xml").readText()
            (track.contains("@color/") && !track.contains("#")) shouldBe true
            (thumb.contains("@color/") && !thumb.contains("#")) shouldBe true
        }
    })
