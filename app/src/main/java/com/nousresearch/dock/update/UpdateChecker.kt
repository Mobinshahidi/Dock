package com.nousresearch.dock.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * In-app updater.
 *
 * Checks GitHub Releases for a newer version and downloads the release APK.
 * The only network use in the whole app: one HTTPS GET to
 * api.github.com/repos/Mobinshahidi/Dock/releases/latest — no identifiers,
 * no version, no device info are sent (GitHub sees the IP like any HTTPS
 * site does). Unauthenticated GitHub API allows 60 requests/hour/IP.
 *
 * Installation hands the APK to the system installer; Android verifies the
 * APK's signature matches the installed app, so a tampered file cannot
 * replace the install. Silent install is not possible by platform design —
 * the user confirms the system dialog.
 */
object UpdateChecker {

    data class Release(
        val tag: String,
        val apkUrl: String,
        val notes: String,
        val publishedAt: String
    )

    private const val API_URL = "https://api.github.com/repos/Mobinshahidi/Dock/releases/latest"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    private val executor = Executors.newSingleThreadExecutor()

    /** Installed versionName, e.g. "1.0.1". */
    fun currentVersion(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    /**
     * True when [latest] (e.g. "v1.0.2") is a newer release than [current]
     * (e.g. "1.0.1"). Non-numeric segments count as 0; a malformed tag is
     * never newer.
     */
    fun isNewer(latest: String, current: String): Boolean {
        val l = parseVersion(latest) ?: return false
        val c = parseVersion(current) ?: return false
        for (i in 0 until maxOf(l.size, c.size)) {
            val lv = l.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (lv != cv) return lv > cv
        }
        return false
    }

    private fun parseVersion(v: String): List<Int>? {
        val cleaned = v.trim().removePrefix("v").removePrefix("V")
        if (cleaned.isEmpty()) return null
        val parts = cleaned.split(".", "-", "+").map { it.toIntOrNull() ?: 0 }
        return parts
    }

    /** Fetch the latest release on a background thread. Callback runs on that thread. */
    fun check(callback: (Result<Release>) -> Unit) {
        executor.execute {
            callback(runCatching { fetchLatest() })
        }
    }

    private fun fetchLatest(): Release {
        val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "Dock-Updater")
        }
        try {
            val code = conn.responseCode
            if (code != 200) throw IOException("HTTP $code")
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            return parseRelease(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseRelease(json: String): Release {
        val o = JSONObject(json)
        val tag = o.optString("tag_name", "")
        if (tag.isEmpty()) throw IOException("no tag_name")
        val notes = o.optString("body", "")
        val publishedAt = o.optString("published_at", "")
        val assets = o.optJSONArray("assets") ?: throw IOException("no assets")
        var apkUrl = ""
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            if (asset.optString("name", "").endsWith(".apk")) {
                apkUrl = asset.optString("browser_download_url", "")
                break
            }
        }
        if (apkUrl.isEmpty()) throw IOException("no apk asset")
        return Release(tag, apkUrl, notes, publishedAt)
    }

    /**
     * Download the APK to [dest] on a background thread, reporting percent
     * progress (or -1 when the length is unknown). Callback runs on that thread.
     */
    fun download(
        release: Release,
        dest: File,
        onProgress: (percent: Int) -> Unit,
        callback: (Result<File>) -> Unit
    ) {
        executor.execute {
            callback(runCatching {
                dest.parentFile?.mkdirs()
                val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", "Dock-Updater")
                    instanceFollowRedirects = true
                }
                try {
                    val code = conn.responseCode
                    if (code != 200) throw IOException("HTTP $code")
                    val total = conn.contentLength.toLong()
                    conn.inputStream.use { input ->
                        dest.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var written = 0L
                            var lastPercent = -2
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                written += n
                                if (total > 0) {
                                    val pct = (written * 100 / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPercent) {
                                        lastPercent = pct
                                        onProgress(pct)
                                    }
                                }
                            }
                        }
                    }
                    if (dest.length() <= 0) throw IOException("empty download")
                    dest
                } finally {
                    conn.disconnect()
                }
            })
        }
    }

    /**
     * Intent that asks the system installer to install [apk]. The OS checks
     * that the APK is signed with the same key as the installed app.
     */
    fun installIntent(context: Context, apk: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", apk
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
