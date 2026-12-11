/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

/**
 * DP 对齐的核心行为，用手工小词库精确验证（不依赖真数据）：
 * 跳过罚分是连笔容错的根基——少写/多写的子笔画按长度付罚分即可，不必整字匹配失败。
 * 方向编码：0=右、192=下（见 [HanziInputAnalyzer] 的 atan2 约定）。
 */
class HanziLookupMatcherTest :
    StringSpec({
        fun analyzed(vararg strokes: List<HanziInputAnalyzer.SubStroke>): HanziInputAnalyzer.AnalyzedCharacter = HanziInputAnalyzer.AnalyzedCharacter(strokes.toList(), strokes.sumOf { it.size })

        // 小词库：二字 = 两条向右长子笔画（上/下位置）；十字 = 右 + 下（都居中）
        val matcher =
            HanziLookupMatcher(
                listOf(
                    HanziLookupMatcher.RepoChar("二", 2, 2, 0),
                    HanziLookupMatcher.RepoChar("十", 2, 2, 6),
                ),
                intArrayOf(
                    0, 200, 0x72, // 二：右，中心 (7,2)
                    0, 200, 0x7C, // 二：右，中心 (7,12)
                    0, 200, 0x77, // 十：右，中心 (7,7)
                    192, 200, 0x77, // 十：下，中心 (7,7)
                ),
                looseness = 0.35,
            )

        "工整「二」排第一" {
            val matches =
                matcher.match(
                    analyzed(
                        listOf(HanziInputAnalyzer.SubStroke(0, 200, 7, 2)),
                        listOf(HanziInputAnalyzer.SubStroke(0, 200, 7, 12)),
                    ),
                    10,
                )
            matches.first().char shouldBe "二"
        }

        "工整「十」排第一" {
            val matches =
                matcher.match(
                    analyzed(
                        listOf(HanziInputAnalyzer.SubStroke(0, 200, 7, 7)),
                        listOf(HanziInputAnalyzer.SubStroke(192, 200, 7, 7)),
                    ),
                    10,
                )
            matches.first().char shouldBe "十"
        }

        "连笔一笔写的「二」（中间多一小段连接）仍排第一" {
            // 输入 3 条子笔画：右、短下（连接段）、右——DP 跳过中间短段对上「二」
            val matches =
                matcher.match(
                    analyzed(
                        listOf(
                            HanziInputAnalyzer.SubStroke(0, 200, 7, 2),
                            HanziInputAnalyzer.SubStroke(192, 40, 7, 7),
                            HanziInputAnalyzer.SubStroke(0, 200, 7, 12),
                        ),
                    ),
                    10,
                )
            matches.first().char shouldBe "二"
        }

        "空词库与越界输入不崩" {
            val empty = HanziLookupMatcher(emptyList(), IntArray(0), looseness = 0.35)
            empty.match(analyzed(listOf(HanziInputAnalyzer.SubStroke(0, 100, 7, 7))), 10) shouldBe emptyList()
            // 子笔画数超过矩阵容量（64）时整体放弃匹配而非越界
            val big = List(65) { HanziInputAnalyzer.SubStroke(0, 10, 7, 7) }
            val full = HanziLookupMatcher(emptyList(), IntArray(0), looseness = 1.0)
            full.match(analyzed(big), 10) shouldBe emptyList()
        }
    })
