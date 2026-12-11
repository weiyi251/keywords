// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import org.gradle.testfixtures.ProjectBuilder

/**
 * 守住 runCmd 的兜底语义。
 *
 * 这个测试存在的意义：Gradle 的 ExecOutput.result 在子进程非零退出时**直接抛异常**，
 * 不会把 exitValue != 0 返回给调用方，所以 `if (exitValue == 0) … else default`
 * 里的 default 是死代码。仓库清掉 fork 链接后 git 身份与 origin remote 都不存在，
 * `git config user.name` / `git remote get-url origin` 双双非零退出，构建因此在
 * 配置阶段就失败（app/build.gradle.kts:153 的 buildConfigField）。
 */
class ProjectExtensionsTest :
    StringSpec({
        val project = ProjectBuilder.builder().build()

        "runCmd returns trimmed stdout when the command succeeds" {
            project.runCmd("git --version").startsWith("git version") shouldBe true
        }

        "runCmd falls back to the default when the command exits non-zero" {
            // 在一个非 git 目录里问一个不存在的 remote：退出码非零，必须回落到默认值。
            project.runCmd("git remote get-url definitely-not-a-remote", "fallback") shouldBe "fallback"
        }

        "runCmd falls back to the default when the command cannot be started" {
            project.runCmd("definitely-not-a-real-binary-xyz", "fallback") shouldBe "fallback"
        }
    })
