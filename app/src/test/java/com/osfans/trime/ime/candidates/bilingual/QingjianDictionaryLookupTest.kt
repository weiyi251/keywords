// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.ime.candidates.bilingual

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 直接对真实生成的三本青简词典做端到端校验。
 *
 * 存在的理由：以前只能靠装到手机上才能确认「译词能不能查出来」，
 * 反馈环路是「改代码 → 构建 1 分钟 → 装机 → 敲字 → 看」，一轮十几分钟。
 * 这里跑的是**生产同一份读端代码**，改完词典数据后十几秒就能知道对不对。
 *
 * 覆盖两类过去会静默失败的问题：
 * 1. release 段不匹配 → 读端 require 失败 → load() 吞掉异常 → 空字典（译词全没了）
 * 2. 某个词查不到 → 候选栏空白，但构建日志一切正常
 *
 * 关于 release：读端原先硬编码只接受 CC-CEDICT 的 "2026-08-24"，
 * 而青简词典写的是 "qingjian-2026-09-05-en"，会被拒。
 * 所以本测试的「加载不失败」这条断言本身就是 release 兼容性的回归防护。
 */
class QingjianDictionaryLookupTest :
    StringSpec({
        // 工作目录是 app/，词典由 :app:generateQingjianGlossary 生成到 build/generated 下
        val dictionaryDir = File("build/generated/assets/qingjian-glossary")

        fun load(name: String): Pair<CandidateTranslationRepository, Int> {
            val file = File(dictionaryDir, name)
            var failure: Throwable? = null
            var entryCount = 0
            val repository =
                BinaryCandidateTranslationRepository.load(
                    onFailure = { failure = it },
                    bufferProvider = {
                        val bytes = file.readBytes()
                        // 这个格式是小端序；ByteBuffer.wrap 默认大端，
                        // 不显式设 LITTLE_ENDIAN 会把条目数读成负数。
                        // 产品代码里 create() 是设了的，这里读头部供断言用，也要设。
                        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                        entryCount = header.getInt(16)
                        ByteBuffer.wrap(bytes)
                    },
                )
            // load() 会把异常吞掉并降级成空实现，所以必须显式断言「没失败过」。
            // 没有这条断言，词典损坏时只表现为「查什么都返回 null」，极难定位。
            // 注意要把诊断信息放在断言**之前**：断言抛出后后面的 println 不会执行。
            failure?.let { error ->
                throw AssertionError("[$name] 加载失败：${error.message}", error)
            }
            return repository to entryCount
        }

        "青简英语词典能被读端加载并查到常用词" {
            val (repository, entryCount) = load("bilingual_qingjian_en.hhdict")
            (entryCount > 200_000) shouldBe true
            println("英语词典 $entryCount 条")

            // 候选栏最常出现的词，覆盖不同长度
            listOf("你好", "中国", "学习", "输入法", "电脑", "天气").forEach { key ->
                val entry = repository.lookup(key)
                (entry != null) shouldBe true
                if (entry == null) {
                    println("  「$key」查不到译词")
                } else {
                    (entry.translation.isNotBlank()) shouldBe true
                }
            }
        }

        "未收录的词返回 null 而不是抛异常" {
            val (repository, _) = load("bilingual_qingjian_en.hhdict")
            // 候选栏会拿各种组合去查，查不到必须是 null，否则会崩候选栏
            repository.lookup("䶮䴗䵹龘鱻麤靐") shouldBe null
            repository.lookup("") shouldBe null
        }

        "二分查找在真实词典上足够快" {
            val (repository, _) = load("bilingual_qingjian_en.hhdict")
            val keys = listOf("你好", "中国", "学习", "天气", "电脑", "输入法", "时间", "问题")
            // 预热，避免把 JIT 编译时间算进去
            repeat(2000) { index -> repository.lookup(keys[index % keys.size]) }

            val started = System.nanoTime()
            repeat(20_000) { index -> repository.lookup(keys[index % keys.size]) }
            val elapsedMs = (System.nanoTime() - started) / 1_000_000
            println("2 万次查找耗时 ${elapsedMs}ms（平均 ${elapsedMs / 20.0} 微秒/次）")
            // 实际是亚微秒级；给足余量，只在「退化成线性扫描」时才失败
            (elapsedMs < 20_000) shouldBe true
        }

        "抽查词典源数据里的词应能查到" {
            val (repository, _) = load("bilingual_qingjian_en.hhdict")
            val source = File("dictionary/qingjian-glossary/glossary-en.tsv")
            if (source.isFile) {
                val candidates =
                    source
                        .readLines()
                        .asSequence()
                        .filter { it.isNotBlank() && !it.startsWith("#") }
                        .map { it.substringBefore('\t') }
                        .filter { it.isNotBlank() }
                        .take(200)
                        .toList()

                val missing = candidates.filter { repository.lookup(it) == null }
                println("抽查 ${candidates.size} 词，缺失 ${missing.size} 个")
                if (missing.isNotEmpty()) {
                    println("  缺失示例：${missing.take(10)}")
                }
                // 允许少量缺失（源数据里的怪词会被生成端过滤），超过 10% 就是有问题
                (missing.size <= candidates.size / 10) shouldBe true
            } else {
                println("源数据不在，跳过抽查")
            }
        }
    })
