/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 手写样本的本地存取（仅 debug 构建写入，见 [HanziSampleStore.append] 调用方）。
 *
 * 每上屏一个字存一行 JSONL：原始画布笔画 + 用户选中的字——这就是「用户真实连笔
 * 形态」的回归语料，adb `run-as` 拉出来喂给 JVM 回放测试（HanziSampleReplayTest），
 * 调参不再依赖合成笔画。样本只落本机应用私有目录，不出设备。
 */
@Serializable
data class HanziSample(
    val char: String,
    val points: List<Int>,
    val lengths: List<Int>,
)

object HanziSampleStore {
    private val json = Json { ignoreUnknownKeys = true }

    fun file(context: Context): File = File(context.filesDir, "handwriting/samples.jsonl")

    fun append(
        context: Context,
        sample: HanziSample,
    ) {
        val file = file(context)
        file.parentFile?.mkdirs()
        file.appendText(json.encodeToString(sample) + "\n")
    }

    /** 文件不存在返回空列表（回放测试据此跳过）。 */
    fun load(file: File): List<HanziSample> = file
        .takeIf { it.isFile }
        ?.readLines()
        ?.filter { it.isNotBlank() }
        ?.map { json.decodeFromString<HanziSample>(it) }
        ?: emptyList()
}
