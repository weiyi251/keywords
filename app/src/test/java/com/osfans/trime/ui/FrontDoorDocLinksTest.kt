/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 门面文档（README 与其索引）里指向本地文件和图片的链接。
 * 这些链接一旦失效，GitHub 上只会显示碎图标或 404，构建不会报警，所以在这里钉住。
 */
private val REPO_ROOT = File("..").canonicalFile

private val FRONT_DOORS =
    listOf(
        "README.md",
        "docs/README.md",
        "docs/development/implementation-notes.md",
        "docs/operations/build-environment.md",
    )

private val LOCAL_LINK = Regex("""\]\(([^)\s]+)\)|src="([^"]+)"""")

private fun isExternal(target: String) = target.startsWith("http://") || target.startsWith("https://") ||
    target.startsWith("mailto:") || target.startsWith("#") || target.startsWith("/")

private fun brokenLinks(doc: String): List<String> {
    val source = File(REPO_ROOT, doc)
    if (!source.isFile) return listOf("$doc 不存在")
    val base = source.parentFile
    return LOCAL_LINK
        .findAll(source.readText())
        .map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
        .map { it.substringBefore('#') }
        .filter { it.isNotBlank() && !isExternal(it) }
        .filterNot { File(base, it).isFile || File(base, it).isDirectory }
        .map { "$doc -> $it" }
        .toList()
}

class FrontDoorDocLinksTest :
    StringSpec({
        "门面文档的本地链接都指向真实文件" {
            FRONT_DOORS.flatMap(::brokenLinks).shouldBeEmpty()
        }

        "上游存档的本地链接也已随目录修正" {
            brokenLinks("docs/upstream/README_sc.md").shouldBeEmpty()
        }

        "根目录只有一个门面 README" {
            // 曾同时存在 README.md 与 README_sc.md，后者被写成语言版本，用户顺着「简体中文」点进去会装成上游应用
            File(REPO_ROOT, "README.md").isFile shouldBe true
            REPO_ROOT.listFiles { file -> file.isFile && file.name.startsWith("README") }!!
                .map { it.name }
                .shouldContainExactly("README.md")
        }
    })
