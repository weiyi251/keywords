/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.update

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import java.io.File

/**
 * 应用内更新的硬约束。
 *
 * 1. 预览版是 prerelease，GitHub 的 `/releases/latest` 会返回 404，必须按固定 tag 取。
 * 2. 2026-12-17：优先用 browser_download_url 直链下载；api.github.com 资产接口
 *    （Accept: octet-stream）保留为备用地址。
 * 3. 下载完必须用 release 给的 sha256 校验，失败就删文件。
 */
class UpdateCheckerGuardTest :
    StringSpec({
        val source = File("src/main/java/com/osfans/trime/data/update/UpdateChecker.kt").readText()

        "预览版不能走 /releases/latest" {
            source shouldNotContain "releases/latest"
            source shouldContain "releases/tags/v0.1.0-preview"
        }

        "优先直链下载并保留 API 资产接口作回退" {
            source shouldContain "browser_download_url"
            source shouldContain "fallbackUrl"
            source shouldContain "releases/assets/"
            source shouldContain "application/octet-stream"
        }

        "下载后必须校验 sha256" {
            source shouldContain "sha256(target)"
            source shouldContain "下载校验失败"
        }
    })
