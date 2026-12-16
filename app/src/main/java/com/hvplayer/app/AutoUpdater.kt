package com.hvplayer.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Self-update from GitHub Releases (waseemchuhan676-spec/hv-player).
 *
 * Flow: check latest release -> if newer, download the APK in the
 * background with progress -> launch the system installer.
 *
 * Honest Android limit: a non-Play app CANNOT install silently.
 * The user taps "Install" once in the system dialog (and once
 * allows "install unknown apps" for HV Player). Everything else
 * is automatic. Same permanent signing key => installs over the
 * old version, settings/resume kept.
 */
object AutoUpdater {

    private const val API =
        "https://api.github.com/repos/waseemchuhan676-spec/hv-player/releases/latest"

    data class Release(val version: String, val apkUrl: String, val notes: String)

    /** Compare dotted versions; true if [remote] > [local]. */
    fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v")
            .split(".").map { it.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val r = parts(remote); val l = parts(local)
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }; val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    /** Blocking network call — run on IO dispatcher. Null on any failure. */
    fun fetchLatest(): Release? = try {
        val conn = (URL(API).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000; readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "HVPlayer")
        }
        if (conn.responseCode != 200) null else {
            val json = JSONObject(conn.inputStream.bufferedReader().readText())
            val tag = json.optString("tag_name").removePrefix("v")
            val assets = json.optJSONArray("assets")
            var apk: String? = null
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", true)) {
                    apk = a.optString("browser_download_url"); break
                }
            }
            if (tag.isBlank() || apk.isNullOrBlank()) null
            else Release(tag, apk, json.optString("body"))
        }
    } catch (e: Exception) { null }

    /**
     * Blocking download to cacheDir/updates with 0-100 progress.
     * Returns the file, or null on failure.
     */
    fun download(ctx: Context, url: String, onProgress: (Int) -> Unit): File? = try {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        val out = File(dir, "hvplayer-update.apk")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "HVPlayer")
        }
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            out.outputStream().use { output ->
                val buf = ByteArray(64 * 1024); var done = 0L; var lastPct = -1
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    output.write(buf, 0, n); done += n
                    if (total > 0) {
                        val pct = (done * 100 / total).toInt()
                        if (pct != lastPct) { lastPct = pct; onProgress(pct) }
                    }
                }
            }
        }
        if (out.length() > 100_000) out else null
    } catch (e: Exception) { null }

    /** True if Android will let us launch the installer directly. */
    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /** Open the system "install unknown apps" screen for HV Player. */
    fun openInstallPermission(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${ctx.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Launch system installer — user taps Install once. */
    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    }
}
