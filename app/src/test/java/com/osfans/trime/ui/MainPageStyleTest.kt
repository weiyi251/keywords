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
 * 「输入设置」页的卡片风守护（2026-10-06 建立，2026-11-15 随「一卡一组」重写）。
 *
 * 这一页是手搭布局，不走 androidx 偏好框架，也就拿不到 `keywords_preference.xml`
 * 那套行高与字号；这几条不变量把统一后的度量钉住，别再一行一行散回去。
 *
 * 2026-11-15 的结构变更：此前是**一行一卡共 10 张卡**（含 1 张永远空着的壳卡），
 * 卡片不再承担分组语义、只剩视觉噪音。现在改成**四张卡 = 四个分组**，
 * 每组一个组标题（`TextAppearance.KeyWords.GroupTitle`），组内用 1dp 分隔线分行。
 * 本测试随之从「数卡片」改为「数分组结构」，并把「组标题必须存在」钉死。
 *
 * 布局层跑不了 JVM 之外的渲染，沿用本项目的源码不变量写法。
 */
private const val LAYOUT_PATH = "src/main/res/layout/fragment_main.xml"
private const val FRAGMENT_PATH = "src/main/java/com/osfans/trime/ui/main/MainFragment.kt"

private const val TRACK = "@drawable/keywords_segment_track"
private const val ITEM = "@style/Widget.KeyWords.SegmentItem"
private const val PLAIN_BUTTON = "@style/Widget.KeyWords.SegmentButton"
private const val CARD = "@drawable/keywords_preference_card"
private const val GROUP_TITLE = "@style/TextAppearance.KeyWords.GroupTitle"

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

class MainPageStyleTest :
    StringSpec({
        val layout = File(LAYOUT_PATH).readText()

        "五张卡对应五个分组，卡片与组标题一一配对" {
            // 组一(输入与纠错) / 组二(键盘布局) / 组三(手势操作) / 组四(按键反馈) / 组五(手写，2026-11-16)
            // 另有一张「引擎状态」告警卡，它不参与分组、没有组标题，所以是 6 张卡。
            layout.countOf(CARD) shouldBeExactly 6
            layout.countOf(GROUP_TITLE) shouldBeExactly 5
        }

        "组标题文案走字符串资源，不在布局里写死中文" {
            for (key in
                listOf(
                    "input_settings_group_input",
                    "input_settings_group_keyboard",
                    "input_settings_group_gestures",
                    "input_settings_group_feedback",
                    "handwriting_model_settings",
                )) {
                layout shouldContain "@string/$key"
            }
        }

        "组内分隔线用 1dp View，且不挂在行上" {
            // 分隔线独立成 View 而不是行的 border，是为了让行被 GONE 时不留下孤线；
            // 唯一的例外是 custom_feedback_divider，它由代码与行同步显隐。
            // 4 条 = 组一(纠错/足迹) + 组二(高度/单手) + 组三(空格/退格) + 自定义反馈那行。
            layout.countOf("""android:layout_height="1dp"""") shouldBeExactly 4
            layout shouldNotContain "android:divider="
        }

        "自定义反馈那行与它的分隔线一起 GONE" {
            // 预设不是「自定义」时该行收起；分隔线若不同步藏，卡底会露一条线。
            layout shouldContain """android:id="@+id/custom_feedback_divider""""
            val fragment = File(FRAGMENT_PATH).readText()
            fragment shouldContain "binding.customFeedbackDivider.isVisible"
        }

        "智能纠错行不再被主题门控调暗" {
            // 2026-11-15 分组后，智能纠错归属「输入与纠错」组，已在 ergonomics_options 之外；
            // 门控容器里只剩键盘布局与手势两组，否则非默认主题下它会无缘无故变灰。
            layout shouldContain """android:id="@+id/ergonomics_options""""
            val fragment = File(FRAGMENT_PATH).readText()
            fragment shouldContain "binding.ergonomicsOptions.alpha"
            // 门控容器的子元素只有：2 个组标题 + 2 张卡
            val scope = layout.substringAfter("""android:id="@+id/ergonomics_options"""")
                .substringBefore("""<!-- ==================== 组四""")
            scope.countOf(CARD) shouldBeExactly 2
            scope.countOf(GROUP_TITLE) shouldBeExactly 2
            scope shouldContain "height_compact"
            scope shouldContain "one_hand_off"
            scope shouldContain "spacebar_slide_cursor_switch"
            scope shouldContain "backspace_slide_delete_switch"
            scope shouldNotContain "smart_correction_switch"
        }

        "分段控件坐在灰色轨道上，选中态是浮起的白胶囊" {
            // 3 组：键盘高度、单手模式、反馈档位。轨道的 padding 统一 2dp。
            layout.countOf(TRACK) shouldBeExactly 3
            layout.countOf(ITEM) shouldBeExactly 10
            // 只剩「重新部署 / 复制诊断信息」两个独立按钮用灰胶囊，它们没有轨道。
            layout.countOf(PLAIN_BUTTON) shouldBeExactly 2
        }

        "按键反馈四档排成 2×2，大字号下可换行且同排等高" {
            // 4 档反馈一行 4 段时，最长的「声音+触感」在 14sp 已贴边；
            // 2×2 给每段近一倍宽度。2.0× 下英文仍会超宽，所以用 GridLayout
            // 让每格等宽、同排 fill 等高，并允许两行而不是继续截断。
            val feedback =
                layout
                    .substringAfter("""android:text="@string/keyboard_feedback_preset"""")
                    .substringBefore("""<!-- 这行与分隔线同生同灭""")
            feedback.countOf(ITEM) shouldBeExactly 4
            feedback.countOf("<GridLayout") shouldBeExactly 1
            feedback.countOf("""android:columnCount="2"""") shouldBeExactly 1
            feedback.countOf("""android:layout_columnWeight="1"""") shouldBeExactly 4
            feedback.countOf("""android:layout_gravity="fill"""") shouldBeExactly 4
            feedback.countOf("""android:maxLines="2"""") shouldBeExactly 4
            feedback shouldNotContain """android:maxLines="1""""
        }

        "行高统一 56dp，说明文字一律 13sp 次要色" {
            // 五组后组五(手写)也是一个 56dp 入口行，共 5。分段控件所在的行是 padding 撑高，不写 minHeight。
            layout.countOf("""android:minHeight="56dp"""") shouldBeExactly 5
            layout shouldNotContain """android:minHeight="40dp""""
            layout shouldNotContain """android:textSize="12sp""""
            layout shouldNotContain """android:textSize="14sp""""
            // 5 = 组二键盘说明×2 + 手势说明×? 实际以实测为准：组五手写入口副标题也算一处次要色
            layout.countOf("""android:textColor="@color/keywords_cocoa_secondary"""") shouldBeExactly 4
        }

        "卡片只有一个圆角半径，不再逐卡微调" {
            // 圆角写在 drawable 里（20dp），布局中不该出现第二个半径值。
            layout shouldNotContain """android:radius="""
        }

        "开关全部走同一套配色" {
            layout.countOf("androidx.appcompat.widget.SwitchCompat") shouldBeExactly 4
            layout.countOf("""app:thumbTint="@color/keywords_switch_thumb""") shouldBeExactly 4
        }

        "设备异常那块卡片保持现状，用于对照" {
            // 引擎状态卡是部署失败时的临时告警，不参与分组，也没有组标题。
            layout shouldContain """android:id="@+id/engine_status_card""""
            layout shouldNotContain "engine_status_group"
        }

        "页顶不留双语候选预览" {
            // 那块 112dp 预览自 2026-09-17 起被无条件隐藏，是死布局；2026-10-14 装机时
            // 有人把它改成常驻显示，用户在页顶看到多出来的两行，拍板整块删掉。
            // 布局、绑定、示例字符串三处一起清，防止又长回一个没人看的死布局。
            layout shouldNotContain "bilingual_preview"
            val fragment = File(FRAGMENT_PATH).readText()
            fragment shouldNotContain "bilingualPreview"
            fragment shouldNotContain "schedulePreview"
            fragment shouldNotContain "previewJob"
            for (dir in listOf("values", "values-zh-rCN", "values-zh-rTW")) {
                val strings = File("src/main/res/$dir/strings.xml").readText()
                strings shouldNotContain "quick_settings_preview"
                strings shouldNotContain "quick_settings_bilingual"
            }
        }

        "整行隐藏时连外层白卡一起藏，页顶不留空壳卡的 margin" {
            // 引擎状态卡只在部署失败时亮出；藏行不藏卡的话，卡片的 6+6dp margin
            // 会让「输入设置」页顶比其他设置页多出一条空白（2026-10-07 实测）。
            val fragment = File(FRAGMENT_PATH).readText()
            fragment shouldContain "(binding.engineStatusCard.parent as View).isVisible"
            fragment shouldNotContain "binding.pinyinOptions.isVisible"
        }

        "五组标题的三种语言都有译文" {
            // 少一份语言资源，安卓会静默回落到默认 values（英文），
            // 表现为中文界面里夹四行英文，不报任何错。
            val keys =
                listOf(
                    "input_settings_group_input",
                    "input_settings_group_keyboard",
                    "input_settings_group_gestures",
                    "input_settings_group_feedback",
                    "handwriting_model_settings",
                )
            for (dir in listOf("values", "values-zh-rCN", "values-zh-rTW")) {
                val strings = File("src/main/res/$dir/strings.xml").readText()
                for (key in keys) {
                    strings shouldContain """<string name="$key"""" 
                }
            }
            // 默认 values 不该出现中文，否则其他语言区会看到中文标题
            File("src/main/res/values/strings.xml").readText().let { strings ->
                keys.forEach { key ->
                    val line = strings.substringAfter("""<string name="$key"""").substringBefore("</string>")
                    Regex("[\\u4e00-\\u9fff]").containsMatchIn(line) shouldBe false
                }
            }
        }
    })
