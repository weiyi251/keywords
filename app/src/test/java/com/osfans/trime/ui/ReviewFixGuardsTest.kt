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

private const val FOOTPRINTS_FRAGMENT = "src/main/java/com/osfans/trime/ui/main/footprints/InputFootprintsFragment.kt"
private const val LEARNING_ACTIVITY = "src/main/java/com/osfans/trime/ui/main/footprints/WordLearningActivity.kt"
private const val SPEECH_SERVICE = "src/main/java/com/osfans/trime/data/speech/SpeechForegroundService.kt"
private const val FOOTPRINTS_LAYOUT = "src/main/res/layout/fragment_input_footprints.xml"
private const val SEGMENT_DRAWABLE = "src/main/res/drawable/keywords_segment_background.xml"

/**
 * 2026-10-13 审查报告（out/review/A-ui-res.md）里 P1/P2/P4 三组的落地守卫。
 * 本项目无 Robolectric，页面行为只能装机看；这里钉的是「修法接线到位」这条最低线，
 * 观感与交互另见 HANDOFF 的截图记录。
 */
class ReviewFixGuardsTest :
    StringSpec({
        "足迹页不可用时把 tab 与搜索框一起收掉" {
            // 报告 P1：原来 early return 只禁用了清空菜单，tab 与搜索框「看得见、点不动」。
            val source = File(FOOTPRINTS_FRAGMENT).readText()
            val guard = Regex("""if \(!InputFootprints\.isAvailable\) \{[\s\S]*?\n        \}""").find(source)
            (guard != null) shouldBe true
            guard!!.value shouldContain "binding.footprintTabs.isVisible = false"
            guard.value shouldContain "binding.searchInput.isVisible = false"
            // 对应的 id 必须真的在布局里，否则 isVisible 编译得过、运行时是另一个 view
            File(FOOTPRINTS_LAYOUT).readText() shouldContain "@+id/footprint_tabs"
        }

        "详情页不按固定索引取 toolbar 与 scroll" {
            // 报告 P1：`root.getChildAt(1) as ScrollView` 一旦有人往 root 里再插一个视图就 CCE。
            val source = File(LEARNING_ACTIVITY).readText()
            source shouldNotContain "root.getChildAt(1) as ScrollView"
            source shouldNotContain "root.getChildAt(0) as Toolbar"
            source shouldContain "private var pageToolbar: Toolbar? = null"
            source shouldContain "private var pageScroll: ScrollView? = null"
            source shouldContain "val scroll = pageScroll ?: return"
            // page() 重建时必须先清空这两个引用，否则上一页的视图会被写脏。
            Regex("""private fun page\(title: Int\)[\s\S]{0,900}?root\.removeAllViews\(\)""")
                .find(source)!!.value shouldContain "pageToolbar = null"
        }

        "详情页不再挂一个空转的 30 秒协程" {
            // 报告 P4：`repeatOnLifecycle { while(true){ delay(30_000); break } }` 是死占位。
            val source = File(LEARNING_ACTIVITY).readText()
            source shouldNotContain "repeatOnLifecycle"
            source shouldNotContain "delay(30_000)"
        }

        "朗读通知用专用图标，不吃日夜语义色" {
            // 报告 P2：状态栏把小图标当剪影绘制，原图标 fillColor 是 keywords_cocoa
            // （夜间近白），深色主题下糊成一块实心。
            val source = File(SPEECH_SERVICE).readText()
            source shouldContain "R.drawable.ic_keywords_volume_notification_24"
            source shouldNotContain "R.drawable.ic_keywords_volume_24"
            // 只判 fillColor 的取值：该文件注释里写明了「不能用 keywords_cocoa」，
            // 拿整份文本做反向断言会被自己的注释绊倒。
            val icon = File("src/main/res/drawable/ic_keywords_volume_notification_24.xml").readText()
            Regex("""android:fillColor="([^"]+)"""").findAll(icon).map { it.groupValues[1] }.toList() shouldBe
                listOf("@android:color/white")
        }

        "分段控件底色走 color 资源，深浅色都跟着切" {
            // 报告 P2：字面量 #DFDFE2 / #E9E9EB 在深色模式下是一条压在暗页底上的亮带。
            val source = File(SEGMENT_DRAWABLE).readText()
            source shouldNotContain "#DFDFE2"
            source shouldNotContain "#E9E9EB"
            source shouldContain "@color/keywords_segment_border"
            source shouldContain "@color/keywords_segment_surface"
        }
    })
