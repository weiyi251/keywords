/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.footprints

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 三本内置词书「该不该落库」的判据。
 *
 * 2026-10-10 回归：守卫从 bool 换成比 generation，而偏好默认值取了 0，
 * 恰好等于 `learningGeneration` 的初值 0，于是全新安装永远判定为「已经播过」，
 * 三本词书一次都没入库过。下面第一条就是这个坑的复现。
 */
class WordbookSeedPolicyTest :
    StringSpec({
        "从没播过就必须播：哨兵值撞上 generation 初值 0 是这次事故的根因" {
            shouldSeedBuiltinWordbooks(BUILTIN_WORDBOOKS_NEVER_SEEDED, 0L) shouldBe true
            // 哨兵值一旦等于 0，上面那条就会翻转成"不播"，三本词书再次永不入库
            (BUILTIN_WORDBOOKS_NEVER_SEEDED == 0L) shouldBe false
        }

        "当前代次播过就不再自动播：用户删掉的三本不复活" {
            shouldSeedBuiltinWordbooks(0L, 0L) shouldBe false
            shouldSeedBuiltinWordbooks(7L, 7L) shouldBe false
        }

        "换了代次要补播：恢复备份带来的是另一套库" {
            shouldSeedBuiltinWordbooks(0L, 1L) shouldBe true
            shouldSeedBuiltinWordbooks(1L, 0L) shouldBe true
            shouldSeedBuiltinWordbooks(BUILTIN_WORDBOOKS_NEVER_SEEDED, 1L) shouldBe true
        }
    })
