/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.data.update

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * 应用内检查 / 下载更新（2026-12-12）。
 *
 * 只认 GitHub 上 `weiyi251/keywords` 的 latest release，取其中第一个 `.apk` 资产。
 * 版本判断不用 tag（预览版 tag 固定是 `v0.1.0-preview`），改比资产的 `updated_at`
 * 与本机安装时间：远端比本机新 1 分钟以上才提示，避免刚装完又提示更新。
 *
 * 下载后用资产自带的 `digest`（GitHub 现在会给 sha256）校验，再交给系统安装器。
 * 不在这里静默安装：Android 8+ 必须由用户确认「安装未知应用」，我们只负责把 APK 交过去。
 */
internal object UpdateChecker {
    // 不能用 GitHub 的 latest 接口：预览版标了 prerelease，latest 会直接 404。
    // tag 固定是 v0.1.0-preview，每次发版移动它，取这里最稳。
    private const val API = "https://api.github.com/repos/weiyi251/keywords/releases/tags/v0.1.0-preview"
    private const val USER_AGENT = "KeyWords-IME"
    private const val CONNECT_TIMEOUT = 12_000
    private const val READ_TIMEOUT = 20_000

    data class UpdateInfo(
        val version: String,
        val notes: String,
        val pageUrl: String,
        val downloadUrl: String,
        val size: Long,
        val sha256: String?,
        val updatedAt: Long,
        /** api.github.com 资产接口地址，仅在直链失败时回退。 */
        val fallbackUrl: String = "",
    )

    private const val REPO = "weiyi251/keywords"

    suspend fun check(): Result<UpdateInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = open(API, "application/vnd.github+json")
                try {
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                        error("HTTP ${conn.responseCode}")
                    }
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    parseRelease(json)
                } finally {
                    conn.disconnect()
                }
            }.onFailure { Timber.w(it, "UpdateChecker: check failed") }
        }

    internal fun parseRelease(json: JSONObject): UpdateInfo {
        val assets = json.getJSONArray("assets")
        var apk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val candidate = assets.getJSONObject(i)
            if (candidate.optString("name").endsWith(".apk")) {
                apk = candidate
                break
            }
        }
        val asset = requireNotNull(apk) { "release 中没有 APK" }
        // 2026-12-17：优先用 release 给的 github.com 直链（browser_download_url），
        // 实测应用内直接走 API 资产接口更慢；部分网络只通 api 域名，保留它作回退。
        val assetId = asset.optLong("id")
        val apiUrl = "https://api.github.com/repos/$REPO/releases/assets/$assetId"
        val directUrl = asset.optString("browser_download_url").ifBlank { apiUrl }
        return UpdateInfo(
            version = json.optString("tag_name"),
            notes = json.optString("body"),
            pageUrl = json.optString("html_url"),
            downloadUrl = directUrl,
            size = asset.optLong("size"),
            sha256 = asset.optString("digest").removePrefix("sha256:").takeIf { it.isNotEmpty() },
            updatedAt = parseIso(asset.optString("updated_at")),
            fallbackUrl = if (directUrl != apiUrl) apiUrl else "",
        )
    }

    /** 远端资产比本机安装时间新 1 分钟以上，才算有更新。 */
    @Suppress("DEPRECATION")
    fun isUpdateAvailable(
        context: Context,
        info: UpdateInfo,
    ): Boolean {
        if (info.updatedAt <= 0L) return false
        val installedAt = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        return info.updatedAt > installedAt + 60_000L
    }

    /** 下载到 cacheDir/update.apk；有 sha256 时必须校验通过。 */
    suspend fun download(
        context: Context,
        info: UpdateInfo,
        onProgress: (Int) -> Unit = {},
    ): File =
        withContext(Dispatchers.IO) {
            downloadToFile(File(context.cacheDir, "update.apk"), info, onProgress)
        }

    /**
     * 先走直链，失败或 sha256 校验不通过就删除残留并换下一个地址重试。
     * 进度只在百分比变化时回调，避免 86MB 包每读 64KB 就往主线程 post 一次。
     */
    internal fun downloadToFile(
        target: File,
        info: UpdateInfo,
        onProgress: (Int) -> Unit = {},
    ): File {
        if (target.exists()) target.delete()
        val urls = listOf(info.downloadUrl, info.fallbackUrl).filter { it.isNotBlank() }.distinct()
        var lastError: Throwable? = null
        for (url in urls) {
            try {
                target.delete()
                downloadFrom(url, target, info.size, onProgress)
                info.sha256?.let { expected ->
                    val actual = sha256(target)
                    if (!actual.equals(expected, ignoreCase = true)) {
                        error("下载校验失败")
                    }
                }
                return target
            } catch (e: CancellationException) {
                target.delete()
                throw e
            } catch (e: Exception) {
                target.delete()
                lastError = e
                Timber.w(e, "UpdateChecker: download failed via $url")
            }
        }
        throw lastError ?: error("没有可用的下载地址")
    }

    private fun downloadFrom(
        url: String,
        target: File,
        expectedSize: Long,
        onProgress: (Int) -> Unit,
    ) {
        // 只有 api.github.com 的资产接口要求 Accept: application/octet-stream；
        // github.com 直链按浏览器下载习惯发 */*。
        val accept =
            if (url.startsWith("https://api.github.com/")) {
                "application/octet-stream"
            } else {
                "*/*"
            }
        val conn = open(url, accept)
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            // contentLengthLong 是 API 24；minSdk 23，用 int 版本。
            val total = conn.contentLength.toLong().takeIf { it > 0 } ?: expectedSize
            var readTotal = 0L
            var lastPercent = -1
            fun reportProgress() {
                if (total <= 0) return
                val percent = (readTotal * 100 / total).toInt().coerceIn(0, 100)
                if (percent != lastPercent) {
                    lastPercent = percent
                    onProgress(percent)
                }
            }
            reportProgress()
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        readTotal += count
                        reportProgress()
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    /** 交给系统安装器；调用方负责把失败反馈给用户。 */
    fun install(
        context: Context,
        apk: File,
    ) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    private fun open(
        url: String,
        accept: String,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", USER_AGENT)
        }

    private fun parseIso(raw: String): Long {
        if (raw.isBlank()) return 0L
        val patterns =
            listOf(
                "yyyy-MM-dd'T'HH:mm:ss'Z'",
                "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            )
        for (pattern in patterns) {
            val parsed =
                runCatching {
                    SimpleDateFormat(pattern, Locale.US)
                        .apply { timeZone = TimeZone.getTimeZone("UTC") }
                        .parse(raw)
                        ?.time
                }.getOrNull()
            if (parsed != null) return parsed
        }
        return 0L
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
