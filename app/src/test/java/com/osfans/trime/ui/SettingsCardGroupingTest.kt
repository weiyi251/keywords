/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 所有设置页统一「一卡一组」的守卫（2026-11-15 第二轮）。
 *
 * 上一轮只改了手搭的输入设置页（`fragment_main.xml` 里 10 张卡合成 4 组），
 * 用户随即指出「其他的设置页面没有修改」。原因在于设置页有**两套互不相干的实现**：
 *   · 手搭布局（`fragment_main.xml` / `fragment_cloud_translation_settings.xml`）—— 直接写 View
 *   · androidx 偏好框架（主题、关于、高级、常规、键盘、剪贴板、手写、候选窗口…）—— 一行一个 item
 *
 * 本轮把偏好框架这套也画成卡片组：`PaddingPreferenceFragment` 按「相邻两行之间有没有
 * PreferenceCategory 标题」判断同组，组首行上圆、组末行下圆、组内行距 0、组间 14dp，
 * 组内用 ItemDecoration 画 1dp 分隔线。这样两套实现的视觉才真正一致。
 *
 * 本项目没有 Robolectric，沿用源码不变量写法。相对路径基准是 app 模块。
 */
private const val PADDING_FRAGMENT =
    "src/main/java/com/osfans/trime/ui/common/PaddingPreferenceFragment.kt"
private const val PREF_ROW_LAYOUT = "src/main/res/layout/keywords_preference.xml"
private const val PREF_ROW_DRAWABLE = "src/main/res/drawable/keywords_preference_row_divider.xml"
private const val PREF_CATEGORY_LAYOUT = "src/main/res/layout/keywords_preference_category.xml"
private const val TRANSLATION_LAYOUT = "src/main/res/layout/fragment_cloud_translation_settings.xml"

private fun String.countOf(needle: String): Int = Regex(Regex.escape(needle)).findAll(this).count()

class SettingsCardGroupingTest :
    StringSpec({
        val fragment = File(PADDING_FRAGMENT).readText()
        val rowLayout = File(PREF_ROW_LAYOUT).readText()

        "偏好框架的分组按「相邻行之间有没有 Category」判断" {
            // 这是唯一的判据。换成「比较 preference.key 前缀」「按 provider 分组」之类
            // 都会在某个页面上出错（同一个 provider 可以声明多个组）。
            fragment shouldContain "private fun isGroupStart("
            fragment shouldContain "private fun isGroupEnd("
            fragment shouldContain "it !is PreferenceCategory"
        }

        "组的四种圆角都覆盖到：只有一行 / 首行 / 末行 / 中间行" {
            // 少任何一个分支都会出现「组首行下面也是圆的」这种断口。
            fragment shouldContain "first && last -> cornerRadius = radius"
            fragment shouldContain "first -> cornerRadii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)"
            fragment shouldContain "last -> cornerRadii = floatArrayOf(0f, 0f, 0f, 0f, radius, radius, radius, radius)"
            fragment shouldContain "else -> cornerRadius = 0f"
        }

        "组内行距 0，组间留 gap，且间距不叠加" {
            // 2026-11-15 修正：此前上下各给 gap，首页每行都独立成卡时叠成两倍
            // （实测 28.2dp，用户反馈「间距太大」）。现在间距**只由 topMargin 一处提供**。
            fragment shouldContain "params.topMargin = if (position == 0) 0 else gap"
            fragment shouldContain "if (first && (previous == null || previous is PreferenceCategory)) gap else 0"
            // bottomMargin 恒为 0：底部留白交给列表 padding，不在这里叠加
            fragment shouldContain "params.bottomMargin = 0"
            Regex("""params\.bottomMargin = if \(last\) gap else 0""").containsMatchIn(fragment) shouldBe false
        }

        "分组标题保留左右缩进，只清纵向间距" {
            // 2026-11-15 装机踩到：早先把 marginStart 一起清零，标题直接贴到屏幕最左边。
            fragment shouldContain "it.topMargin = 0"
            fragment shouldContain "it.bottomMargin = 0"
            Regex("""it\.marginStart = 0""").containsMatchIn(fragment) shouldBe false
        }

        "分隔线用 ItemDecoration 画，不往行里塞子 View" {
            // androidx.preference 靠 android.R.id.* 找 title/summary/widget_frame，
            // 往行布局里多塞一个子 View 会打乱它的查找。
            fragment shouldContain "GroupedCardDecoration : RecyclerView.ItemDecoration"
            fragment shouldContain "override fun onDrawOver("
            rowLayout shouldNotContain "preference_row_divider"
        }

        "行布局不再自带卡片背景与行间距（改由代码按位置设置）" {
            // XML 里表达不了「这一行是组首/组中/组末」，写在 XML 里必然错一种。
            rowLayout shouldNotContain "@drawable/keywords_preference_card"
            rowLayout shouldNotContain """android:layout_marginTop="6dp""""
            rowLayout shouldNotContain """android:layout_marginStart="16dp""""
            // 但内边距与最小高度要留在 XML 里。
            // 2026-12-11 苹果极简：摘要改为与标题同一行，行高 56 → 52dp（手搭页仍是 56dp）。
            rowLayout shouldContain """android:minHeight="52dp""""
            rowLayout shouldContain """android:paddingStart="16dp""""
        }

        "偏好行收紧到 52dp，不再是 68dp" {
            // 两套实现行高不同（68 vs 40）正是「来回切换时密度感断掉」的原因。
            // 手搭页保留 56dp；偏好页改单行后 52dp，差 4dp 肉眼无感。
            rowLayout shouldNotContain """android:minHeight="68dp""""
            val mainLayout = File("src/main/res/layout/fragment_main.xml").readText()
            mainLayout shouldContain """android:minHeight="56dp""""
        }

        "行首图标从 42dp 底座缩到 28dp，不再有独立底座" {
            // 68dp 行高的一半是给 42dp 图标底座的；行高压到 56dp 后底座显得过大。
            rowLayout shouldContain """android:layout_width="28dp""""
            rowLayout shouldNotContain "@drawable/keywords_preference_icon_chip"
        }

        "组标题缩进 = 行侧边距 + 行内 padding，与正文左边界对齐" {
            // 36dp = 20（行侧边距）+ 16（行内 padding）。差几 dp 在密集的组标题上看得出来。
            val category = File(PREF_CATEGORY_LAYOUT).readText()
            category shouldContain """android:layout_marginStart="36dp""""
        }

        "分隔线资源存在且颜色取既有的 keywords_divider" {
            val divider = File(PREF_ROW_DRAWABLE).readText()
            divider shouldContain "@color/keywords_divider"
        }

        "组标题一律在卡片外部、且度量与输入设置页一致" {
            // 2026-11-15 用户反馈「翻译与发音界面组标题放到了卡片中，与其他页面不一致」。
            // 病灶：这页三个组标题原本写在每张卡的第一个子视图位置（卡片 padding 内），
            // 而高级设置、隐私与数据、输入设置这些页都是「标题在卡外上方」。
            //
            // 判据直接看源码顺序：每个 GroupTitle 的 TextView 都必须出现在
            // 某个带 keywords_preference_card 背景的容器**之前**。
            val layout = File(TRANSLATION_LAYOUT).readText()
            val cardStarts =
                Regex("""<LinearLayout[^>]*?android:background="@drawable/keywords_preference_card"""")
                    .findAll(layout).map { it.range.first }.toList()
            cardStarts.size shouldBeGreaterThan 2
            val titleStarts =
                Regex("""<TextView[^>]*?@style/TextAppearance\.KeyWords\.GroupTitle""", RegexOption.DOT_MATCHES_ALL)
                    .findAll(layout).map { it.range.first }.toList()
            titleStarts.size shouldBe 3
            // 每个标题后面都跟着一张卡，说明它在卡外（若在卡内，标题之后到卡结尾之间
            // 不会再有新的卡片起始）
            for (title in titleStarts) {
                val nextCard = cardStarts.firstOrNull { it > title }
                (nextCard != null) shouldBe true
                // 标题与下一张卡之间不能夹着别的标题（那样说明顺序错了）
                val otherTitlesBetween = titleStarts.count { it > title && it < nextCard!! }
                (otherTitlesBetween) shouldBe 0
            }
        }

        "三个组标题的度量与输入设置页一致：16dp 缩进、20dp 上边距、8dp 下边距" {
            val layout = File(TRANSLATION_LAYOUT).readText()
            // 与 fragment_main.xml 的组标题完全同源，避免两页各漂一个值
            layout.countOf("""android:layout_marginTop="20dp"""") shouldBeExactly 3
            layout.countOf("""android:layout_marginBottom="8dp"""") shouldBeExactly 3
            // 卡内不再有组标题样式的 TextView 带 padding（那是卡片内的写法）
            layout shouldNotContain """android:textAppearance="@style/TextAppearance.KeyWords.GroupTitle\" />
            <TextView"""
        }
    })