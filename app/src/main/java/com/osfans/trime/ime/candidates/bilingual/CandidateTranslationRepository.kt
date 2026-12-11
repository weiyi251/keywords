/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.candidates.bilingual

import android.os.Handler
import android.os.Looper
import com.osfans.trime.data.footprints.WordbookHighlight
import com.osfans.trime.util.appContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.concurrent.CopyOnWriteArraySet

internal data class CandidateTranslationEntry(
    val translation: String,
    val phonetic: String?,
)

/** 一个中文词的多个英文说法在 .hhdict 里并存于同一条 value，见 tools/glossary_to_hhdict.py。 */
internal const val TRANSLATION_SENSE_SEPARATOR = '\u001f'

/**
 * 多义项择一显示。默认取第一条，与合并进容器之前的行为完全一致；
 * 只有第一条不在高亮词书里、而后面某条在时，才换成那条。
 */
internal fun pickTranslationSense(
    raw: String,
    inWordbook: (String) -> Boolean,
): String {
    if (!raw.contains(TRANSLATION_SENSE_SEPARATOR)) return raw
    val senses = raw.split(TRANSLATION_SENSE_SEPARATOR)
    val first = senses.first()
    if (inWordbook(first)) return first
    return senses.drop(1).firstOrNull(inWordbook) ?: first
}

internal fun interface CandidateTranslationRepository {
    fun lookup(text: String): CandidateTranslationEntry?
}

internal class BinaryCandidateTranslationRepository private constructor(
    source: ByteBuffer,
    private val entryCount: Int,
    private val indexOffset: Int,
    private val dataOffset: Int,
) : CandidateTranslationRepository {
    private val buffer = source.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)

    override fun lookup(text: String): CandidateTranslationEntry? {
        val query = text.encodeToByteArray()
        var low = 0
        var high = entryCount - 1
        while (low <= high) {
            val middle = (low + high).ushr(1)
            val comparison = compareKey(middle, query)
            when {
                comparison < 0 -> low = middle + 1
                comparison > 0 -> high = middle - 1
                else -> return readEntry(middle)
            }
        }
        return null
    }

    private fun compareKey(
        entryIndex: Int,
        query: ByteArray,
    ): Int {
        val recordOffset = indexOffset + entryIndex * INDEX_RECORD_SIZE
        val keyOffset = buffer.getInt(recordOffset)
        val keyLength = buffer.getInt(recordOffset + Int.SIZE_BYTES)
        val commonLength = minOf(keyLength, query.size)
        for (index in 0 until commonLength) {
            val dictionaryByte = buffer.get(dataOffset + keyOffset + index).toInt() and 0xff
            val queryByte = query[index].toInt() and 0xff
            val comparison = dictionaryByte.compareTo(queryByte)
            if (comparison != 0) return comparison
        }
        return keyLength.compareTo(query.size)
    }

    private fun readEntry(entryIndex: Int): CandidateTranslationEntry {
        val recordOffset = indexOffset + entryIndex * INDEX_RECORD_SIZE
        val translationOffset = buffer.getInt(recordOffset + Int.SIZE_BYTES * 2)
        val translationLength = buffer.getInt(recordOffset + Int.SIZE_BYTES * 3)
        val phoneticOffset = buffer.getInt(recordOffset + Int.SIZE_BYTES * 4)
        val phoneticLength = buffer.getInt(recordOffset + Int.SIZE_BYTES * 5)
        return CandidateTranslationEntry(
            translation = readUtf8(translationOffset, translationLength),
            phonetic = phoneticLength.takeIf { it > 0 }?.let { readUtf8(phoneticOffset, it) },
        )
    }

    private fun readUtf8(
        offset: Int,
        length: Int,
    ): String {
        val bytes = ByteArray(length)
        val valueBuffer = buffer.duplicate()
        valueBuffer.position(dataOffset + offset)
        valueBuffer.get(bytes)
        return bytes.decodeToString()
    }

    companion object {
        private const val FORMAT_VERSION = 2
        private const val FIXED_HEADER_SIZE = 28
        private const val INDEX_RECORD_SIZE = 24
        private val MAGIC = byteArrayOf('H'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'I'.code.toByte(), 'C'.code.toByte(), 'T'.code.toByte(), '2'.code.toByte(), 0)

        // CC-CEDICT 形如 2026-08-24（当前随包发布的是 2026-08-24 版）
        private val CEDICT_RELEASE_PATTERN = Regex("""\d{4}-\d{2}-\d{2}""")

        // 青简形如 qingjian-2026-09-05-en。
        // 注意不能把 removePrefix 后的串按 '-' 切分数字段：日期自身就含连字符，
        // "2026-09-05-en".split('-') 会得到 4 段，按固定段数判断会误判。
        private val QINGJIAN_RELEASE_PATTERN = Regex("""qingjian-\d{4}-\d{2}-\d{2}-[A-Za-z0-9]{2,8}""")

        fun load(
            onFailure: (Throwable) -> Unit = {},
            bufferProvider: () -> ByteBuffer,
        ): CandidateTranslationRepository = runCatching {
            create(bufferProvider())
        }.getOrElse { error ->
            onFailure(error)
            CandidateTranslationRepository { null }
        }

        private fun create(source: ByteBuffer): BinaryCandidateTranslationRepository {
            val buffer = source.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN)
            require(buffer.limit() >= FIXED_HEADER_SIZE) { "Dictionary header is truncated" }
            val magic = ByteArray(MAGIC.size).also(buffer::get)
            require(magic.contentEquals(MAGIC)) { "Unsupported dictionary magic" }
            require(buffer.int == FORMAT_VERSION) { "Unsupported dictionary format version" }
            val releaseLength = buffer.int
            val entryCount = buffer.int
            val indexOffset = buffer.int
            val dataOffset = buffer.int
            require(releaseLength in 1..256) { "Invalid release length" }
            require(entryCount >= 0) { "Invalid entry count" }
            require(indexOffset == FIXED_HEADER_SIZE + releaseLength) { "Invalid index offset" }
            require(dataOffset.toLong() == indexOffset.toLong() + entryCount.toLong() * INDEX_RECORD_SIZE) {
                "Invalid data offset"
            }
            require(dataOffset in indexOffset..buffer.limit()) { "Dictionary index exceeds file bounds" }
            val releaseBytes = ByteArray(releaseLength).also(buffer::get)
            val release = releaseBytes.decodeToString()
            // 2026-10-03：原先这里硬编码只接受 "2026-08-24"（CC-CEDICT 的版本号），
            // 而青简词典写的是 "qingjian-<日期>-<语言>"，会被require 拒绝；
            // load() 把异常吞掉后降级成「查不到任何词」的空字典，
            // 表现为「APK 装得上但译词全没了」，构建日志里完全看不出来。
            // 改为按前缀规则校验：CC-CEDICT 走日期，青简走 qingjian- 前缀 + 三段结构。
            require(isSupportedRelease(release)) {
                "Unexpected dictionary release: $release"
            }
            validateRecords(buffer, entryCount, indexOffset, dataOffset)
            return BinaryCandidateTranslationRepository(buffer, entryCount, indexOffset, dataOffset)
        }

        /**
         * 校验 release 段。
         *
         * 两种合法形态：
         * - CC-CEDICT：`2026-08-24`（纯日期）
         * - 青简：`qingjian-2026-09-05-en`（前缀 + 日期 + 语言）
         *
         * 仍然拒绝空串、纯空白、明显异常的形态，避免「什么字符串都放行」
         * 导致词典损坏时静默降级。
         */
        private fun isSupportedRelease(release: String): Boolean {
            if (release.isBlank() || release.length > 64) return false
            return CEDICT_RELEASE_PATTERN.matches(release) ||
                QINGJIAN_RELEASE_PATTERN.matches(release)
        }

        private fun validateRecords(
            buffer: ByteBuffer,
            entryCount: Int,
            indexOffset: Int,
            dataOffset: Int,
        ) {
            var previousRecordOffset = -1
            repeat(entryCount) { index ->
                val recordOffset = indexOffset + index * INDEX_RECORD_SIZE
                val keyOffset = buffer.getInt(recordOffset)
                val keyLength = buffer.getInt(recordOffset + Int.SIZE_BYTES)
                val translationOffset = buffer.getInt(recordOffset + Int.SIZE_BYTES * 2)
                val translationLength = buffer.getInt(recordOffset + Int.SIZE_BYTES * 3)
                val phoneticOffset = buffer.getInt(recordOffset + Int.SIZE_BYTES * 4)
                val phoneticLength = buffer.getInt(recordOffset + Int.SIZE_BYTES * 5)
                requireRange(buffer, dataOffset, keyOffset, keyLength)
                requireRange(buffer, dataOffset, translationOffset, translationLength)
                requireRange(buffer, dataOffset, phoneticOffset, phoneticLength)
                if (previousRecordOffset >= 0) {
                    require(compareStoredKeys(buffer, previousRecordOffset, recordOffset, dataOffset) < 0) {
                        "Dictionary keys are not strictly sorted"
                    }
                }
                previousRecordOffset = recordOffset
            }
        }

        private fun requireRange(
            buffer: ByteBuffer,
            dataOffset: Int,
            offset: Int,
            length: Int,
        ) {
            require(offset >= 0 && length >= 0) { "Negative dictionary offset or length" }
            val end = dataOffset.toLong() + offset.toLong() + length.toLong()
            require(end <= buffer.limit()) { "Dictionary record exceeds file bounds" }
        }

        private fun compareStoredKeys(
            buffer: ByteBuffer,
            leftRecordOffset: Int,
            rightRecordOffset: Int,
            dataOffset: Int,
        ): Int {
            val leftOffset = buffer.getInt(leftRecordOffset)
            val leftLength = buffer.getInt(leftRecordOffset + Int.SIZE_BYTES)
            val rightOffset = buffer.getInt(rightRecordOffset)
            val rightLength = buffer.getInt(rightRecordOffset + Int.SIZE_BYTES)
            val commonLength = minOf(leftLength, rightLength)
            for (index in 0 until commonLength) {
                val left = buffer.get(dataOffset + leftOffset + index).toInt() and 0xff
                val right = buffer.get(dataOffset + rightOffset + index).toInt() and 0xff
                val comparison = left.compareTo(right)
                if (comparison != 0) return comparison
            }
            return leftLength.compareTo(rightLength)
        }
    }
}

/**
 * mmap 一份 assets 里的 .hhdict 并建好读端。
 *
 * 正向词典按来源缓存多份、反向词典只有一份，两边共用这段资源处理：
 * openFd / channel 的关闭顺序写错会泄漏 fd，不值得抄两遍。
 */
internal fun mmapCandidateDictionary(
    assetName: String,
    onFailure: (Throwable) -> Unit = {},
): CandidateTranslationRepository = BinaryCandidateTranslationRepository.load(
    onFailure = onFailure,
    bufferProvider = {
        appContext.assets.openFd(assetName).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).channel.use { channel ->
                channel.map(
                    FileChannel.MapMode.READ_ONLY,
                    descriptor.startOffset,
                    descriptor.length,
                )
            }
        }
    },
)

internal object OfflineCandidateTranslationRepository : CandidateTranslationRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val cache = object : LinkedHashMap<String, CandidateTranslationEntry?>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CandidateTranslationEntry?>): Boolean = size > 256
    }

    @Volatile private var ready = false
    private val warming = java.util.concurrent.atomic.AtomicBoolean()

    /**
     * 当前使用的词典来源。切换时清空缓存并重新 mmap。
     *
     * 用 volatile 而非 StateFlow：读端在候选渲染热路径上同步查询，
     * 这里只需要一个可见的最新值，不需要发射中间状态。
     */
    @Volatile
    var source: BilingualCandidateSource = DEFAULT_BILINGUAL_SOURCE
        private set

    /**
     * 切到指定来源。返回 true 表示来源真的变了，调用方需要刷新候选栏。
     *
     * 已缓存的 mmap 保留不释放：输入法进程常驻，反复切换语言时重建映射的
     * 代价远大于多占一份 10MB 虚拟内存（mmap 是零拷贝，不产生物理页压力）。
     */
    fun switchSource(next: BilingualCandidateSource): Boolean {
        if (next == source) return false
        source = next
        synchronized(cache) { cache.clear() }
        warming.set(false)
        ready = false
        warmUp()
        return true
    }

    /** 预取某个来源的映射，供设置页切换前先准备好，避免点完立刻没译词。 */
    fun warmUpSource(candidate: BilingualCandidateSource) {
        scope.launch { delegateFor(candidate) }
    }

    fun warmUp() {
        if (!warming.compareAndSet(false, true)) return
        scope.launch {
            delegate
            ready = true
            Handler(Looper.getMainLooper()).post { listeners.forEach { it() } }
        }
    }

    fun addReadyListener(listener: () -> Unit) {
        listeners += listener
        warmUp()
    }
    fun removeReadyListener(listener: () -> Unit) {
        listeners -= listener
    }

    private val delegates =
        java.util.concurrent.ConcurrentHashMap<BilingualCandidateSource, CandidateTranslationRepository>()

    private val delegate: CandidateTranslationRepository
        get() = delegateFor(source)

    private fun delegateFor(candidate: BilingualCandidateSource): CandidateTranslationRepository = delegates.getOrPut(candidate) {
        mmapCandidateDictionary(candidate.assetName) { error ->
            Timber.e(error, "Failed to map offline bilingual candidate dictionary: ${candidate.assetName}")
        }
    }

    override fun lookup(text: String): CandidateTranslationEntry? {
        if (!ready && Looper.myLooper() == Looper.getMainLooper()) {
            warmUp()
            return null
        }
        synchronized(cache) { if (cache.containsKey(text)) return cache[text]?.let(::preferSense) }
        val result = delegate.lookup(text)
        synchronized(cache) { cache[text] = result }
        return result?.let(::preferSense)
    }

    /** 挑义项放在缓存之后：换了高亮词书，256 条缓存不能把旧的选择一直冻住。 */
    private fun preferSense(entry: CandidateTranslationEntry): CandidateTranslationEntry = entry.copy(translation = pickTranslationSense(entry.translation, WordbookHighlight::prefers))
}
