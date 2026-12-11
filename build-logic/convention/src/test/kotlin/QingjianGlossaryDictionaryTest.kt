// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 校验 tools/glossary_to_hhdict.py 从青简释义表生成的 .hhdict。
 *
 * 这个测试存在的意义：Python 脚本手写了 Kotlin 侧的二进制布局，
 * 一旦布局漂移，读端 mmap + 二分查找会静默返回空结果而不是报错。
 * 这里用读端同一套不变量（magic / 版本 / 偏移越界 / key 严格有序）做交叉校验。
 */
class QingjianGlossaryDictionaryTest :
    StringSpec({
        // 这个测试跑在 :build-logic:convention 模块里，工作目录不是 app/，
        // 所以从 user.dir 往上找仓库根，不能直接用 app 的相对路径。
        val repositoryRoot = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }
            .first { File(it, "app/build.gradle.kts").isFile }
        val dictionary =
            repositoryRoot.resolve("app/build/generated/assets/qingjian-glossary/bilingual_qingjian_en.hhdict")

        "generated dictionary satisfies every invariant the reader checks" {
            dictionary.exists() shouldBe true

            val bytes = dictionary.readBytes()
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

            val magic = ByteArray(8).also(buffer::get)
            magic.contentEquals(byteArrayOf(72, 72, 68, 73, 67, 84, 50, 0)) shouldBe true
            buffer.int shouldBe 2

            val releaseLength = buffer.int
            val entryCount = buffer.int
            val indexOffset = buffer.int
            val dataOffset = buffer.int

            entryCount shouldBeGreaterThan 200_000
            (releaseLength in 1..256) shouldBe true
            indexOffset shouldBe 8 + Int.SIZE_BYTES * 5 + releaseLength
            dataOffset shouldBe indexOffset + entryCount * 24
            (dataOffset <= bytes.size) shouldBe true

            val release = ByteArray(releaseLength).also(buffer::get).decodeToString()
            release.startsWith("qingjian-") shouldBe true

            var previousKey: String? = null
            var withPhonetic = 0
            var withSecondSense = 0
            repeat(entryCount) { index ->
                val record = indexOffset + index * 24
                val keyOffset = buffer.getInt(record)
                val keyLength = buffer.getInt(record + 4)
                val translationOffset = buffer.getInt(record + 8)
                val translationLength = buffer.getInt(record + 12)
                val phoneticOffset = buffer.getInt(record + 16)
                val phoneticLength = buffer.getInt(record + 20)

                listOf(keyOffset to keyLength, translationOffset to translationLength, phoneticOffset to phoneticLength)
                    .forEach { (offset, length) ->
                        (offset >= 0 && length >= 0) shouldBe true
                        (dataOffset.toLong() + offset + length <= bytes.size.toLong()) shouldBe true
                    }

                val key = readUtf8(bytes, dataOffset + keyOffset, keyLength)
                val translation = readUtf8(bytes, dataOffset + translationOffset, translationLength)

                key.isNotEmpty() shouldBe true
                translation.isNotEmpty() shouldBe true
                // 一个中文词可以并存第二个英文说法（单元分隔符分隔），展示端按高亮词书择一。
                // 这里逐义项校验，并至少要求出现过一次合并，否则说明第三列又被整列丢掉了。
                val senses = translation.split(SENSE_SEPARATOR)
                (senses.size in 1..2) shouldBe true
                if (senses.size == 2) withSecondSense++
                senses.forEach { sense ->
                    // 词性前缀按原文保留，展示层负责拆分；这里校验前缀写法可解析且正文非空
                    TRANSLATION_WITH_POS.find(sense)?.let { match ->
                        (match.groupValues[1].removeSuffix(".") in POS_WORDS) shouldBe true
                        match.groupValues[2].isNotBlank() shouldBe true
                    }
                }
                if (phoneticLength > 0) withPhonetic++

                // 读端加载时要求 key 严格递增，否则 validateRecords 会直接拒绝整个词典
                previousKey?.let { (compareUtf8(it, key) < 0) shouldBe true }
                previousKey = key
            }
            // 青简释义表不带英文音标，音标统一走 ipa-dict 二次补全
            withPhonetic shouldBe 0
            // 英文表约 4% 的行带第二个英文说法；一条都没有就是生成脚本把第三列整列丢了
            withSecondSense shouldBeGreaterThan 0
        }

        "生成目录里只应该有 en 一本词典（回归守卫，2026-10-16）" {
            // 西语/日语支持已于 50a7439 删除，但它们的产物留在 build 目录里，
            // 被 addGeneratedSourceDirectory 整体当作 assets 打进 APK——实测白占 21.31 MB，
            // 而所有单测只 load en、verify_apk.py 只查 en，谁都不会报警。
            // 这条断言就是那个缺失的报警器：语言清单一变，这里必须跟着变。
            val generatedDir = repositoryRoot.resolve("app/build/generated/assets/qingjian-glossary")
            if (generatedDir.isDirectory) {
                val dictionaries = generatedDir.listFiles { file -> file.extension == "hhdict" }
                    ?.map { it.name }
                    ?.sorted()
                    .orEmpty()
                dictionaries shouldBe listOf("bilingual_qingjian_en.hhdict")
            }
        }
    })

/** 与 Python 生成脚本的 SENSE_SEPARATOR、读端的 TRANSLATION_SENSE_SEPARATOR 同一个字符（ASCII 0x1f）。 */
private val SENSE_SEPARATOR: Char = 31.toChar()

private val TRANSLATION_WITH_POS = Regex("^([a-z]{1,6}\\.)\\s+(.+)$")

// 与读端 TranslationParts.TRANSLATION_POS_WORDS 同一份白名单；phr / m / part 是青简表里实际出现的写法
private val POS_WORDS =
    setOf("n", "v", "vi", "vt", "adj", "adv", "prep", "conj", "pron", "int", "num", "art", "aux", "det", "abbr", "phr", "m", "part")

private fun readUtf8(bytes: ByteArray, offset: Int, length: Int): String {
    val slice = ByteArray(length)
    System.arraycopy(bytes, offset, slice, 0, length)
    return slice.decodeToString()
}

private fun compareUtf8(left: String, right: String): Int {
    val leftBytes = left.toByteArray(Charsets.UTF_8)
    val rightBytes = right.toByteArray(Charsets.UTF_8)
    val common = minOf(leftBytes.size, rightBytes.size)
    for (index in 0 until common) {
        val comparison = (leftBytes[index].toInt() and 0xff).compareTo(rightBytes[index].toInt() and 0xff)
        if (comparison != 0) return comparison
    }
    return leftBytes.size.compareTo(rightBytes.size)
}
