/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keywords.association

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 联想功能的几个「易退回去」的优化点，用源码字面量守住。
 *
 * 这些行为都跨线程/跨视图，单测里没有设备跑不出真实竞态，所以和 `EnglishGlossPolicyTest`
 * 一样做字面量守卫：谁把写法改回去，这里先红。
 */
class AssociationOptimizationGuardTest :
    StringSpec({
        "联想刷新会取消上一次查询，连打不会显示过期上下文" {
            val source = sourceOf("ime/bar/InputBarDelegate.kt")
            val start = source.indexOf("private fun refreshAssociationSuggestions")
            val end = source.indexOf("internal fun onAssociationCandidatePicked")
            (start >= 0 && end > start) shouldBe true
            val body = source.substring(start, end)
            body.contains("associationRefreshJob?.cancel()") shouldBe true
            body.contains("associationRefreshJob =") shouldBe true
        }

        "联想建议只由候选栏持有，InputBarDelegate 不再另存一份" {
            val source = sourceOf("ime/bar/InputBarDelegate.kt")
            // 两处各存一份列表正是「栏空了/串了」的来源，写法改回去这里就红。
            source.contains("private var associationSuggestions") shouldBe false
            source.contains("candidate.hasAssociationCandidates()") shouldBe true
        }

        "联想数据库在 IO 线程打开，不在 Application.onCreate 主线程阻塞" {
            val source = sourceOf("ime/keywords/association/AssociationStore.kt")
            val start = source.indexOf("fun init(context: Context)")
            (start >= 0) shouldBe true
            val body = source.substring(start)
            val launchIndex = body.indexOf("launch {")
            val openIndex = body.indexOf("openHelper.writableDatabase")
            // `openHelper.writableDatabase` 必须在 `launch {` 之后（异步），否则又是主线程读盘。
            (launchIndex >= 0 && openIndex > launchIndex) shouldBe true
            source.contains("private var initialized") shouldBe true
        }
    })

/** 读取同仓库源码，兼容 `:app` 测试工作目录是仓库根或 `app/` 两种情况。 */
private fun sourceOf(relative: String): String {
    val candidates =
        listOf(
            "src/main/java/com/osfans/trime/$relative",
            "app/src/main/java/com/osfans/trime/$relative",
        )
    val file = candidates.map { File(it) }.firstOrNull { it.isFile }
    requireNotNull(file) { "找不到源码文件 $relative（工作目录 ${File(".").absolutePath}）" }
    return file.readText()
}
