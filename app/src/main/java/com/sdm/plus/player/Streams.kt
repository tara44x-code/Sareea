package com.sdm.plus.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.media3.common.MimeTypes
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Playing links: what kind a link is, the headers some servers want, the links played before, IPTV lists. */
object Streams {
    const val DEFAULT_UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36 SDM+"

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true).followSslRedirects(true)
            .build()
    }

    // ------------------------------------------------------------------ headers per link (used by the player)

    data class Headers(val ua: String?, val referer: String?)

    private val headers = ConcurrentHashMap<String, Headers>()

    fun setHeaders(url: String, ua: String?, referer: String?) {
        val h = Headers(ua?.trim()?.takeIf { it.isNotEmpty() }, referer?.trim()?.takeIf { it.isNotEmpty() })
        if (h.ua == null && h.referer == null) headers.remove(url) else headers[url] = h
    }

    /** The headers for a request of the player (also for the parts of an HLS stream: same server). */
    fun headersFor(uri: Uri): Map<String, String> {
        val s = uri.toString()
        val h = headers[s] ?: headers.entries.firstOrNull { (k, _) -> Uri.parse(k).host == uri.host }?.value ?: return emptyMap()
        return buildMap {
            h.ua?.let { put("User-Agent", it) }
            h.referer?.let { put("Referer", it); put("Origin", Uri.parse(it).let { r -> "${r.scheme}://${r.host}" }) }
        }
    }

    // ------------------------------------------------------------------ what a link is

    enum class Kind { FILE, HLS, DASH, IPTV_LIST, ERROR }
    data class Probe(val kind: Kind, val mime: String?, val title: String?, val error: String? = null)

    /** Looks at a link (extension, then the server's answer) to know how to open it. Off the main thread. */
    fun probe(url: String, ua: String?, referer: String?): Probe {
        val path = Uri.parse(url).path.orEmpty().lowercase()
        val nameFromUrl = Uri.parse(url).lastPathSegment?.let(Uri::decode)
        when {
            path.endsWith(".mpd") -> return Probe(Kind.DASH, MimeTypes.APPLICATION_MPD, nameFromUrl)
            path.endsWith(".m3u8") -> {} // HLS, or an IPTV list in m3u8: look inside
            path.endsWith(".m3u") -> {}
            listOf(".mp4", ".mkv", ".webm", ".avi", ".mov", ".mp3", ".m4a", ".ts", ".flv").any { path.endsWith(it) } ->
                return Probe(Kind.FILE, null, nameFromUrl)
        }
        return runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", ua?.takeIf { it.isNotBlank() } ?: DEFAULT_UA)
                .header("Range", "bytes=0-4095")
                .apply { referer?.takeIf { it.isNotBlank() }?.let { header("Referer", it) } }
                .build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful && r.code != 206) return Probe(Kind.ERROR, null, null, "HTTP ${r.code}")
                val type = r.header("Content-Type").orEmpty().lowercase()
                val name = r.header("Content-Disposition")?.let { cd ->
                    Regex("""filename\*?=(?:UTF-8'')?"?([^";]+)""", RegexOption.IGNORE_CASE).find(cd)?.groupValues?.get(1)?.let(Uri::decode)
                } ?: nameFromUrl
                val head = r.body?.byteStream()?.use { s -> ByteArray(4096).let { b -> String(b, 0, s.read(b).coerceAtLeast(0)) } }.orEmpty()
                val text = head.trimStart('\uFEFF', ' ', '\r', '\n')
                when {
                    text.startsWith("#EXTM3U") && !text.contains("#EXT-X-") && text.contains("#EXTINF") -> Probe(Kind.IPTV_LIST, null, name)
                    text.startsWith("#EXTM3U") || "mpegurl" in type -> Probe(Kind.HLS, MimeTypes.APPLICATION_M3U8, name)
                    text.startsWith("<?xml") && "<MPD" in text || "dash+xml" in type -> Probe(Kind.DASH, MimeTypes.APPLICATION_MPD, name)
                    else -> Probe(Kind.FILE, null, name)
                }
            }
        }.getOrElse { Probe(Kind.ERROR, null, null, it.message ?: it.javaClass.simpleName) }
    }

    // ------------------------------------------------------------------ links played before

    data class Played(val url: String, val title: String, val ua: String, val referer: String, val at: Long)

    private fun historyFile(ctx: Context) = File(ctx.filesDir, "played-links.json")

    fun history(ctx: Context): List<Played> = runCatching {
        val a = JSONArray(historyFile(ctx).readText())
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Played(o.getString("url"), o.optString("title"), o.optString("ua"), o.optString("ref"), o.optLong("at")) } }
    }.getOrDefault(emptyList())

    fun remember(ctx: Context, p: Played) {
        val list = (listOf(p) + history(ctx).filter { it.url != p.url }).take(60)
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("url", it.url).put("title", it.title).put("ua", it.ua).put("ref", it.referer).put("at", it.at)) }
        runCatching { historyFile(ctx).writeText(a.toString()) }
    }

    fun forget(ctx: Context, url: String) {
        val list = history(ctx).filter { it.url != url }
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("url", it.url).put("title", it.title).put("ua", it.ua).put("ref", it.referer).put("at", it.at)) }
        runCatching { historyFile(ctx).writeText(a.toString()) }
    }

    // ------------------------------------------------------------------ channel logos

    private val logos = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun logo(url: String): Bitmap? {
        logos.get(url)?.let { return it }
        return runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", DEFAULT_UA).build()).execute().use { r ->
                if (!r.isSuccessful) return null
                val bytes = r.body?.bytes() ?: return null
                if (bytes.size > 3_000_000) return null
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var sample = 1
                while (o.outWidth / sample > 160 || o.outHeight / sample > 160) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }.getOrNull()?.also { logos.put(url, it) }
    }
}

/** IPTV: your M3U lists and Xtream Codes accounts, their channels, and your favourite channels. */
object Iptv {
    data class Source(val id: String, val name: String, val url: String, val ua: String = "")
    data class Channel(val name: String, val url: String, val logo: String?, val group: String, val ua: String?, val referer: String?)

    private fun file(ctx: Context) = File(ctx.filesDir, "iptv-lists.json")
    private fun cache(ctx: Context, id: String) = File(File(ctx.filesDir, "iptv").apply { mkdirs() }, "$id.m3u")

    fun sources(ctx: Context): List<Source> = runCatching {
        val a = JSONArray(file(ctx).readText())
        (0 until a.length()).map { a.getJSONObject(it).let { o -> Source(o.getString("id"), o.getString("name"), o.getString("url"), o.optString("ua")) } }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, list: List<Source>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("ua", it.ua)) }
        file(ctx).writeText(a.toString())
    }

    fun add(ctx: Context, name: String, url: String, ua: String = ""): Source {
        val s = Source(System.currentTimeMillis().toString(36), name.ifBlank { Uri.parse(url).host ?: "IPTV" }, url.trim(), ua.trim())
        save(ctx, sources(ctx) + s)
        return s
    }

    /** Xtream Codes account → its M3U list link. */
    fun xtreamUrl(server: String, user: String, pass: String): String {
        var base = server.trim().trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        return "$base/get.php?username=${Uri.encode(user.trim())}&password=${Uri.encode(pass.trim())}&type=m3u_plus&output=ts"
    }

    /** A list file picked from the phone: copied in, so it keeps working. */
    fun importFile(ctx: Context, uri: Uri, name: String): Source {
        val s = Source(System.currentTimeMillis().toString(36), name.ifBlank { "IPTV" }, "file:local")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> cache(ctx, s.id).outputStream().use { i.copyTo(it) } }
        save(ctx, sources(ctx) + s)
        return s
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, sources(ctx).filter { it.id != id })
        cache(ctx, id).delete()
    }

    /** Downloads the list again (a file you picked is copied in [importFile]). Off the main thread. */
    fun refresh(ctx: Context, s: Source) {
        if (s.url.startsWith("file:")) return // copied in when added
        val req = Request.Builder().url(s.url).header("User-Agent", s.ua.ifBlank { Streams.DEFAULT_UA }).build()
        Streams.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val tmp = File(cache(ctx, s.id).path + ".tmp")
            r.body!!.byteStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (!tmp.readText(Charsets.UTF_8).let { it.contains("#EXTINF") }) { tmp.delete(); error("not an M3U list") }
            tmp.renameTo(cache(ctx, s.id))
        }
    }

    /** The list's channels (downloads it the first time). Off the main thread. */
    fun channels(ctx: Context, s: Source, forceRefresh: Boolean = false): List<Channel> {
        val f = cache(ctx, s.id)
        if (forceRefresh || !f.exists()) refresh(ctx, s)
        return parse(f.readText(Charsets.UTF_8), s.ua.takeIf { it.isNotBlank() })
    }

    private val ATTR = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String, listUa: String?): List<Channel> {
        val out = ArrayList<Channel>()
        var name: String? = null; var logo: String? = null; var group = ""; var ua: String? = null; var ref: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("#EXTINF", true) -> {
                    val attrs = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    logo = attrs["tvg-logo"]?.takeIf { it.startsWith("http") }
                    group = attrs["group-title"].orEmpty()
                    // the name is after the last comma that is not inside quotes
                    val afterAttrs = line.substring(ATTR.findAll(line).lastOrNull()?.range?.last?.plus(1) ?: 0)
                    name = afterAttrs.substringAfter(',', afterAttrs).trim().ifEmpty { attrs["tvg-name"] }
                }
                line.startsWith("#EXTGRP:", true) -> group = line.substringAfter(':').trim()
                line.startsWith("#EXTVLCOPT:http-user-agent=", true) -> ua = line.substringAfter('=').trim()
                line.startsWith("#EXTVLCOPT:http-referrer=", true) || line.startsWith("#EXTVLCOPT:http-referer=", true) -> ref = line.substringAfter('=').trim()
                line.startsWith("#") -> {}
                else -> {
                    // Some lists put headers after the link: url|User-Agent=..&Referer=..
                    var url = line
                    if ('|' in line) {
                        url = line.substringBefore('|')
                        line.substringAfter('|').split('&').forEach { kv ->
                            val k = kv.substringBefore('=').lowercase(); val v = Uri.decode(kv.substringAfter('=', ""))
                            if (k == "user-agent") ua = v else if (k == "referer" || k == "referrer") ref = v
                        }
                    }
                    if (url.contains("://")) out += Channel(name ?: url.substringAfterLast('/'), url, logo, group, ua ?: listUa, ref)
                    name = null; logo = null; group = ""; ua = null; ref = null
                }
            }
        }
        return out
    }

    // favourites (by link)
    private fun favPrefs(ctx: Context) = ctx.getSharedPreferences("iptv", Context.MODE_PRIVATE)
    fun favourites(ctx: Context): Set<String> = favPrefs(ctx).getStringSet("fav", emptySet()).orEmpty()
    fun toggleFavourite(ctx: Context, url: String) {
        val now = favourites(ctx).toMutableSet()
        if (!now.add(url)) now.remove(url)
        favPrefs(ctx).edit().putStringSet("fav", now).apply()
    }
}
