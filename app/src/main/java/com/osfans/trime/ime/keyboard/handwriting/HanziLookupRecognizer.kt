/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.util.Base64

/**
 * HanziLookup 识别引擎（第二引擎，与 [ZinniaRecognizer] 并列）。
 *
 * 词库 `handwriting/mmah.json`（827 KB，9,507 字）来自 HanziLookupJS 项目：
 * 代码 GPL-3.0 与本项目同许可证；数据经 Make Me a Hanzi 溯源到 Arphic 公楷字体，
 * 按 Arphic Public License 再分发（条目见 `app/licenses/libraries/`）。
 * 每条记录是「字, 笔画数, 子笔画数, 在子笔画平铺数组中的偏移」，子笔画 base64
 * 解码后每条 3 字节（方向/长度/中心），与 [HanziLookupMatcher] 的访问布局一致。
 *
 * 相比 zinnia 的 SVM 整字特征，这里按对齐打分：连笔（笔画连并）、笔数多一笔少一笔、
 * 笔顺局部错位都只丢部分分而不是全盘崩——四个回合「识别不准」的主要短板。
 * 松紧度取 0.35 而非上游默认 0.15：0.15 对少笔画字的允许偏差是 0（一笔写「二」
 * 直接搜不到二字），连笔场景必须放宽；工整书写的排序靠与 zinnia 交错合并兜底。
 * 识别调用由 [HandwritingWindow] 的单线程执行器串行进入，无需加锁。
 */
object HanziLookupRecognizer {
    private const val DATA_ASSET_PATH = "handwriting/mmah.json"
    private const val LOOSENESS = 0.35

    // 资产指纹，与 HandwritingModelFingerprintTest 互为守卫：数据更新时两边同步改。
    const val DATA_SIZE_BYTES: Long = 836_861L
    const val DATA_SHA256 = "60650e4f5b46412b89df09354d5db8182d0dd7eeb352c166d41ff867086b59a1"

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var matcher: HanziLookupMatcher? = null

    /** 词库原文保留一份：调参台要按不同松紧度重建匹配器，不能只留成品。 */
    @Volatile
    private var repoChars: List<HanziLookupMatcher.RepoChar> = emptyList()

    @Volatile
    private var repoSubstrokes: IntArray = IntArray(0)

    /** 解析词库并构建匹配器；失败返回 false，调用方降级为仅 zinnia。 */
    fun ensureOpened(context: Context): Boolean {
        matcher?.let { return true }
        return try {
            val text = context.assets.open(DATA_ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) }
            openFromJson(text)
        } catch (e: Exception) {
            Timber.e(e, "HanziLookup data load failed")
            false
        }
    }

    /** 从 JSON 文本构建匹配器（测试直接喂文件内容，绕开 Android assets）。 */
    internal fun openFromJson(text: String): Boolean {
        val data = json.decodeFromString<MmahData>(text)
        val decoded = Base64.getDecoder().decode(data.substrokes)
        val chars =
            data.chars.map { row ->
                HanziLookupMatcher.RepoChar(
                    row[0].content,
                    row[1].content.toInt(),
                    row[2].content.toInt(),
                    row[3].content.toInt(),
                )
            }
        check(decoded.size == 3 * chars.sumOf { it.subStrokeCount }) {
            "mmah substrokes size mismatch: ${decoded.size} bytes for ${chars.size} chars"
        }
        repoSubstrokes = IntArray(decoded.size) { decoded[it].toInt() and 0xFF }
        repoChars = chars
        matcher = HanziLookupMatcher(chars, repoSubstrokes, LOOSENESS)
        return true
    }

    /**
     * 识别一个字。[points] / [strokeLengths] 须先过 [HandwritingStrokes.prepareForRecognition]
     * （与 zinnia 同一归一化入口——mmah 词库字形同样撑满方框）。吃原始笔画即可：
     * 连笔的「折」由 [HanziInputAnalyzer] 的拐点分析切开，不需要 ShortStraw 预分割。
     * 每个笔顺重排各匹配一次、按最高分合并（与 zinnia 多笔顺同一策略）。
     * [looseness] 仅供调参台扫描用，默认与词库匹配器同源。
     */
    fun classify(
        points: IntArray,
        strokeLengths: IntArray,
        maxResults: Int,
        looseness: Double = LOOSENESS,
    ): List<ZinniaRecognizer.Candidate> {
        val activeMatcher =
            when {
                matcher == null || points.size < 2 || strokeLengths.isEmpty() || maxResults <= 0 -> null
                looseness == LOOSENESS -> matcher
                else -> HanziLookupMatcher(repoChars, repoSubstrokes, looseness)
            } ?: return emptyList()
        return try {
            val analyzed = HanziInputAnalyzer.analyze(points, strokeLengths)
            val best = HashMap<String, Double>()
            for (order in HandwritingStrokes.strokeOrderings(analyzed.strokes.size)) {
                val variant =
                    if (order.contentEquals(IntArray(analyzed.strokes.size) { it })) {
                        analyzed
                    } else {
                        analyzed.copy(strokes = order.map { analyzed.strokes[it] })
                    }
                for (match in activeMatcher.match(variant, maxResults)) {
                    val existing = best[match.char]
                    if (existing == null || existing < match.score) {
                        best[match.char] = match.score
                    }
                }
            }
            best.entries
                .sortedByDescending { it.value }
                .take(maxResults)
                .map { ZinniaRecognizer.Candidate(it.key, it.value.toFloat()) }
        } catch (e: Exception) {
            Timber.e(e, "HanziLookup classify failed")
            emptyList()
        }
    }

    @Serializable
    private data class MmahData(
        val chars: List<List<JsonPrimitive>>,
        val substrokes: String,
    )
}
