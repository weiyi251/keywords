/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.content.Context
import timber.log.Timber
import java.io.File
import java.security.MessageDigest

/**
 * zinnia 手写识别的 Kotlin 桥。
 *
 * 模型 `handwriting-zh_CN.model`（tomoe 数据，LGPL-2.1+，经 deb.debian.org 的
 * tegaki-zinnia-simplified-chinese_0.3-3_all.deb 提取）内置于 assets，首次使用时
 * 拷到 `filesDir/handwriting/`——zinnia 的 `Recognizer::open` 只接受文件路径。
 * 识别器随进程常驻，与 Rime 会话同级；识别调用由 [HandwritingWindow] 的单线程
 * 执行器串行进入，无需再加锁。
 */
object ZinniaRecognizer {
    private const val MODEL_ASSET_PATH = "handwriting/handwriting-zh_CN.model"
    private const val MODEL_DIR_NAME = "handwriting"
    private const val MODEL_FILE_NAME = "handwriting-zh_CN.model"

    // 资产指纹与 [ModelFingerprintTest] 互为守卫：模型文件更新时两边同步改。
    const val MODEL_SIZE_BYTES: Long = 26834816L
    const val MODEL_SHA256 = "e16153d1ff267cd479aea260d6f71a3edda8b4ba06db2d121513adda65a4449e"

    private const val COPY_BUFFER_BYTES = 1 shl 16

    init {
        // rime_jni 已在 Rime.kt 加载过，这里幂等；zinnia_jni.cc 链在同一个 so 里。
        System.loadLibrary("rime_jni")
    }

    @Volatile
    private var opened = false

    /** 校验/落盘模型并打开识别器；失败返回 false，调用方降级提示。 */
    fun ensureOpened(context: Context): Boolean {
        if (opened) return true
        val modelFile = modelFile(context)
        if (!modelFile.isFile || modelFile.length() != MODEL_SIZE_BYTES) {
            try {
                copyModelFromAssets(context, modelFile)
            } catch (e: Exception) {
                Timber.e(e, "Handwriting model copy failed")
                return false
            }
        }
        return try {
            opened = nativeOpenModel(modelFile.absolutePath)
            if (!opened) Timber.e("Handwriting recognizer failed to open model")
            opened
        } catch (e: Exception) {
            Timber.e(e, "Handwriting recognizer init failed")
            false
        }
    }

    /**
     * 识别一个字。[points] 为 x,y 交替的坐标；[strokeLengths] 为每笔画点数。
     * 调用方须先用 [HandwritingStrokes.prepareForRecognition] 做包围盒归一化与重采样，
     * [width] / [height] 传同一正方形边长——zinnia 按 `x/width` 归一化特征，
     * 训练数据里的字撑满整个坐标框，输入形态必须一致。
     *
     * 返回按分数降序的候选（带分数）：多变体（原始/连笔分割）与多笔顺的重排在
     * 调用方做，按最高分合并时需要分数。
     */
    fun classify(
        width: Int,
        height: Int,
        points: IntArray,
        strokeLengths: IntArray,
        maxResults: Int,
    ): List<Candidate> {
        if (!opened || points.size < 2 || strokeLengths.isEmpty() || maxResults <= 0) {
            return emptyList()
        }
        return try {
            val chars = arrayOfNulls<String>(maxResults)
            val scores = FloatArray(maxResults)
            val count = nativeClassify(width, height, points, strokeLengths, maxResults, chars, scores)
            (0 until count).mapNotNull { i ->
                chars[i]?.let { Candidate(it, scores[i]) }
            }
        } catch (e: Exception) {
            Timber.e(e, "Handwriting classify failed")
            emptyList()
        }
    }

    /** 单条识别候选：字与分类得分（分数只在多笔顺/多变体合并时用于比较）。 */
    data class Candidate(val text: String, val score: Float)

    private fun modelFile(context: Context): File = File(context.filesDir, "$MODEL_DIR_NAME/$MODEL_FILE_NAME")

    private fun copyModelFromAssets(
        context: Context,
        dest: File,
    ) {
        val tmp = File(context.filesDir, "$MODEL_DIR_NAME/$MODEL_FILE_NAME.tmp")
        tmp.parentFile?.mkdirs()
        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        tmp.outputStream().use { output ->
            context.assets.open(MODEL_ASSET_PATH).use { input ->
                val buffer = ByteArray(COPY_BUFFER_BYTES)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    digest.update(buffer, 0, read)
                    copied += read
                }
            }
        }
        check(copied == MODEL_SIZE_BYTES) { "Handwriting model size mismatch: $copied != $MODEL_SIZE_BYTES" }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        check(sha256 == MODEL_SHA256) { "Handwriting model sha256 mismatch: $sha256" }
        if (dest.exists()) dest.delete()
        check(tmp.renameTo(dest)) { "Cannot move handwriting model into place" }
    }

    private external fun nativeOpenModel(path: String): Boolean

    /** 返回实际写入 [charsOut] / [scoresOut] 的候选数；两数组由调用方预分配等长。 */
    private external fun nativeClassify(
        width: Int,
        height: Int,
        points: IntArray,
        strokeLengths: IntArray,
        maxResults: Int,
        charsOut: Array<String?>,
        scoresOut: FloatArray,
    ): Int
}
