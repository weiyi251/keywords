/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 「翻译与发音」页的卡片风守护（2026-10-06）：这一页是手搭布局，不走
 * `keywords_preference.xml`，所以设置页那次统一没顺手带上它。
 * 布局层 JVM 单测跑不起来，沿用本项目的源码不变量写法。
 */
private const val LAYOUT_PATH = "src/main/res/layout/fragment_cloud_translation_settings.xml"
private const val FRAGMENT_PATH = "src/main/java/com/osfans/trime/ui/main/CloudTranslationSettingsFragment.kt"
private const val STORE_PATH = "src/main/java/com/osfans/trime/data/translation/CloudTranslation.kt"

private val FIRST_ID = Regex("""android:id="@\+id/(\w+)"""")

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

class TranslationPageStyleTest :
    StringSpec({
        val layout = File(LAYOUT_PATH).readText()

        "整行走设置页同款白卡" {
            layout shouldContain "@drawable/keywords_preference_card"
            layout shouldContain "@color/keywords_page_background"
        }

        "候选词来源容器仍是容器的第一个子视图" {
            // TranslationSourceSettingsTest 断言它的 indexOfChild == 0；
            // 在它前面插一个节标题 TextView 就会让那条设备测试红掉。
            FIRST_ID.find(layout)!!.groupValues[1] shouldContain "candidate_source_section"
        }

        "三档来源坐在灰色轨道上" {
            // 与「输入设置」页的分段控件同款，选中档才是浮起的白胶囊。
            layout shouldContain "@drawable/keywords_segment_track"
            // 来源三档 + 服务商四档 + 迁入的译词词典两档 + 译词模式三档
            layout.countOf("@style/Widget.KeyWords.SegmentItem") shouldBeExactly 12
        }

        "服务商卡排在来源三档之后" {
            // candidate_source_section 必须是第一个带 id 的视图，两条测试都认这一点；
            // 服务商卡加在它前面就会让设备测试 TranslationSourceSettingsTest 红掉。
            val ids = FIRST_ID.findAll(layout).map { it.groupValues[1] }.toList()
            ids.first() shouldBe "candidate_source_section"
            (ids.indexOf("provider_section") > ids.indexOf("candidate_source_hybrid")) shouldBe true
        }

        "四家服务商各有一个密钥输入格，格子里是圆角输入框底" {
            listOf("credential_endpoint_input", "credential_identifier_input", "credential_secret_input")
                .forEach { id -> layout shouldContain "@+id/$id" }
            layout.countOf("@drawable/keywords_search_background") shouldBeExactly 4
            layout shouldContain "@string/cloud_translation_provider_save"
            layout shouldContain "@string/cloud_translation_provider_clear"
        }

        "已存密钥不回显明文，留空沿用旧密钥" {
            val fragment = File(FRAGMENT_PATH).readText()
            // 回显明文是安全项：屏幕截图/录屏会带着密钥
            fragment shouldNotContain "credentialSecretInput.setText(form.secret)"
            fragment shouldContain "config.hasSecret(editing)"
            fragment shouldContain "cloud_translation_secret_saved_hint"
            val store = File(STORE_PATH).readText()
            store shouldContain "fun hasSecret(type: CloudTranslationProviderType)"
            store shouldContain "ifEmpty { storedSecret(type) }"
            layout shouldContain "textPassword"
        }
    })
