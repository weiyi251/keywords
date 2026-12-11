// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.translation

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class SentenceCandidateStatus { IDLE, WAITING, TRANSLATING, READY, UNAVAILABLE, TOO_LONG, FAILED }

internal data class SentenceCandidateState(
    val source: String = "",
    val translation: String? = null,
    val status: SentenceCandidateStatus = SentenceCandidateStatus.IDLE,
    val failure: CloudTranslationResult.Failure.Kind? = null,
)

internal data class SentenceCandidateContext(
    val sourceMode: CandidateTranslationSourceMode,
    val providerFingerprint: String,
    val enabled: Boolean,
    val editorAllowed: Boolean,
    val cloudFailure: CloudTranslationResult.Failure.Kind? = null,
    /** 用户点了「译」按钮：不看译词模式开关、不等防抖、本地词典模式也允许上云，且不查本地词典。 */
    val manual: Boolean = false,
)

/** Main-thread session: never reads an editor or persists composed sentences to disk. */
internal class SentenceCandidateTranslationSession(
    private val scope: CoroutineScope,
    private val translate: suspend (CloudTranslationRequest) -> CloudTranslationResult,
    private val cachedLookup: (String, CandidateTranslationSourceMode) -> String?,
    private val onState: (SentenceCandidateState) -> Unit,
    private val debounceMillis: Long = CLOUD_CANDIDATE_DEBOUNCE_MS,
    private val configuredDelayMillis: () -> Long = { debounceMillis },
) {
    private data class Input(val source: String, val context: SentenceCandidateContext)
    private var input: Input? = null
    private var generation = 0L
    private var job: Job? = null
    private val cache = object : LinkedHashMap<Input, String>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Input, String>?) = size > 32
    }
    var state = SentenceCandidateState()
        private set

    /** 当前挂着的是不是用户手动按出来的整句请求（决定候选栏要不要让出整句条）。 */
    val isManual: Boolean get() = input?.context?.manual == true

    fun update(source: String?, context: SentenceCandidateContext) {
        if (source.isNullOrBlank() || !(context.enabled || context.manual) || !context.editorAllowed) {
            if (input != null || state != SentenceCandidateState()) invalidate()
            return
        }
        val next = Input(source, context)
        if (input == next && state.status != SentenceCandidateStatus.UNAVAILABLE) return
        invalidate()
        input = next
        if (source.codePointCount(0, source.length) > TRANSLATION_SENTENCE_MAX_CODE_POINTS) {
            publish(SentenceCandidateState(source, status = SentenceCandidateStatus.TOO_LONG))
            return
        }
        // 「译」键一律走云端：本地词典查出来的那条不算答案。否则按下去显示的是逐词译词，
        // 和没按键一样，用户只会认为云端没生效（2026-10-09 用户口径「译键全使用云端翻译」）。
        val cached = cache[next]
            ?: if (context.manual) null else cachedLookup(source, context.sourceMode)
        if (!cached.isNullOrBlank()) {
            publish(SentenceCandidateState(source, cached, SentenceCandidateStatus.READY))
            return
        }
        if (context.sourceMode == CandidateTranslationSourceMode.LOCAL_ONLY && !context.manual) {
            publish(SentenceCandidateState(source, status = SentenceCandidateStatus.UNAVAILABLE))
            return
        }
        context.cloudFailure?.let {
            publish(SentenceCandidateState(source, status = SentenceCandidateStatus.FAILED, failure = it))
            return
        }
        val requestGeneration = generation
        // 手动请求不等防抖：用户是打完字停下来才按的键，再等一段空白只会像没反应。
        val waitMillis =
            if (context.manual) 0L else configuredDelayMillis().coerceIn(0L, CLOUD_CANDIDATE_DELAY_MAX_MS.toLong())
        publish(SentenceCandidateState(source, status = SentenceCandidateStatus.WAITING))
        job = scope.launch {
            delay(waitMillis)
            if (requestGeneration != generation) return@launch
            publish(SentenceCandidateState(source, status = SentenceCandidateStatus.TRANSLATING))
            val result = executeTranslationRequest(
                CloudTranslationProvider(translate),
                CloudTranslationRequest(listOf(source), TranslationPurpose.SENTENCE),
            )
            if (requestGeneration != generation || input != next) return@launch
            job = null
            when (result) {
                is CloudTranslationResult.Success -> {
                    val text = result.translations.single().trim()
                    cache[next] = text
                    publish(SentenceCandidateState(source, text, SentenceCandidateStatus.READY))
                }
                is CloudTranslationResult.Failure -> publish(
                    SentenceCandidateState(source, status = SentenceCandidateStatus.FAILED, failure = result.kind),
                )
            }
        }
    }

    fun retry() {
        val previous = input ?: return
        invalidate()
        update(previous.source, previous.context)
    }

    fun invalidate(clearCache: Boolean = false) {
        generation++
        job?.cancel()
        job = null
        input = null
        if (clearCache) cache.clear()
        publish(SentenceCandidateState())
    }

    private fun publish(value: SentenceCandidateState) {
        if (state == value) return
        state = value
        onState(value)
    }
}
