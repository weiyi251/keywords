/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * 真实样本回放：手机上手写并上屏的样本（笔画 + 选中的字）经
 * `adb exec-out run-as com.osfans.trime.debug cat files/handwriting/samples.jsonl`
 * 拉下来存到 `<仓库根>/out/hanzi-samples.jsonl`（out/ 不进仓库），本测试逐条
 * 回放并输出名次分布。文件不存在则跳过——这是调参工具，不是门禁用例。
 */
class HanziSampleReplayTest :
    StringSpec({
        "真实样本回放（文件可选）" {
            opened shouldBe true
            val samples = HanziSampleStore.load(File("../out/hanzi-samples.jsonl"))
            if (samples.isEmpty()) {
                println("REPLAY 无样本（../out/hanzi-samples.jsonl 不存在或为空），跳过")
            } else {
                var top1 = 0
                var top5 = 0
                var top10 = 0
                val misses = ArrayList<String>()
                for (sample in samples) {
                    val (normalized, lengths) =
                        HandwritingStrokes.prepareForRecognition(
                            sample.points.toIntArray(),
                            sample.lengths.toIntArray(),
                            HandwritingWindow.NORMALIZED_CANVAS_SIZE,
                        )
                    val candidates = HanziLookupRecognizer.classify(normalized, lengths, 30)
                    val rank = candidates.indexOfFirst { it.text == sample.char } + 1
                    when (rank) {
                        1 -> top1++
                        in 2..5 -> top5++
                        in 6..10 -> top10++
                    }
                    if (rank < 1 || rank > 20) {
                        misses += "${sample.char}: rank=${if (rank < 1) "未入前30" else rank} top3=${candidates.take(3).map { it.text }}"
                    }
                }
                println(
                    "REPLAY n=${samples.size}  rank1=$top1  rank2-5=$top5  rank6-10=$top10  其余=未进前十" +
                        "（累计前5=${top1 + top5}，累计前10=${top1 + top5 + top10}）",
                )
                misses.forEach { println("REPLAY MISS $it") }
            }
        }
    }) {
    private companion object {
        private val opened: Boolean by lazy {
            HanziLookupRecognizer.openFromJson(File("src/main/assets/handwriting/mmah.json").readText())
        }
    }
}
