/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import android.content.Context
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

/**
 * ML Kit Digital Ink 手写识别桥（主引擎）。
 *
 * 与 zinnia（整字 SVM）/HanziLookup（模板匹配）的根本差别：神经网络序列模型，
 * 连笔、笔顺错位、笔画粘连都在训练分布内，不需要归一化/分割/笔顺重排这些
 * 输入整形——直接吃画布原始坐标 + 真实时间戳。
 *
 * 模型（zh-Hans，约 20MB）不进 APK：首次使用由用户触发经 Google CDN 下载
 * 到应用私有目录，之后完全离线。模型未就绪时 [isReady] 为 false，
 * [HandwritingWindow] 回退 zinnia+HanziLookup 双引擎，手写功能不中断。
 *
 * 线程模型：识别调用（[classify]）在 HandwritingWindow 的单线程执行器串行进入；
 * [downloadModel] / [isModelDownloaded] 是异步回调，与识别无共享可变状态
 * （recognizer 的创建只在主线程 [ensureOpened]）。
 */
object MlKitRecognizer {
    private const val LANGUAGE_TAG = "zh-Hans"

    /** 空闲 60s 后自动释放（ML Kit 官方建议），下次识别重建。 */
    private const val RECOGNIZER_LIFETIME_MS = 60_000L

    @Volatile
    private var recognizer: DigitalInkRecognizer? = null

    /**
     * 模型下载状态：null = 还没确认过，true/false = 已确认。
     *
     * 这个值会被**跨窗口**读取和写入：下载入口在设置页的
     * [com.osfans.trime.ui.main.settings.HandwritingSettingsFragment]，
     * 而消费它的是 [HandwritingWindow]。所以它不能只靠「谁下载谁记住」，
     * 必须是一个能被订阅的单一事实源（见 [modelState]）。
     */
    @Volatile
    private var modelDownloaded: Boolean? = null

    /**
     * 模型可用性流，供手写窗口订阅。
     *
     * 2026-10-26 用户报障「下载模型之后似乎没有用，还是识别不准确」的**真因**：
     * 上一版下载回调直接写窗口的私有字段 `mlKitModelReady = ok`，所以窗口立刻知道；
     * 把下载入口搬到设置页后，窗口的 `mlKitModelReady` **只在 onAttached 里刷一次**，
     * 且那一段还被 `if (!engineReady || !hanziReady || !mlKitReady)` 包着——
     * 三个引擎都已就绪时整段跳过，连状态刷新都不执行。于是「在设置页下载完、
     * 回到输入法继续写」这一整条路径上，窗口始终以为模型没下载，
     * 一直走离线双引擎，用户看到的就是「下载了没用、不如上一版准」。
     */
    private val _modelState = MutableStateFlow<Boolean?>(null)

    /** 模型是否可用；`null` 表示尚未确认（读过一次后就不再是 null）。 */
    val modelState: StateFlow<Boolean?> = _modelState.asStateFlow()

    private val model: DigitalInkRecognitionModel? =
        DigitalInkRecognitionModelIdentifier.fromLanguageTag(LANGUAGE_TAG)?.let {
            DigitalInkRecognitionModel.builder(it).build()
        }

    /** 识别器是否可用（模型对象解析成功且已创建 recognizer）。 */
    val isReady: Boolean
        get() = recognizer != null

    /** 模型是否已下载到本地（未知时视为未下载，等待异步确认）。 */
    val isModelDownloaded: Boolean
        get() = modelDownloaded == true

    /**
     * 主线程初始化：创建 recognizer 并异步确认模型状态。
     * 返回模型对象是否可用（不代表模型已下载）。
     */
    fun ensureOpened(context: Context): Boolean {
        val m = model ?: run {
            Timber.e("ML Kit digital ink: language tag $LANGUAGE_TAG unavailable")
            return false
        }
        if (recognizer == null) {
            recognizer =
                DigitalInkRecognition.getClient(
                    DigitalInkRecognizerOptions.builder(m).build(),
                )
        }
        refreshDownloadedState { }
        return true
    }

    /** 异步查询模型是否已下载，回调带结果（主线程）。结果同时写入 [modelState]。 */
    fun refreshDownloadedState(callback: (Boolean) -> Unit) {
        val m = model ?: run {
            publishModelState(false)
            callback(false)
            return
        }
        RemoteModelManager
            .getInstance()
            .isModelDownloaded(m)
            .addOnSuccessListener { downloaded ->
                publishModelState(downloaded)
                callback(downloaded)
            }.addOnFailureListener { e ->
                Timber.w(e, "ML Kit model state check failed")
                publishModelState(false)
                callback(false)
            }
    }

    /**
     * 把下载状态同时写进字段与流。
     *
     * 只有这一个写入口，`refreshDownloadedState` 与 [downloadModel] 都走它——
     * 两个地方各写一份状态正是本轮 bug 的形态（窗口那份没人更新）。
     */
    private fun publishModelState(downloaded: Boolean) {
        modelDownloaded = downloaded
        _modelState.value = downloaded
    }

    /**
     * 识别一次。[points] 为 x,y 交替的画布坐标；[strokeLengths] 为每笔点数。
     * 时间戳用相对偏移合成（ML Kit 只要求单调递增），画布采样不记时间也没关系。
     * 返回按置信度降序的候选文本（[maxResults] 截断）。
     */
    fun classify(
        points: IntArray,
        strokeLengths: IntArray,
        maxResults: Int,
    ): List<String> {
        val rec = recognizer ?: return emptyList()
        if (points.size < 2 || strokeLengths.isEmpty() || maxResults <= 0) return emptyList()
        val ink = buildInk(points, strokeLengths) ?: return emptyList()
        return try {
            // recognize 是异步 API；识别线程同步等待——单线程执行器里阻塞无碍，
            // Tasks.await 的超时上限兜底引擎卡死。
            val result = com.google.android.gms.tasks.Tasks.await(rec.recognize(ink), 5, java.util.concurrent.TimeUnit.SECONDS)
            result.candidates.take(maxResults).map { it.text }
        } catch (e: Exception) {
            Timber.w(e, "ML Kit classify failed")
            emptyList()
        }
    }

    /**
     * 触发模型下载；回调在主线程。重复调用幂等（MDD 自身去重）。
     *
     * 下载成功必须走 [publishModelState]：手写窗口订阅 [modelState]，
     * 只有流过值，用户「在设置页下载完、切回输入法」才会立刻用上主引擎。
     */
    fun downloadModel(onDone: (Boolean, String?) -> Unit) {
        val m =
            model ?: run {
                onDone(false, "语言 $LANGUAGE_TAG 不可用")
                return
            }
        RemoteModelManager
            .getInstance()
            .download(m, DownloadConditions.Builder().build())
            .addOnSuccessListener {
                publishModelState(true)
                onDone(true, null)
            }.addOnFailureListener { e ->
                Timber.w(e, "ML Kit model download failed")
                onDone(false, e.message)
            }
    }

    /**
     * 把拍平的笔画数组组装成 ML Kit 的 Ink。时间戳按每点 +12ms 合成（约 83Hz，
     * 与手指采样率同量级）；ML Kit 对绝对时间无要求，只要求笔画内单调递增。
     */
    private fun buildInk(
        points: IntArray,
        strokeLengths: IntArray,
    ): Ink? {
        if (strokeLengths.sum() * 2 != points.size) return null
        val inkBuilder = Ink.builder()
        var offset = 0
        var t = 0L
        for (count in strokeLengths) {
            if (count <= 0) return null
            val strokeBuilder = Ink.Stroke.builder()
            for (p in 0 until count) {
                t += POINT_INTERVAL_MS
                strokeBuilder.addPoint(Ink.Point.create(points[offset + p * 2].toFloat(), points[offset + p * 2 + 1].toFloat(), t))
            }
            inkBuilder.addStroke(strokeBuilder.build())
            offset += count * 2
        }
        return inkBuilder.build()
    }

    /** 空闲回收：窗口隐藏时调用，释放 native 资源。 */
    fun releaseIfIdle(now: Long, lastUse: Long) {
        if (now - lastUse > RECOGNIZER_LIFETIME_MS) {
            recognizer?.close()
            recognizer = null
        }
    }

    private const val POINT_INTERVAL_MS = 12L
}
