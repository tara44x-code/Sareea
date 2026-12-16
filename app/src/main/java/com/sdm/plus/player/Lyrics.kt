package com.sdm.plus.player

import android.content.Context
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Song lyrics that move with the music (LRC: "[01:23.45] line").
 * From a .lrc file the user picks, or found online on LRCLIB (free, no key), and kept for next time.
 */
object Lyrics {
    data class Line(val timeMs: Long, val text: String)

    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).dns(SafeDns).build()
    }

    private val stamp = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")

    /** LRC text → timed lines (sorted). Plain text without times → null. */
    fun parse(text: String): List<Line>? {
        val out = mutableListOf<Line>()
        for (raw in text.lines()) {
            val stamps = stamp.findAll(raw).toList()
            if (stamps.isEmpty()) continue
            val words = raw.substring(stamps.last().range.last + 1).trim()
            for (m in stamps) {
                val frac = m.groupValues[3]
                val ms = when (frac.length) { 1 -> frac.toLong() * 100; 2 -> frac.toLong() * 10; 3 -> frac.toLong(); else -> 0 }
                out += Line(m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + ms, words)
            }
        }
        return out.sortedBy { it.timeMs }.takeIf { it.isNotEmpty() }
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "lyrics").apply { mkdirs() }
    private fun keyFile(ctx: Context, songKey: String) = File(dir(ctx), songKey.hashCode().toUInt().toString() + ".lrc")

    /** Lyrics saved earlier for this song. */
    fun saved(ctx: Context, songKey: String): List<Line>? =
        keyFile(ctx, songKey).takeIf { it.exists() }?.let { parse(it.readText()) }

    fun save(ctx: Context, songKey: String, lrc: String) {
        keyFile(ctx, songKey).writeText(lrc)
    }

    /** Synced lyrics from LRCLIB by title (and artist / length when known). Network: off the main thread. */
    fun online(title: String, artist: String, durationSec: Long): String? {
        fun get(url: String): String? = client.newCall(
            Request.Builder().url(url).header("User-Agent", "SDMPlus (https://github.com/tara44x-code/Sareea)").build()
        ).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        if (artist.isNotBlank()) {
            val exact = runCatching {
                get("https://lrclib.net/api/get?track_name=${enc(title)}&artist_name=${enc(artist)}" + if (durationSec > 0) "&duration=$durationSec" else "")
            }.getOrNull()
            exact?.let { JSONObject(it).optString("syncedLyrics").takeIf { s -> s.isNotBlank() && s != "null" } }?.let { return it }
        }
        val q = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" ")
        val list = runCatching { get("https://lrclib.net/api/search?q=${enc(q)}") }.getOrNull() ?: return null
        val a = JSONArray(list)
        // The closest length wins.
        var best: String? = null
        var diff = Long.MAX_VALUE
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val s = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" } ?: continue
            val d = if (durationSec > 0) kotlin.math.abs(o.optDouble("duration", 0.0).toLong() - durationSec) else 0
            if (d < diff) { diff = d; best = s }
        }
        return best
    }
}
