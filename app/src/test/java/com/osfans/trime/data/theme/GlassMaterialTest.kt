/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.theme

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * 液态玻璃的强度换算：设置页那四根滑杆给的百分比，最终就是靠这两个函数变成像素上的alpha。
 *
 * 只测纯算术。[GlassMaterial.decorate] 与 [GlassMaterial.cornerPx] 要读
 * `appContext.resources.displayMetrics`，在 JVM 单测里一碰就炸；分层到底画没画出来，
 * 靠真机截图验（AGENTS.md 的验证路径 A），不靠这里假装验过。
 */
class GlassMaterialTest :
    StringSpec({
        "百分比换成 alpha 字节：0 档透明，100 档全实" {
            GlassMaterial.alphaOf(0) shouldBe 0
            GlassMaterial.alphaOf(100) shouldBe 255
            // 默认档位就是滑杆初始值，读错一位用户看到的玻璃厚薄差一截
            GlassMaterial.alphaOf(30) shouldBe 76
            GlassMaterial.alphaOf(50) shouldBe 127
            GlassMaterial.alphaOf(22) shouldBe 56
            // 整数除法向下取整：1 档只剩 2，本来就该是「几乎看不见」
            GlassMaterial.alphaOf(1) shouldBe 2
        }

        "越界夹在 0-100：旧偏好或脏值不该算出负 alpha，也不算出溢出的色值" {
            GlassMaterial.alphaOf(-10) shouldBe 0
            GlassMaterial.alphaOf(101) shouldBe 255
            GlassMaterial.alphaOf(9999) shouldBe 255
            GlassMaterial.whiteAt(-1) shouldBe 0x00FFFFFF
            // 255 shl 24 在 Int 里是负数，写测试的人先想清楚这一点才不会误判成算错
            GlassMaterial.whiteAt(100) shouldBe 0xFFFFFFFF.toInt()
        }

        "高光与描边共用同一支白，只有 alpha 在动" {
            val color = GlassMaterial.whiteAt(30)
            // alpha 字节就是换算结果，RGB 三位恒为全白：浅色调靠白提亮，深色调靠白做玻璃边缘
            (color ushr 24) shouldBe 76
            (color and 0x00FFFFFF) shouldBe 0x00FFFFFF
            // 0 档等于「这一层不画」：整色必须全透明，否则会在面板上留一道洗不掉的白膜
            (GlassMaterial.whiteAt(0) and 0xFF000000.toInt()) shouldBe 0
            GlassMaterial.whiteAt(0) shouldBe 0x00FFFFFF
        }

        "功能键的玻璃薄一档：缩的是百分比，不是换成 alpha 再乘一次" {
            // 0.72 是键帽给功能键（Shift/退格/回车）用的厚度系数
            GlassMaterial.scalePercent(30, 0.72f) shouldBe 22
            GlassMaterial.scalePercent(22, 0.72f) shouldBe 16
            GlassMaterial.scalePercent(100, 0.72f) shouldBe 72
            // 满档不动数值，零档真的归零：归到 0 才算「这一层不画」
            GlassMaterial.scalePercent(37, 1f) shouldBe 37
            GlassMaterial.scalePercent(37, 0f) shouldBe 0
            // 脏偏好给到区间外也要夹回来，不能算出 200% 的白
            GlassMaterial.scalePercent(9999, 1f) shouldBe 100
            GlassMaterial.scalePercent(-5, 0.72f) shouldBe 0
        }
    })
