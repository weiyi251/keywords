/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.emoji

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

/**
 * 候选旁 emoji 的两条规则（照青简 `candidate-ui.md` 的口径）：
 *
 * 1. **只配前若干个候选**。青简取前 5 个，再往后的词挂 emoji 没人会看到，
 *    而且会让「候选栏突然多出很多格」。
 * 2. **每个词最多 N 个、全局一次最多 M 个**。青简缺省 3 个 emoji / 每个词 2 个。
 *
 * 这里守的是纯逻辑：给定「候选词列表 + 查表函数 + 数量上限」，算出该插哪些 emoji。
 * 不碰 Android、不碰 Rime，所以能直接单测。
 */
class EmojiCandidatePolicyTest :
    FunSpec({

        // 假的查表：词 → emoji 列表。真实实现读 assets/keywords/emoji-zh.tsv。
        val table =
            mapOf(
                "哭" to listOf("😢", "😭", "😿"),
                "笑" to listOf("😂", "😄"),
                "你好" to listOf("👋"),
                "玫瑰" to listOf("🌹", "🥀"),
                "中国" to emptyList(),
            )
        val lookup: (String) -> List<String> = { table[it].orEmpty() }

        test("只给前 5 个候选配 emoji，第 6 个起不配") {
            // 前 5 个是 哭/笑/你好/玫瑰/中国（中国没 emoji），第 6 个是 哭。
            // 第 6 个虽然在表里有，但超出 lookahead，不该被配上。
            val candidates = listOf("哭", "笑", "你好", "玫瑰", "中国", "哭")
            val result =
                buildEmojiCandidates(
                    candidates = candidates,
                    lookup = lookup,
                    maxEmojiPerWord = 2,
                    maxTotal = 10,
                    lookahead = 5,
                )
            // 哭 2 个（😢😭）、笑 2 个（😂😄）、你好 1 个（👋）、玫瑰 2 个（🌹🥀），共 7 条。
            result.map { it.afterIndex } shouldBe listOf(0, 0, 1, 1, 2, 3, 3)
            result.none { it.afterIndex == 5 } shouldBe true
        }

        test("每个词最多取的 emoji 数受 maxEmojiPerWord 限制") {
            val result =
                buildEmojiCandidates(
                    candidates = listOf("哭"),
                    lookup = lookup,
                    maxEmojiPerWord = 2,
                    maxTotal = 10,
                    lookahead = 5,
                )
            result.map { it.emoji } shouldBe listOf("😢", "😭")
        }

        test("全局总量受 maxTotal 限制，按候选顺序先到先得") {
            val result =
                buildEmojiCandidates(
                    candidates = listOf("哭", "笑", "玫瑰"),
                    lookup = lookup,
                    maxEmojiPerWord = 3,
                    maxTotal = 4,
                    lookahead = 5,
                )
            // 哭 3 个 + 笑 1 个 = 4，玫瑰没有位置。
            result.map { it.emoji } shouldBe listOf("😢", "😭", "😿", "😂")
            result.map { it.afterIndex } shouldBe listOf(0, 0, 0, 1)
        }

        test("表里没有的词不留空位，直接跳过") {
            val result =
                buildEmojiCandidates(
                    candidates = listOf("中国", "哭"),
                    lookup = lookup,
                    maxEmojiPerWord = 2,
                    maxTotal = 10,
                    lookahead = 5,
                )
            result.map { it.emoji } shouldBe listOf("😢", "😭")
            result.single { it.emoji == "😢" }.afterIndex shouldBe 1
        }

        test("上限为 0 时一个都不配（关掉开关的等价路径）") {
            buildEmojiCandidates(
                candidates = listOf("哭", "笑"),
                lookup = lookup,
                maxEmojiPerWord = 0,
                maxTotal = 10,
                lookahead = 5,
            ).shouldBeEmpty()
        }

        test("maxTotal 为 0 时同样一个都不配") {
            buildEmojiCandidates(
                candidates = listOf("哭"),
                lookup = lookup,
                maxEmojiPerWord = 3,
                maxTotal = 0,
                lookahead = 5,
            ).shouldBeEmpty()
        }

        test("候选列表为空时不崩、返回空") {
            buildEmojiCandidates(
                candidates = emptyList(),
                lookup = lookup,
                maxEmojiPerWord = 3,
                maxTotal = 10,
                lookahead = 5,
            ).shouldBeEmpty()
        }

        test("查表函数抛异常时按「没这个词」处理，不让整栏候选消失") {
            val result =
                buildEmojiCandidates(
                    candidates = listOf("哭", "笑"),
                    lookup = { word ->
                        if (word == "哭") error("boom") else listOf("😂")
                    },
                    maxEmojiPerWord = 2,
                    maxTotal = 10,
                    lookahead = 5,
                )
            result.map { it.emoji } shouldBe listOf("😂")
            result.single().afterIndex shouldBe 1
        }

        test("每词上限必须够大，否则设置调到 3 也只出表里第一个") {
            // 2026-12-12：曾经是 1，设置调到 3 时「哭」只显示 😢，😭/😿 永远出不来。
            // 上限必须等于设置项最大值（3），用户调多少就能出多少（整栏上限仍由 maxTotal 管）。
            EMOJI_MAX_PER_WORD shouldBe 3
        }
    })
