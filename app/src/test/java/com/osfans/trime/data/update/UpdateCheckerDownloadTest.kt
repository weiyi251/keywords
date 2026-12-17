/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.update

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest

/**
 * 应用内更新下载（2026-12-17 优化）的行为测试。
 *
 * 首选 GitHub 直链（browser_download_url），失败或校验不通过时回退到 api.github.com
 * 资产接口；进度只在百分比变化时上报，且最终必须校验 sha256。
 */
class UpdateCheckerDownloadTest :
    StringSpec({
        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        fun tempDir(): File = Files.createTempDirectory("update-test-").toFile()

        fun serve(
            handler: (HttpExchange) -> Unit,
        ): HttpServer =
            HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
                createContext("/") { exchange ->
                    try {
                        handler(exchange)
                    } finally {
                        exchange.close()
                    }
                }
                start()
            }

        fun respondBytes(
            exchange: HttpExchange,
            bytes: ByteArray,
        ) {
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }

        "直链下载成功并按百分比变化上报进度" {
            val payload = ByteArray(300_000) { (it * 31 + 7).toByte() }
            val server = serve { exchange -> respondBytes(exchange, payload) }
            val dir = tempDir()
            try {
                val url = "http://127.0.0.1:${server.address.port}/direct.apk"
                val target = File(dir, "update.apk")
                val progress = mutableListOf<Int>()
                runBlocking {
                    UpdateChecker.downloadToFile(
                        target = target,
                        info =
                            UpdateChecker.UpdateInfo(
                                version = "v0.1.0-preview",
                                notes = "",
                                pageUrl = "",
                                downloadUrl = url,
                                size = payload.size.toLong(),
                                sha256 = sha256(payload),
                                updatedAt = 0L,
                            ),
                        onProgress = { progress += it },
                    )
                }
                target.readBytes() shouldBe payload
                progress.shouldNotBeEmpty()
                progress.first() shouldBe 0
                progress.last() shouldBe 100
                progress shouldBe progress.distinct()
                progress shouldBe progress.sorted()
            } finally {
                server.stop(0)
                dir.deleteRecursively()
            }
        }

        "直链不可用时回退到备用地址" {
            // 先占一个端口再关掉，保证连接立即被拒绝，模拟直连 github.com 不通。
            val deadPort =
                java.net.ServerSocket(0).use { it.localPort }
            val payload = ByteArray(128_000) { (it * 13).toByte() }
            val fallbackServer = serve { exchange -> respondBytes(exchange, payload) }
            val dir = tempDir()
            try {
                val fallbackUrl = "http://127.0.0.1:${fallbackServer.address.port}/api.apk"
                val target = File(dir, "update.apk")
                runBlocking {
                    UpdateChecker.downloadToFile(
                        target = target,
                        info =
                            UpdateChecker.UpdateInfo(
                                version = "v0.1.0-preview",
                                notes = "",
                                pageUrl = "",
                                downloadUrl = "http://127.0.0.1:$deadPort/direct.apk",
                                size = payload.size.toLong(),
                                sha256 = sha256(payload),
                                updatedAt = 0L,
                                fallbackUrl = fallbackUrl,
                            ),
                    )
                }
                target.readBytes() shouldBe payload
            } finally {
                fallbackServer.stop(0)
                dir.deleteRecursively()
            }
        }

        "直链下载内容校验失败时删除文件并回退" {
            val wrong = ByteArray(64_000) { 1 }
            val payload = ByteArray(64_000) { 2 }
            val directServer = serve { exchange -> respondBytes(exchange, wrong) }
            val fallbackServer = serve { exchange -> respondBytes(exchange, payload) }
            val dir = tempDir()
            try {
                val target = File(dir, "update.apk")
                runBlocking {
                    UpdateChecker.downloadToFile(
                        target = target,
                        info =
                            UpdateChecker.UpdateInfo(
                                version = "v0.1.0-preview",
                                notes = "",
                                pageUrl = "",
                                downloadUrl = "http://127.0.0.1:${directServer.address.port}/wrong.apk",
                                size = payload.size.toLong(),
                                sha256 = sha256(payload),
                                updatedAt = 0L,
                                fallbackUrl = "http://127.0.0.1:${fallbackServer.address.port}/ok.apk",
                            ),
                    )
                }
                target.readBytes() shouldBe payload
            } finally {
                directServer.stop(0)
                fallbackServer.stop(0)
                dir.deleteRecursively()
            }
        }

        "所有地址都校验失败时报错并删除残留文件" {
            val wrong = ByteArray(32_000) { 3 }
            val payload = ByteArray(32_000) { 4 }
            val server = serve { exchange -> respondBytes(exchange, wrong) }
            val dir = tempDir()
            try {
                val target = File(dir, "update.apk")
                val error =
                    shouldThrow<IllegalStateException> {
                        runBlocking {
                            UpdateChecker.downloadToFile(
                                target = target,
                                info =
                                    UpdateChecker.UpdateInfo(
                                        version = "v0.1.0-preview",
                                        notes = "",
                                        pageUrl = "",
                                        downloadUrl = "http://127.0.0.1:${server.address.port}/wrong.apk",
                                        size = payload.size.toLong(),
                                        sha256 = sha256(payload),
                                        updatedAt = 0L,
                                    ),
                            )
                        }
                    }
                error.message.orEmpty() shouldContain "下载校验失败"
                target.exists() shouldBe false
                dir.listFiles().orEmpty().shouldBeEmpty()
            } finally {
                server.stop(0)
                dir.deleteRecursively()
            }
        }
    })
