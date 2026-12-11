/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.keyboard.handwriting

import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe
import java.io.File
import java.security.MessageDigest

/** 资产指纹守卫：换模型/词库数据时识别器常量与本文件两边同步改。 */
class HandwritingModelFingerprintTest :
    StringSpec({
        "模型资产与 ZinniaRecognizer 常量指纹一致" {
            val model = File("src/main/assets/handwriting/handwriting-zh_CN.model")
            model.isFile shouldBe true
            model.length() shouldBe ZinniaRecognizer.MODEL_SIZE_BYTES
            model.sha256() shouldBe ZinniaRecognizer.MODEL_SHA256
        }

        "mmah 词库与 HanziLookupRecognizer 常量指纹一致" {
            val data = File("src/main/assets/handwriting/mmah.json")
            data.isFile shouldBe true
            data.length() shouldBe HanziLookupRecognizer.DATA_SIZE_BYTES
            data.sha256() shouldBe HanziLookupRecognizer.DATA_SHA256
        }
    })

private fun File.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
