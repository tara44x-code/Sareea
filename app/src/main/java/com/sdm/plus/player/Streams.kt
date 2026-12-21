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

/** IPTV: your M3U lists, Xtream Codes accounts and your own lists, their channels and favourites. */
object Iptv {
    /** [url]: a link; "file:local" a list copied from the phone; "custom:local" a list you made. [epg]: program guide link. */
    data class Source(val id: String, val name: String, val url: String, val ua: String = "", val epg: String = "") {
        val isCustom get() = url == CUSTOM
        val isLocal get() = url == FILE || url == CUSTOM
    }
    data class Channel(
        val name: String, val url: String, val logo: String?, val group: String,
        val ua: String?, val referer: String?, val tvgId: String? = null,
    )
    data class Parsed(val channels: List<Channel>, val epgUrls: List<String>)

    const val FILE = "file:local"
    const val CUSTOM = "custom:local"

    private fun file(ctx: Context) = File(ctx.filesDir, "iptv-lists.json")
    private fun cache(ctx: Context, id: String) = File(File(ctx.filesDir, "iptv").apply { mkdirs() }, "$id.m3u")

    fun sources(ctx: Context): List<Source> = runCatching {
        val a = JSONArray(file(ctx).readText())
        (0 until a.length()).map {
            a.getJSONObject(it).let { o -> Source(o.getString("id"), o.getString("name"), o.getString("url"), o.optString("ua"), o.optString("epg")) }
        }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(ctx: Context, list: List<Source>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("ua", it.ua).put("epg", it.epg)) }
        file(ctx).writeText(a.toString())
    }

    private fun newId() = System.currentTimeMillis().toString(36) + (100..999).random()

    fun add(ctx: Context, name: String, url: String, ua: String = "", epg: String = ""): Source {
        val s = Source(newId(), name.ifBlank { Uri.parse(url).host ?: "IPTV" }, url.trim(), ua.trim(), epg.trim())
        save(ctx, sources(ctx) + s)
        return s
    }

    fun update(ctx: Context, s: Source) = save(ctx, sources(ctx).map { if (it.id == s.id) s else it })

    /** Xtream Codes account → its M3U list link. */
    fun xtreamUrl(server: String, user: String, pass: String): String {
        var base = server.trim().trimEnd('/')
        if (!base.startsWith("http")) base = "http://$base"
        return "$base/get.php?username=${Uri.encode(user.trim())}&password=${Uri.encode(pass.trim())}&type=m3u_plus&output=ts"
    }

    /** Xtream lists have their program guide beside them. */
    private fun xtreamEpg(url: String): String? {
        val u = Uri.parse(url)
        if (u.path?.endsWith("/get.php") != true) return null
        val user = u.getQueryParameter("username") ?: return null
        val pass = u.getQueryParameter("password") ?: return null
        return "${u.scheme}://${u.encodedAuthority}/xmltv.php?username=${Uri.encode(user)}&password=${Uri.encode(pass)}"
    }

    /** A list file picked from the phone: copied in, so it keeps working. */
    fun importFile(ctx: Context, uri: Uri, name: String): Source {
        val s = Source(newId(), name.ifBlank { "IPTV" }, FILE)
        ctx.contentResolver.openInputStream(uri)!!.use { i -> cache(ctx, s.id).outputStream().use { i.copyTo(it) } }
        save(ctx, sources(ctx) + s)
        return s
    }

    /** A new, empty list of your own. */
    fun createCustom(ctx: Context, name: String): Source {
        val s = Source(newId(), name.ifBlank { "My list" }, CUSTOM)
        cache(ctx, s.id).writeText("#EXTM3U\n")
        save(ctx, sources(ctx) + s)
        return s
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, sources(ctx).filter { it.id != id })
        cache(ctx, id).delete()
        hiddenPrefs(ctx).edit().remove(id).apply()
        File(File(ctx.filesDir, "epg"), "$id.json").delete()
    }

    fun rename(ctx: Context, id: String, name: String) =
        save(ctx, sources(ctx).map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it })

    /** Downloads the list again. Off the main thread. */
    fun refresh(ctx: Context, s: Source) {
        if (s.isLocal) return
        val req = Request.Builder().url(s.url).header("User-Agent", s.ua.ifBlank { Streams.DEFAULT_UA }).build()
        Streams.http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) error("HTTP ${r.code}")
            val tmp = File(cache(ctx, s.id).path + ".tmp")
            r.body!!.byteStream().use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (!tmp.readText(Charsets.UTF_8).contains("#EXTINF")) { tmp.delete(); error("not an M3U list") }
            tmp.renameTo(cache(ctx, s.id))
        }
    }

    /** The list's channels without the ones you removed (downloads it the first time). Off the main thread. */
    fun load(ctx: Context, s: Source, forceRefresh: Boolean = false): Parsed {
        val f = cache(ctx, s.id)
        if (forceRefresh || !f.exists()) refresh(ctx, s)
        val p = parse(f.readText(Charsets.UTF_8), s.ua.takeIf { it.isNotBlank() })
        val hidden = hidden(ctx, s.id)
        val epg = buildList {
            s.epg.takeIf { it.isNotBlank() }?.let { add(it) }
            addAll(p.epgUrls)
            xtreamEpg(s.url)?.let { add(it) }
        }.distinct()
        return Parsed(if (hidden.isEmpty()) p.channels else p.channels.filter { it.url !in hidden }, epg)
    }

    fun channels(ctx: Context, s: Source, forceRefresh: Boolean = false): List<Channel> = load(ctx, s, forceRefresh).channels

    private val ATTR = Regex("""([\w-]+)="([^"]*)"""")

    fun parse(text: String, listUa: String?): Parsed {
        val out = ArrayList<Channel>()
        val epg = ArrayList<String>()
        var name: String? = null; var logo: String? = null; var group = ""; var ua: String? = null; var ref: String? = null; var id: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim().trimStart('\uFEFF')
            when {
                line.isEmpty() -> {}
                line.startsWith("#EXTM3U", true) -> ATTR.findAll(line).forEach { m ->
                    if (m.groupValues[1].lowercase() in setOf("url-tvg", "x-tvg-url", "tvg-url"))
                        m.groupValues[2].split(',').map { it.trim() }.filter { it.startsWith("http") }.forEach { epg += it }
                }
                line.startsWith("#EXTINF", true) -> {
                    val attrs = ATTR.findAll(line).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    logo = attrs["tvg-logo"]?.takeIf { it.startsWith("http") }
                    group = attrs["group-title"].orEmpty()
                    id = attrs["tvg-id"]?.takeIf { it.isNotBlank() }
                    // the name is after the comma that follows the attributes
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
                    if (url.contains("://")) out += Channel(name ?: url.substringAfterLast('/'), url, logo, group, ua ?: listUa, ref, id)
                    name = null; logo = null; group = ""; ua = null; ref = null; id = null
                }
            }
        }
        return Parsed(out, epg)
    }

    /** Channels written as an M3U list (logos, groups, guide ids and headers kept). */
    fun toM3u(channels: List<Channel>, epgUrls: List<String> = emptyList()): String = buildString {
        append("#EXTM3U")
        if (epgUrls.isNotEmpty()) append(" url-tvg=\"").append(epgUrls.joinToString(",")).append('"')
        append('\n')
        channels.forEach { c ->
            append("#EXTINF:-1")
            c.tvgId?.let { append(" tvg-id=\"").append(it.replace("\"", "")).append('"') }
            c.logo?.let { append(" tvg-logo=\"").append(it.replace("\"", "")).append('"') }
            if (c.group.isNotBlank()) append(" group-title=\"").append(c.group.replace("\"", "")).append('"')
            append(',').append(c.name.replace('\n', ' ')).append('\n')
            c.ua?.let { append("#EXTVLCOPT:http-user-agent=").append(it).append('\n') }
            c.referer?.let { append("#EXTVLCOPT:http-referrer=").append(it).append('\n') }
            append(c.url).append('\n')
        }
    }

    /** Adds channels to one of your lists (a channel already in it is not added twice). Returns how many were added. */
    fun addTo(ctx: Context, target: Source, add: List<Channel>): Int {
        val f = cache(ctx, target.id)
        val now = if (f.exists()) parse(f.readText(), null) else Parsed(emptyList(), emptyList())
        val have = now.channels.map { it.url }.toHashSet()
        val fresh = add.filter { have.add(it.url) }
        f.writeText(toM3u(now.channels + fresh, now.epgUrls))
        return fresh.size
    }

    /**
     * Removes channels: from your own lists and copied files for good; from a downloaded list they are
     * hidden (a refresh would bring them back otherwise). [restoreHidden] shows them again.
     */
    fun removeChannels(ctx: Context, s: Source, urls: Set<String>) {
        if (s.isLocal) {
            val f = cache(ctx, s.id)
            val now = parse(f.readText(), null)
            f.writeText(toM3u(now.channels.filter { it.url !in urls }, now.epgUrls))
        } else {
            hiddenPrefs(ctx).edit().putStringSet(s.id, hidden(ctx, s.id) + urls).apply()
        }
    }

    fun hiddenCount(ctx: Context, id: String) = hidden(ctx, id).size
    fun restoreHidden(ctx: Context, id: String) = hiddenPrefs(ctx).edit().remove(id).apply()
    private fun hiddenPrefs(ctx: Context) = ctx.getSharedPreferences("iptv-hidden", Context.MODE_PRIVATE)
    private fun hidden(ctx: Context, id: String): Set<String> = hiddenPrefs(ctx).getStringSet(id, emptySet()).orEmpty()

    /** Writes channels as an M3U file where you chose (name of your choice). */
    fun export(ctx: Context, to: Uri, channels: List<Channel>, epgUrls: List<String>) {
        ctx.contentResolver.openOutputStream(to, "wt")!!.use { it.write(toM3u(channels, epgUrls).toByteArray(Charsets.UTF_8)) }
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
