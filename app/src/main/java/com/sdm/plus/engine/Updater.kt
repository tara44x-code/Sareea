package com.sdm.plus.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.sdm.plus.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Online update from the GitHub releases of this app:
 * checks the newest build, downloads the APK for this phone's CPU and opens Android's installer.
 * It installs over the current app (no uninstall) as long as both are signed with the same key.
 */
object Updater {
    const val REPO = "tara44x-code/Sareea"

    data class Release(
        val tag: String,
        val build: Int,
        val name: String,
        val notes: String,
        val apkUrl: String,
        val size: Long,
        val page: String,
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Build number of this copy (the GitHub build it came from; 0 = built by hand). */
    val currentBuild: Int get() = BuildConfig.BUILD_NUMBER

    /** "v4.3.34" → 34 */
    private fun buildOf(tag: String): Int = tag.substringAfterLast('.').filter { it.isDigit() }.toIntOrNull() ?: 0

    /** Which APK fits this phone. */
    private fun assetFor(names: List<String>): String? {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val want = when {
            abi.startsWith("arm64") -> "arm64"
            abi.startsWith("armeabi") -> "arm32"
            abi.startsWith("x86_64") -> "x86_64"
            else -> "arm64"
        }
        return names.firstOrNull { it.endsWith(".apk") && it.contains(want) }
            ?: names.firstOrNull { it.endsWith(".apk") && it.contains("arm64") }
    }

    /** Newest release, or null if this copy is already the newest. Network: call off the main thread. */
    fun check(): Release? {
        val req = Request.Builder()
            .url("https://api.github.com/repos/$REPO/releases/latest")
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "SDM-plus-updater")
            .build()
        val json = client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("GitHub ${r.code}")
            r.body?.string().orEmpty()
        }
        val o = JSONObject(json)
        val tag = o.optString("tag_name")
        val build = buildOf(tag)
        if (build <= currentBuild) return null
        val assets = o.optJSONArray("assets") ?: return null
        val list = (0 until assets.length()).mapNotNull { assets.optJSONObject(it) }
        val name = assetFor(list.map { it.optString("name") }) ?: return null
        val a = list.first { it.optString("name") == name }
        return Release(
            tag = tag,
            build = build,
            name = o.optString("name").ifBlank { tag },
            notes = o.optString("body"),
            apkUrl = a.optString("browser_download_url"),
            size = a.optLong("size"),
            page = o.optString("html_url"),
        )
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "update").apply { mkdirs() }

    /** Downloads the APK; [progress] gets (done, total). Network: off the main thread. */
    fun download(ctx: Context, r: Release, progress: (Long, Long) -> Unit): File {
        dir(ctx).listFiles()?.forEach { it.delete() }
        val out = File(dir(ctx), "SDM-plus-${r.build}.apk")
        val tmp = File(out.path + ".part")
        client.newCall(Request.Builder().url(r.apkUrl).header("User-Agent", "SDM-plus-updater").build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException("empty")
            val total = body.contentLength().takeIf { it > 0 } ?: r.size
            var done = 0L
            var last = 0L
            body.byteStream().use { input ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 250) { last = now; progress(done, total) }
                    }
                }
            }
            progress(done, total)
        }
        if (!tmp.renameTo(out)) throw IllegalStateException("save")
        return out
    }

    /**
     * Same signing key as the installed app? If not, Android refuses to install it over this copy
     * (only once, after the fixed key was added to GitHub: uninstall and install the new one).
     */
    fun sameKey(ctx: Context, apk: File): Boolean = runCatching {
        val pm = ctx.packageManager
        val flags = PackageManager.GET_SIGNING_CERTIFICATES
        val mine = pm.getPackageInfo(ctx.packageName, flags).signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        val theirs = pm.getPackageArchiveInfo(apk.path, flags)?.signingInfo?.apkContentsSigners?.map { it.toCharsString() }?.toSet()
        if (mine == null || theirs == null) true else mine == theirs
    }.getOrDefault(true)

    /** Android must allow SDM+ to install apps (asked once). */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun permissionIntent(ctx: Context): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Opens Android's installer ("Update"); the app restarts as the new version. */
    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
