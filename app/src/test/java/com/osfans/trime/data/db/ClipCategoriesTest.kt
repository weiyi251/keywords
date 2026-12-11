/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.db

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

private const val WINDOW = "src/main/java/com/osfans/trime/ime/clipboard/ClipboardWindow.kt"
private const val ADAPTER = "src/main/java/com/osfans/trime/ime/clipboard/ClipboardAdapter.kt"
private const val DAO = "src/main/java/com/osfans/trime/data/db/DatabaseDao.kt"
private const val BOTTOM = "src/main/java/com/osfans/trime/ime/keywords/KeyWordsBottomActions.kt"
private const val FILTER = "src/main/java/com/osfans/trime/ime/clipboard/ClipboardFilterUi.kt"
private const val LAYOUT = "src/main/java/com/osfans/trime/ime/clipboard/ClipboardLayout.kt"
private const val SERVICE = "src/main/java/com/osfans/trime/ime/core/TrimeInputMethodService.kt"
private const val CAPTURE = "src/main/java/com/osfans/trime/ime/core/InlineTextCapture.kt"
private const val LISTENER = "src/main/java/com/osfans/trime/ime/keyboard/CommonKeyboardActionListener.kt"

/**
 * 剪贴板/常用语自定义分类的守护（2026-10-13）。
 * 分类清单的解析与增删改是纯函数，直接测；
 * 窗口/菜单的接线没有 Robolectric，只能用源码不变量钉住。
 */
class ClipCategoriesTest :
    StringSpec({
        "category name is trimmed and capped" {
            normalizeClipCategory("  密码  ") shouldBe "密码"
            normalizeClipCategory("   ").shouldBeNull()
            normalizeClipCategory(null).shouldBeNull()
            normalizeClipCategory("字".repeat(21)).shouldBeNull()
            normalizeClipCategory("字".repeat(20)) shouldBe "字".repeat(20)
        }

        "category name must be single-line" {
            isValidClipCategoryName("网站") shouldBe true
            isValidClipCategoryName("网站\n密码") shouldBe false
        }

        "category list round-trips through the pref string" {
            val raw = "密码\n网站\n密码\n  \n地址"
            parseClipCategories(raw) shouldBe listOf("密码", "网站", "地址")
            joinClipCategories(parseClipCategories(raw)) shouldBe "密码\n网站\n地址"
            parseClipCategories("") shouldBe emptyList()
        }

        "adding rejects duplicates" {
            addClipCategory(listOf("密码"), "网站") shouldBe listOf("密码", "网站")
            addClipCategory(listOf("密码"), "密码").shouldBeNull()
        }

        "renaming keeps position and rejects collisions" {
            renameClipCategory(listOf("密码", "网站", "地址"), "网站", "链接") shouldBe listOf("密码", "链接", "地址")
            renameClipCategory(listOf("密码", "网站"), "网站", "密码").shouldBeNull()
            renameClipCategory(listOf("密码", "网站"), "不存在", "链接").shouldBeNull()
            // 同名改名视为成功（幂等），不动清单
            renameClipCategory(listOf("密码", "网站"), "网站", "网站") shouldBe listOf("密码", "网站")
        }

        "removing an absent category is a no-op signal" {
            removeClipCategory(listOf("密码", "网站"), "网站") shouldBe listOf("密码")
            removeClipCategory(listOf("密码"), "不存在").shouldBeNull()
        }

        "database gains the category column in both shapes" {
            val dao = File(DAO).readText()
            dao shouldContain "suspend fun updateCategory"
            dao shouldContain "suspend fun renameCategory"
            dao shouldContain "suspend fun clearCategory"
            // Room 的 PagingSource 必须走 @Query，筛选在 SQL 里做，:category 传 null 取全部
            dao shouldContain "WHERE :category IS NULL OR category = :category"
        }

        "剪贴板不再按分类筛选，分类只服务常用语（2026-10-15）" {
            val window = File(WINDOW).readText()
            // 剪贴板 tab 取全量；「剪贴板分类」已按用户要求移除，只留常用语分类
            window shouldContain "Pager(PagingConfig(pageSize = 16)) { ClipboardHelper.allBeans() }"
            window shouldContain "Pager(PagingConfig(pageSize = 16)) { CollectionHelper.beansInCategory(collectionCategory) }"
            window shouldNotContain "clipboardCategory"
            // 换筛选后必须 refresh，否则 PagingSource 还是旧的
            window shouldContain "collectionBeansAdapter.refresh()"
            // 筛选条只在常用语 tab 显示
            window shouldContain "filterUi.isVisible = phrasesTab"
            val adapter = File(ADAPTER).readText()
            adapter shouldContain "R.string.keywords_categorize"
            adapter shouldContain "onCategorize(bean.id, null)"
            // 剪贴板 tab 不再有归类入口
            adapter shouldContain "if (enableCategorization) categoryNames() else emptyList()"
        }

        "转到常用语必须先落库再删源条目，且不丢数据（2026-10-15）" {
            val window = File(WINDOW).readText()
            val move = window.substringAfter("private fun moveToPhrases").substringBefore("private fun launchTextSharing")
            // 先确认目标落库（insertOrTouch 会等结果、异常会抛），成功后才删剪贴板那条
            move shouldContain "CollectionHelper.insertOrTouch(text, bean.category)"
            move shouldContain "ClipboardHelper.delete(bean.id)"
            // 不能用 fire-and-forget 的 addNewBean：它返回 Unit、异常只打日志，
            // 先删就会出现「剪贴板没了、常用语也没有」的丢数据窗口
            move shouldNotContain "addNewBean"
            // 失败时只提示，不删源条目
            move shouldContain "R.string.keywords_move_to_phrases_failed"
            window shouldNotContain "clipboardCategory"
        }

        "菜单里剪贴板那条是「转到常用语」，不再是「收藏」" {
            val adapter = File(ADAPTER).readText()
            adapter shouldContain "R.string.keywords_move_to_phrases"
            adapter shouldNotContain "R.string.collect"
        }

        "常用语标签：独立于分类的单值字段，剪贴板不分标签" {
            val bean = File("src/main/java/com/osfans/trime/data/db/DatabaseBean.kt").readText()
            bean shouldContain "val tag: String? = null"
            val dao = File(DAO).readText()
            dao shouldContain "suspend fun updateTag"
            val helper = File("src/main/java/com/osfans/trime/data/db/CollectionHelper.kt").readText()
            helper shouldContain "suspend fun setTag(id: Int, tag: String?)"
            // 标签只给常用语 tab：剪贴板的 enableLabeling 由 enableCategorization 派生（false）
            val adapter = File(ADAPTER).readText()
            adapter shouldContain "open val enableLabeling: Boolean get() = enableCategorization"
            val window = File(WINDOW).readText()
            window shouldContain "override fun onLabel(bean: DatabaseBean)"
            window shouldContain "CollectionHelper.setTag(bean.id"
        }

        "清空旧剪贴板分类只作用于 clipboard.db，不能写进共用迁移" {
            val database = File("src/main/java/com/osfans/trime/data/db/Database.kt").readText()
            // 两个库共用同一个 Database 类：迁移里的 SQL 会连常用语的分类一起清掉
            val migration = database.substringAfter("MIGRATION_5_6").substringBefore("ALL_MIGRATIONS")
            migration shouldNotContain "category=NULL"
            migration shouldContain "ADD COLUMN tag TEXT"
            // 一次性清理走运行时、只打 clipboard.db，并由偏好标记保证只跑一次
            val categories = File("src/main/java/com/osfans/trime/data/db/ClipCategories.kt").readText()
            categories shouldContain "suspend fun clearLegacyClipboardCategoriesOnce()"
            categories shouldContain "ClipboardHelper.clearAllCategories()"
            categories shouldContain "clipboardCategoriesCleared"
        }

        "分类的改名/删除只动常用语库" {
            val categories = File("src/main/java/com/osfans/trime/data/db/ClipCategories.kt").readText()
            val body = categories.substringAfter("object ClipCategories").substringBefore("suspend fun clearLegacyClipboardCategoriesOnce")
            // 剪贴板已没有分类概念，再写它只会把值写进一个用户看不见的列
            body shouldNotContain "ClipboardHelper"
            body shouldContain "CollectionHelper.renameCategory"
            body shouldContain "CollectionHelper.clearCategory"
        }

        "bottom clipboard shortcut reuses the toolbar window" {
            // 用户实测：右下角入口的悬浮弹层半透明、看不清字，且与工具栏入口两套同构代码重复。
            // 现在两个入口共用 ClipboardWindow，弹层只剩输入法选择器。
            val bottom = File(BOTTOM).readText()
            bottom shouldContain "windowManager().attachWindow(ClipboardWindow())"
            bottom shouldNotContain "ClipboardFilterUi("
            bottom shouldNotContain "observeBeansInCategory"
            bottom shouldNotContain "PopupMenu"
            // 输入法选择器仍是弹层
            bottom shouldContain "private fun showInputMethods()"
        }

        "category name dialog captures the keyboard text itself" {
            // 装机实测缺陷：分类名输不进去。输入法服务不了自己窗口里的 EditText
            // （dumpsys input_method 的 mServedView 始终是目标应用的输入框），
            // 键盘敲出的字会落到应用输入框，所以必须由输入法自己接管文本。
            val service = File(SERVICE).readText()
            service shouldContain "internal fun beginInlineTextCapture(capture: InlineTextCapture)"
            service shouldContain "inlineTextCapture?.let { if (it.onCommit(text)) return false }"
            service shouldContain "inlineTextCapture?.let { if (it.onComposing(text)) return }"
            service shouldContain "internal fun deleteInlineText(): Boolean"

            val capture = File(CAPTURE).readText()
            capture shouldContain "internal interface InlineTextCapture"
            capture shouldContain "internal class InlineTextEditor"
            capture shouldContain "offsetByCodePoints(committed.length, -1)"

            val listener = File(LISTENER).readText()
            listener shouldContain "private fun handleInlineTextCapture(action: KeyAction): Boolean"
            listener shouldContain "if (!service.hasInlineTextCapture) return false"
            listener shouldContain "return service.deleteInlineText()"

            // 两个入口的对话框都要接管
            for (path in listOf(WINDOW)) {
                File(path).readText() shouldContain "showCategoryDialog(dialog, capture)"
            }

            // 键盘是对话框的「窗口外」，默认一点就把对话框关掉；关掉后输入法不再接管，
            // 字又落回目标应用。所以允许键盘触摸时还必须禁用 outside-touch 取消。
            service shouldContain "dialog.setCanceledOnTouchOutside(false)"
            service shouldContain "if (keyboardTouchable) {"

            // 真机缺陷：在自家 App 的「试用键盘」里点「+」新建分类，一点键盘整个键盘就收起。
            // 根因是对话框（TYPE_APPLICATION_ATTACHED_DIALOG）拿到焦点后，系统认为当前
            // 焦点窗口不再需要输入法。文本本来就走 InlineTextCapture，不需要焦点，
            // 所以允许键盘触摸时必须同时加 FLAG_NOT_FOCUSABLE。
            service shouldContain "WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or"
            service shouldContain "WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL"
        }

        "renaming the active category follows the new name" {
            // 装机实测缺陷：按分类筛选时改名，筛选值留在旧名 → 列表变空，
            // 之后新建的条目会被写进一个已不存在的分类（DB 里 category 是旧名）。
            for (path in listOf(WINDOW)) {
                val source = File(path).readText()
                source shouldContain "} else if (currentCategory() == name) {"
                source shouldContain "pickCategory(capture.text.trim())"
            }
        }

        "filter bar relayouts after rebuilding chips" {
            // 装机实测缺陷：ClipboardWindow 入口的筛选条一直不可见。探针证明
            // measure 阶段 chip 已测出 103x73，但 layout 后是 0x0 —— 视图是在
            // 一次布局之后才被 attachFilterBar 加进去的，改子视图不会触发重新布局。
            val filter = File(FILTER).readText()
            val refresh = filter.substringAfter("fun refresh(categories: List<String>, selected: String?)")
                .substringBefore("private fun addChip")
            refresh shouldContain "requestLayout()"
            // 不能留下任何调试探针
            filter shouldNotContain "DEBUG"
            filter shouldNotContain "android.util.Log"
            filter shouldNotContain "setBackgroundColor(0x"

            // init 的 centerInParent 把 bottom 锚到父顶部，重设约束时必须一并解掉
            File(LAYOUT).readText() shouldContain "bottomToTop = LayoutParams.UNSET"
        }
    })
