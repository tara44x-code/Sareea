package com.sdm.plus.player

import android.content.Context
import android.util.Xml
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * Program guide (EPG, XMLTV): what is on each channel now and next. Read from the list's guide link,
 * kept only for its channels and the next day and a half, saved for 12 hours.
 */
object Epg {
    data class Prog(val start: Long, val stop: Long, val title: String, val desc: String)

    /** Guide by channel link, for the channel list and the player. */
    private val byUrl = ConcurrentHashMap<String, List<Prog>>()

    fun forUrl(url: String): List<Prog> = byUrl[url].orEmpty()

    /** (now, next) for a channel link. */
    fun nowNext(url: String, at: Long = System.currentTimeMillis()): Pair<Prog?, Prog?> {
        val l = byUrl[url] ?: return null to null
        val i = l.indexOfFirst { it.start <= at && at < it.stop }
        return if (i < 0) null to l.firstOrNull { it.start > at } else l[i] to l.getOrNull(i + 1)
    }

    private fun cacheFile(ctx: Context, id: String) = File(File(ctx.filesDir, "epg").apply { mkdirs() }, "$id.json")

    /**
     * Loads the guide for a list's [channels] (from the saved copy if fresh). Off the main thread.
     * Returns how many channels have a guide.
     */
    fun load(ctx: Context, sourceId: String, urls: List<String>, channels: List<Iptv.Channel>, force: Boolean = false): Int {
        if (urls.isEmpty() || channels.isEmpty()) return 0
        val f = cacheFile(ctx, sourceId)
        val data: Map<String, List<Prog>> =
            if (!force && f.exists() && System.currentTimeMillis() - f.lastModified() < 12 * 3600_000L) readCache(f)
            else download(urls, channels).also { writeCache(f, it) }
        // Keys are the guide's channel ids; a channel matches by tvg-id, else by its name.
        var n = 0
        channels.forEach { c ->
            val l = c.tvgId?.let { data[it] } ?: data[norm(c.name)]
            if (l != null) { byUrl[c.url] = l; n++ }
        }
        return n
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("""\b(hd|fhd|uhd|sd|4k|hevc)\b"""), "").replace(Regex("""[^\p{L}\p{N}]"""), "")

    private fun download(urls: List<String>, channels: List<Iptv.Channel>): Map<String, List<Prog>> {
        val ids = channels.mapNotNull { it.tvgId }.toHashSet()
        val names = channels.map { norm(it.name) }.toHashSet()
        val out = HashMap<String, MutableList<Prog>>()
        for (u in urls.take(3)) runCatching {
            Streams.http.newCall(Request.Builder().url(u).header("User-Agent", Streams.DEFAULT_UA).build()).execute().use { r ->
                if (!r.isSuccessful) return@use
                parse(r.body!!.byteStream(), ids, names, out)
            }
        }
        out.values.forEach { it.sortBy { p -> p.start } }
        return out
    }

    private val TIME = ThreadLocal.withInitial { SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US) }
    private val TIME_NO_ZONE = ThreadLocal.withInitial { SimpleDateFormat("yyyyMMddHHmmss", Locale.US) }

    private fun time(s: String?): Long = s?.trim()?.let {
        runCatching { TIME.get()!!.parse(it)!!.time }.getOrNull()
            ?: runCatching { TIME_NO_ZONE.get()!!.parse(it.take(14))!!.time }.getOrNull()
    } ?: 0L

    /** Streams through the XMLTV file (it can be very big), keeping what our channels need. */
    private fun parse(raw: InputStream, ids: Set<String>, names: Set<String>, out: HashMap<String, MutableList<Prog>>) {
        val buf = BufferedInputStream(raw, 64 * 1024)
        buf.mark(2)
        val gz = buf.read() == 0x1f && buf.read() == 0x8b
        buf.reset()
        val input: InputStream = if (gz) GZIPInputStream(buf, 64 * 1024) else buf
        val xp = Xml.newPullParser()
        xp.setInput(input, null)
        val now = System.currentTimeMillis()
        val from = now - 3 * 3600_000L
        val until = now + 36 * 3600_000L
        // guide channel id → our key (tvg-id itself, or a name that matches)
        val keyOf = HashMap<String, String>()
        var chanId: String? = null
        var progChan: String? = null; var start = 0L; var stop = 0L
        var title = ""; var desc = ""
        var ev = xp.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) when (xp.name) {
                "channel" -> {
                    chanId = xp.getAttributeValue(null, "id")
                    chanId?.let { if (it in ids) keyOf[it] = it }
                }
                "display-name" -> if (chanId != null && keyOf[chanId] == null) {
                    val n = norm(xp.nextText())
                    if (n in names) keyOf[chanId!!] = n
                }
                "programme" -> {
                    val c = xp.getAttributeValue(null, "channel")
                    // A list without <channel> entries: tvg-id must match directly.
                    progChan = keyOf[c] ?: c?.takeIf { it in ids }
                    if (progChan != null) {
                        start = time(xp.getAttributeValue(null, "start"))
                        stop = time(xp.getAttributeValue(null, "stop"))
                        title = ""; desc = ""
                        if (stop < from || start > until) progChan = null
                    }
                }
                "title" -> if (progChan != null && title.isEmpty()) title = xp.nextText().trim()
                "desc" -> if (progChan != null && desc.isEmpty()) desc = xp.nextText().trim().take(400)
            } else if (ev == XmlPullParser.END_TAG) when (xp.name) {
                "channel" -> chanId = null
                "programme" -> {
                    progChan?.let { k -> if (title.isNotEmpty() && stop > start) out.getOrPut(k) { mutableListOf() } += Prog(start, stop, title, desc) }
                    progChan = null
                }
            }
            ev = xp.next()
        }
    }

    private fun writeCache(f: File, data: Map<String, List<Prog>>) = runCatching {
        val o = JSONObject()
        data.forEach { (k, l) ->
            val a = JSONArray()
            l.forEach { p -> a.put(JSONArray().put(p.start).put(p.stop).put(p.title).put(p.desc)) }
            o.put(k, a)
        }
        f.writeText(o.toString())
    }

    private fun readCache(f: File): Map<String, List<Prog>> = runCatching {
        val o = JSONObject(f.readText())
        val m = HashMap<String, List<Prog>>()
        o.keys().forEach { k ->
            val a = o.getJSONArray(k)
            m[k] = (0 until a.length()).map { i -> a.getJSONArray(i).let { p -> Prog(p.getLong(0), p.getLong(1), p.getString(2), p.optString(3)) } }
        }
        m
    }.getOrDefault(emptyMap())
}
