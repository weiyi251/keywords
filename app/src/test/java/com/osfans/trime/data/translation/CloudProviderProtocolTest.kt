// SPDX-FileCopyrightText: 2026 KeyWords IME contributors
//
// SPDX-License-Identifier: GPL-3.0-or-later

package com.osfans.trime.data.translation

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.delay
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * 用户自助填密钥的两条协议：百度翻译开放平台（APP ID + 密钥做 MD5 签名，只认 GET）
 * 与 OpenAI 兼容接口（chat/completions，choices[0].message.content）。
 * 这两家的错误码风格完全不同——百度 HTTP 200 里带 error_code，OpenAI 走 HTTP 状态——
 * 所以分开守。
 */
class CloudProviderProtocolTest :
    StringSpec({
        "百度开放平台的签名是 APP ID 拼原文拼 salt 拼密钥的 MD5" {
            baiduFanyiSign("2020123400012345", "你好", "54321", "mysecretkey") shouldBe
                "29926eb8d458b8c2781791ebf7d59466"
        }

        "百度开放平台走 GET，原文百分号编码但签名用原文本身" {
            val requests = mutableListOf<TranslationHttpRequest>()
            val provider = BaiduFanyiTranslationProvider(
                appId = "2020123400012345",
                securityKey = "mysecretkey",
                transport = TranslationHttpTransport { request ->
                    requests += request
                    TranslationHttpResponse(
                        200,
                        "{\"from\":\"zh\",\"to\":\"en\",\"trans_result\":[{\"src\":\"你好\",\"dst\":\"hello\"}]}",
                    )
                },
                salt = { "54321" },
            )

            provider.translate(
                CloudTranslationRequest(listOf("你好"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Success(listOf("hello"))

            val request = requests.single()
            request.method shouldBe "GET"
            request.url shouldContain "q=%E4%BD%A0%E5%A5%BD"
            request.url shouldContain "sign=29926eb8d458b8c2781791ebf7d59466"
            // 密钥只进签名，不能出现在网址里。
            request.url shouldNotContain "mysecretkey"
        }

        "传输层认 method：GET 真的按 GET 上线，不带请求体" {
            // 百度的接口只认 GET，而传输层原来是写死 POST 的。这一条守的是 method 真的生效：
            // 若 GET 也去开输出流，JDK 会直接拒绝，整条百度链在路上就断了。
            ServerSocket(0).use { server ->
                val firstLine = AtomicReference("")
                val worker = thread(isDaemon = true, name = "baidu-fanyi-wire-server") {
                    runCatching {
                        server.accept().use { socket ->
                            firstLine.set(socket.getInputStream().bufferedReader().readLine().orEmpty())
                            socket.getOutputStream().use { stream ->
                                stream.write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray(StandardCharsets.US_ASCII))
                            }
                        }
                    }
                }

                val response = UrlConnectionTranslationTransport.execute(
                    TranslationHttpRequest(
                        url = "http://127.0.0.1:${server.localPort}/api/trans/vip/translate?q=%E4%BD%A0%E5%A5%BD",
                        body = ByteArray(0),
                        contentType = "application/x-www-form-urlencoded; charset=utf-8",
                        method = "GET",
                    ),
                )

                response.statusCode shouldBe 200
                worker.join(5_000)
                firstLine.get().startsWith("GET /api/trans/vip/translate?q=%E4%BD%A0%E5%A5%BD") shouldBe true
            }
        }

        "百度的错误码藏在 200 响应体里也要认出来" {
            val provider = BaiduFanyiTranslationProvider(
                appId = "2020123400012345",
                securityKey = "mysecretkey",
                transport = TranslationHttpTransport {
                    TranslationHttpResponse(200, "{\"error_code\":54001,\"error_msg\":\"invalid appid\"}")
                },
                salt = { "54321" },
            )

            provider.translate(
                CloudTranslationRequest(listOf("你好"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Failure(CloudTranslationResult.Failure.Kind.AUTHENTICATION)
        }

        "百度标准版限速 QPS=1，一批文本必须逐条串行发" {
            var inFlight = 0
            var maxInFlight = 0
            val provider = BaiduFanyiTranslationProvider(
                appId = "2020123400012345",
                securityKey = "mysecretkey",
                transport = TranslationHttpTransport {
                    inFlight += 1
                    maxInFlight = maxOf(maxInFlight, inFlight)
                    delay(10)
                    inFlight -= 1
                    TranslationHttpResponse(200, "{\"trans_result\":[{\"src\":\"x\",\"dst\":\"hello\"}]}")
                },
                salt = { "54321" },
            )

            provider.translate(
                CloudTranslationRequest(listOf("你好", "名字", "时间"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Success(listOf("hello", "hello", "hello"))
            // 并发发五条会从第二条开始撞 54005，整批失败后候选补全就永远不出译词。
            maxInFlight shouldBe 1
        }

        "没有 APP ID 或密钥时一个请求都不发" {
            var requestCount = 0
            val provider = BaiduFanyiTranslationProvider(
                appId = "2020123400012345",
                securityKey = "",
                transport = TranslationHttpTransport {
                    requestCount += 1
                    TranslationHttpResponse(200, "{}")
                },
            )

            provider.translate(
                CloudTranslationRequest(listOf("你好"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Failure(CloudTranslationResult.Failure.Kind.NOT_CONFIGURED)
            requestCount shouldBe 0
        }

        "接口地址填根路径或填完整路径都行" {
            openAiCompletionsUrl("https://api.openai.com/v1") shouldBe
                "https://api.openai.com/v1/chat/completions"
            openAiCompletionsUrl("https://gw.internal/v1/chat/completions/") shouldBe
                "https://gw.internal/v1/chat/completions"
        }

        "OpenAI 兼容接口带上模型名与提问，取回 choices 里的 content" {
            val requests = mutableListOf<TranslationHttpRequest>()
            val provider = OpenAiCompatibleTranslationProvider(
                endpoint = "https://api.openai.com/v1",
                apiKey = "sk-test",
                model = "gpt-4o-mini",
                transport = TranslationHttpTransport { request ->
                    requests += request
                    TranslationHttpResponse(
                        200,
                        "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"hello\"}}]}",
                    )
                },
                allowLoopbackHttp = false,
            )

            provider.translate(
                CloudTranslationRequest(listOf("你好"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Success(listOf("hello"))

            val request = requests.single()
            request.method shouldBe "POST"
            request.headers["Authorization"] shouldBe "Bearer sk-test"
            val body = request.body.decodeToString()
            body shouldContain "\"model\":\"gpt-4o-mini\""
            body shouldContain "\"role\":\"user\""
            (request.url.contains("sk-test")) shouldBe false
        }

        "模型把答案写成多行或套引号时收成一行纯文本" {
            condenseTranslationAnswer("翻译：\n\"make a bed\"\n\n补充说明：口语说法") shouldBe "make a bed"
            condenseTranslationAnswer("「睡觉」") shouldBe "睡觉"
            condenseTranslationAnswer("   ") shouldBe ""
        }

        "OpenAI 的错误按 HTTP 状态分：密钥不对与模型名不对是两回事" {
            val authOnly = OpenAiCompatibleTranslationProvider(
                endpoint = "https://api.openai.com/v1",
                apiKey = "sk-test",
                model = "gpt-4o-mini",
                transport = TranslationHttpTransport { TranslationHttpResponse(401, "{}") },
                allowLoopbackHttp = false,
            )
            val badModel = OpenAiCompatibleTranslationProvider(
                endpoint = "https://api.openai.com/v1",
                apiKey = "sk-test",
                model = "nope",
                transport = TranslationHttpTransport {
                    TranslationHttpResponse(400, "{\"error\":{\"message\":\"model not found\"}}")
                },
                allowLoopbackHttp = false,
            )

            authOnly.translate(
                CloudTranslationRequest(listOf("你好"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Failure(CloudTranslationResult.Failure.Kind.AUTHENTICATION)
            badModel.translate(
                CloudTranslationRequest(listOf("你好"), TranslationPurpose.CANDIDATE),
            ) shouldBe CloudTranslationResult.Failure(CloudTranslationResult.Failure.Kind.INVALID_REQUEST)
        }
    })
