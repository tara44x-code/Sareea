package com.sdm.plus.engine

import org.json.JSONObject
import java.util.LinkedHashMap

/**
 * What the built-in extension (assets/sdm-ext) reports from the SDM engine:
 * video/audio/subtitle files the page played (with the referer and cookies the player used),
 * the players' real size/length, and the sign-in used for each page (for downloads).
 */
object GeckoCapture {

    data class Hit(val url: String, val mime: String, val size: Long, val referer: String, val cookie: String)

    data class Headers(val referer: String, val cookie: String)

    private val lock = Any()
    private val media = LinkedHashMap<String, Hit>()
    private val subs = LinkedHashMap<String, Pair<Hit?, String>>() // url -> (hit, label)
    // When each subtitle was seen, and when the page last moved to another video (same site, new address).
    private val subSeen = HashMap<String, Long>()
    private var pageChangedAt = 0L
    // Subtitles attached to the <video> playing now (from the page itself): the surest ones.
    private var currentTracks: List<String> = emptyList()
    // The file of the video playing now (from the page's player), and when each file was seen.
    private var currentVideo: String? = null
    private val mediaSeen = HashMap<String, Long>()
    private val dom = LinkedHashMap<String, VideoCapture.DomVideo>()
    // Embedded players (iframes) on the page: the site extractor can read many of them (ok.ru, dood, …)
    private val frames = LinkedHashSet<String>()
    // Film title from the top page (og:title, heading, tab title)
    private var titles: List<String> = emptyList()
    private val pages = object : LinkedHashMap<String, Headers>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Headers>?) = size > 300
    }

    /** Called whenever something new was found (for the counter on the capture button). */
    @Volatile
    var onChange: (() -> Unit)? = null

    fun mediaCount(): Int = synchronized(lock) { media.size }

    /**
     * The page moved to another video without loading a new page (e.g. next episode on Cinemana):
     * subtitles seen before belong to the other episode.
     */
    fun newVideoPage() {
        synchronized(lock) {
            pageChangedAt = System.currentTimeMillis()
            currentTracks = emptyList()
            currentVideo = null
        }
    }

    fun reset() {
        synchronized(lock) {
            media.clear()
            subs.clear()
            subSeen.clear()
            currentTracks = emptyList()
            currentVideo = null
            mediaSeen.clear()
            dom.clear()
            frames.clear()
            titles = emptyList()
        }
        onChange?.invoke()
    }

    fun onMessage(m: JSONObject) {
        var changed = false
        synchronized(lock) {
            when (m.optString("kind")) {
                "req" -> {
                    val url = m.optString("url")
                    pages[url] = Headers(m.optString("referer"), m.optString("cookie"))
                    if (m.optString("type") == "sub_frame" && url.startsWith("http") &&
                        runCatching { !AdBlocker.isAd(android.net.Uri.parse(url).host) }.getOrDefault(false)
                    ) {
                        frames.remove(url)
                        frames.add(url)
                        if (frames.size > 20) frames.remove(frames.first())
                    }
                }
                "media" -> {
                    val url = m.optString("url")
                    if (url.startsWith("http") && !AdBlocker.isAd(android.net.Uri.parse(url).host) && media.size < 60) {
                        val hit = Hit(url, m.optString("mime"), m.optLong("size", -1), m.optString("referer"), m.optString("cookie"))
                        // Keep the biggest size seen (players ask for pieces of the same file).
                        val old = media[url]
                        mediaSeen[url] = System.currentTimeMillis()
                        if (old == null || hit.size > old.size) {
                            media[url] = hit
                            changed = old == null
                        }
                    }
                }
                "sub" -> {
                    val url = m.optString("url")
                    if (url.startsWith("http") && subs.size < 40 && url !in subs) {
                        subs[url] = Hit(url, m.optString("mime"), m.optLong("size", -1), m.optString("referer"), m.optString("cookie")) to ""
                        subSeen[url] = System.currentTimeMillis()
                        changed = true
                    }
                }
                "dom" -> {
                    m.optJSONArray("titles")?.let { a ->
                        val t = (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
                        if (t.isNotEmpty()) titles = t
                    }
                    val vids = m.optJSONArray("videos")
                    if (vids != null) {
                        // The one playing (else the only real file on the page) is the video the user wants.
                        val list = (0 until vids.length()).mapNotNull { vids.optJSONObject(it) }
                        // Real files only; not short clips (ads) and not ad servers.
                        val files = list.filter {
                            val src = it.optString("src")
                            val d = it.optDouble("d", 0.0)
                            src.startsWith("http") && (d == 0.0 || d > 90) &&
                                runCatching { !AdBlocker.isAd(android.net.Uri.parse(src).host) }.getOrDefault(true)
                        }
                        val now = files.firstOrNull { it.optBoolean("playing") }
                            ?: files.maxByOrNull { it.optDouble("t", 0.0) }?.takeIf { it.optDouble("t", 0.0) > 0 }
                            ?: files.singleOrNull()
                        now?.optString("src")?.let { if (it != currentVideo) { currentVideo = it; changed = true } }
                    }
                    if (vids != null) for (i in 0 until vids.length()) {
                        val v = vids.optJSONObject(i) ?: continue
                        val src = v.optString("src")
                        dom[src.ifEmpty { "blob:$i" }] = VideoCapture.DomVideo(src, v.optInt("w"), v.optInt("h"), v.optDouble("d", 0.0))
                    }
                    val tracks = m.optJSONArray("tracks")
                    if (tracks != null && m.optBoolean("top", true)) {
                        val srcs = (0 until tracks.length()).mapNotNull { tracks.optJSONObject(it)?.optString("src") }.filter { it.startsWith("http") }
                        if (srcs.isNotEmpty()) currentTracks = srcs
                    }
                    if (tracks != null) for (i in 0 until tracks.length()) {
                        val t = tracks.optJSONObject(i) ?: continue
                        val src = t.optString("src")
                        if (src.startsWith("http")) {
                            val label = t.optString("label")
                            val old = subs[src]
                            subs[src] = (old?.first) to label.ifEmpty { old?.second.orEmpty() }
                            subSeen[src] = System.currentTimeMillis()
                            changed = changed || old == null
                        }
                    }
                }
            }
        }
        if (changed) onChange?.invoke()
    }

    /** Sign-in and referer the engine used for [url] (downloads started on a page). */
    fun headersFor(url: String): Headers? = synchronized(lock) {
        pages[url] ?: media[url]?.let { Headers(it.referer, it.cookie) }
    }

    data class Snapshot(
        val media: List<Hit>,
        val subs: List<Pair<String, String>>,
        val dom: List<VideoCapture.DomVideo>,
        val referers: Map<String, String>,
        val cookies: Map<String, String>,
        val sizes: Map<String, Long>,
        val frames: List<String> = emptyList(),
        val titles: List<String> = emptyList(),
        // File of the video playing now, when the page's player says it
        val current: String? = null,
    )

    /** Subtitles of the video playing now: its own tracks, those with its ID, those seen since it opened, else all. */
    private fun currentSubs(): List<Pair<String, Pair<Hit?, String>>> {
        val all = subs.entries.map { it.key to it.value }
        if (currentTracks.isNotEmpty()) {
            val mine = all.filter { it.first in currentTracks }
            if (mine.isNotEmpty()) return mine
        }
        currentVideo?.let { cur ->
            val mine = all.filter { VideoCapture.sameId(it.first, cur) }
            if (mine.isNotEmpty()) return mine
        }
        if (pageChangedAt > 0) {
            val recent = all.filter { (subSeen[it.first] ?: 0) >= pageChangedAt }
            if (recent.isNotEmpty()) return recent
        }
        return all
    }

    /** Files of the video playing now: that file and its other qualities (same ID); else those seen since the episode changed. */
    private fun currentMedia(): List<Hit> {
        val all = media.values.toList()
        currentVideo?.let { cur ->
            return all.filter { it.url == cur || VideoCapture.sameId(it.url, cur) }
        }
        if (pageChangedAt > 0) {
            val recent = all.filter { (mediaSeen[it.url] ?: 0) >= pageChangedAt }
            if (recent.isNotEmpty()) return recent
        }
        return all
    }

    fun snapshot(): Snapshot = synchronized(lock) {
        val all = currentMedia()
        val subHits = subs.mapNotNull { (u, v) -> v.first?.let { u to it } }
        Snapshot(
            media = all,
            subs = currentSubs().map { (u, v) -> u to v.second },
            dom = currentVideo?.let { cur -> dom.values.filter { it.src == cur }.ifEmpty { dom.values.toList() } } ?: dom.values.toList(),
            referers = (all.map { it.url to it.referer } + subHits.map { it.first to it.second.referer }).filter { it.second.isNotEmpty() }.toMap(),
            cookies = (all.map { it.url to it.cookie } + subHits.map { it.first to it.second.cookie }).filter { it.second.isNotEmpty() }.toMap(),
            sizes = all.filter { it.size > 0 }.associate { it.url to it.size },
            // Newest first: the server the user just picked.
            frames = frames.toList().asReversed(),
            titles = titles,
            current = currentVideo,
        )
    }
}
