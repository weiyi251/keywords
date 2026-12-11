/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.base

import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

internal fun pinyinCorrectionSha256(content: String): String = MessageDigest
    .getInstance("SHA-256")
    .digest(content.toByteArray(StandardCharsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

internal fun isManagedPinyinCorrectionConfig(
    content: String,
    storedManagedHash: String,
): Boolean {
    val normalized = content.trim().replace("\r\n", "\n")
    val knownPatches = listOf(
        LEGACY_SIMPLIFIED_SCHEMA_CUSTOM_PATCH,
        BRANDED_SIMPLIFIED_SCHEMA_CUSTOM_PATCH,
        LEGACY_DICTIONARY_SCHEMA_CUSTOM_PATCH,
        SIMPLIFIED_SCHEMA_CUSTOM_PATCH,
    ).map { it.trimIndent().trim().replace("\r\n", "\n") }
    return normalized in knownPatches ||
        storedManagedHash.isNotBlank() && pinyinCorrectionSha256(normalized) == storedManagedHash
}

internal fun isManagedPinyinCorrectionConfig(
    configFile: File,
    storedManagedHash: String,
): Boolean = !configFile.isFile || isManagedPinyinCorrectionConfig(
    configFile.readText(StandardCharsets.UTF_8),
    storedManagedHash,
)
