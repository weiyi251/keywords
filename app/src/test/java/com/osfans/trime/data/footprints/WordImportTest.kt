package com.osfans.trime.data.footprints

import io.kotest.core.spec.style.StringSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

class WordImportTest :
    StringSpec({
        "csv preserves quoted punctuation and multiline meanings" {
            val p = WordImport.preview("\uFEFFenglish,chinese,phonetic\r\nhello,\"你好,朋友\n问候\",həˈləʊ\r\nworld,\"世界\"\"天地\",\r\n")
            assertEquals(2, p.words.size)
            assertEquals("你好,朋友\n问候", p.words[0].chinese)
            assertEquals("世界\"天地", p.words[1].chinese)
        }
        "normalised duplicates and invalid lines are explicit" {
            val p = WordImport.preview("hello,你好\nHELLO,你好\n123,错误\nworld,\n")
            assertEquals(1, p.words.size)
            assertEquals(1, p.duplicates)
            assertEquals(listOf(3, 4), p.issues.map { it.line })
        }
        "paste order and long meanings respect learning limits" {
            val p = WordImport.preview("中文\t英文\n${"长".repeat(512)}\thello", '\t', true)
            assertEquals(1, p.words.size)
            assertEquals(1, WordImport.preview("hello,${"长".repeat(513)}").issues.size)
            assertEquals(1, WordImport.preview("${"a".repeat(33)},词").issues.size)
        }
        "malformed quotes and invalid UTF8 fail the whole file" {
            for (s in listOf("hello,\"你好", "he\"llo,你好", "hello,\"你好\"x")) assertTrue(runCatching { WordImport.preview(s) }.isFailure)
            assertTrue(runCatching { WordImport.read(byteArrayOf(0xc3.toByte(), 0x28).inputStream()) }.isFailure)
        }
        "record and byte limits fail before import" {
            assertTrue(runCatching { WordImport.preview("a,甲\n".repeat(100001)) }.isFailure)
            assertTrue(runCatching { WordImport.read(ByteArray(LEARNING_BACKUP_LIMIT + 1).inputStream()) }.isFailure)
        }
    })
