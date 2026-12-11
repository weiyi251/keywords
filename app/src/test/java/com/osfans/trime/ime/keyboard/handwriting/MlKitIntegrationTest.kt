/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * ML Kit 主引擎接入的纯逻辑守卫：候选合并顺序与停顿提交常量。
 * （MlKitRecognizer 依赖 ML Kit 运行时，JVM 单测不触碰；它的行为由真机验证。）
 */
class MlKitIntegrationTest :
    StringSpec({
        "mergeWithMlKit：ML Kit 排前，离线结果按名次接后，去重，limit 截断" {
            val merged =
                HandwritingWindow.mergeWithMlKit(
                    mlKit = listOf("写", "泻"),
                    offline = listOf("写", "冯", "污"),
                    limit = 4,
                )
            merged shouldBe listOf("写", "泻", "冯", "污")
        }

        "mergeWithMlKit：ML Kit 空时（未下载/失败）纯离线兜底" {
            val merged =
                HandwritingWindow.mergeWithMlKit(
                    mlKit = emptyList(),
                    offline = listOf("十", "人"),
                    limit = 20,
                )
            merged shouldBe listOf("十", "人")
        }

        "mergeWithMlKit：limit 截断保序" {
            val merged =
                HandwritingWindow.mergeWithMlKit(
                    mlKit = listOf("一", "二"),
                    offline = listOf("三", "四"),
                    limit = 3,
                )
            merged shouldBe listOf("一", "二", "三")
        }

        "两阶段时序常量：预识别 200ms 出候选，静默窗按档位取（2026-10-27 二次修正）" {
            // 旧实现是单个 800ms 定时器，抬笔后要干等满 800ms 才**开始**识别，
            // 用户反馈就是「候选出来延迟有点高，卡卡的」。
            HandwritingWindow.PREVIEW_DELAY_MS shouldBe 200L
            // 350ms 那版被用户否掉：「没写完，就停顿一点就上屏了」——
            // 它比一个字内部两笔之间的自然停顿还短。
            HandwritingWindow.COMMIT_SETTLE_MS shouldBe 800L
            HandwritingWindow.FAST_COMMIT_SETTLE_MS shouldBe 500L
        }

        "离线补位门槛：ML Kit 够用时不再跑 zinnia / HanziLookup" {
            // 旧实现每次识别都把三个引擎全跑一遍，是「卡」的直接来源。
            HandwritingWindow.OFFLINE_FALLBACK_BELOW shouldBe 6
        }
    })
