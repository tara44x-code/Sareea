package com.sdm.plus.engine

import android.content.Context
import android.net.Uri
import com.sdm.plus.data.Settings
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoFormat

/** Video/audio from web pages, powered by yt-dlp. */
object MediaSupport {

    /** [ext] is the file type the user gets (MP4, M4A, MP3…). */
    data class Choice(val label: String, val format: String, val sizeEstimate: Long, val ext: String = "MP4")

    data class Meta(val title: String, val durationSec: Int, val choices: List<Choice>)

    const val BEST = "bv*+ba/b/bv*/ba"
    const val MP3 = "mp3:ba/b"

    private val lock = Any()

    @Volatile
    private var ready = false

    /** Unpacks python + ffmpeg the first time (a few seconds). */
    fun ensureInit(ctx: Context) {
        if (ready) return
        synchronized(lock) {
            if (ready) return
            YoutubeDL.getInstance().init(ctx.applicationContext)
            FFmpeg.getInstance().init(ctx.applicationContext)
            ready = true
        }
    }

    /** Sites change often; keep yt-dlp fresh (at most once a day unless [force]). */
    fun updateIfDue(ctx: Context, settings: Settings, force: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!force && (!settings.autoUpdateEngine || now - settings.lastEngineUpdate < 24L * 3600 * 1000)) return null
        ensureInit(ctx)
        return try {
            YoutubeDL.getInstance().updateYoutubeDL(ctx.applicationContext, YoutubeDL.UpdateChannel.STABLE)
            settings.lastEngineUpdate = now
            YoutubeDL.getInstance().versionName(ctx.applicationContext)
        } catch (e: Exception) {
            if (force) throw e else null
        }
    }

    fun version(ctx: Context): String? = runCatching { YoutubeDL.getInstance().versionName(ctx.applicationContext) }.getOrNull()

    private val mediaHosts = listOf(
        "youtube.com", "youtu.be", "tiktok.com", "instagram.com", "facebook.com", "fb.watch",
        "twitter.com", "x.com", "vimeo.com", "dailymotion.com", "dai.ly", "reddit.com", "redd.it",
        "twitch.tv", "soundcloud.com", "pinterest.com", "pin.it", "snapchat.com", "threads.net",
        "bilibili.com", "rumble.com", "streamable.com", "likee.video", "kwai.com", "aparat.com",
        "ok.ru", "vk.com", "bandcamp.com", "mixcloud.com", "9gag.com", "imgur.com", "telegram.org", "t.me",
    )

    fun isMediaSite(url: String): Boolean {
        val host = runCatching { Uri.parse(url.trim()).host?.lowercase() }.getOrNull() ?: return false
        return mediaHosts.any { host == it || host.endsWith(".$it") }
    }

    /** Reads the page and builds the quality list (1080p, 720p, audio…). */
    /**
     * How to ask YouTube: with your sign-in and/or as a different YouTube player.
     * YouTube's "sign in / not a bot" check is stricter for some players than others,
     * so on that error we move on to the next way automatically.
     */
    data class Attempt(val cookies: Boolean, val args: String?)

    private val youtubeAttempts = listOf(
        Attempt(true, null),
        Attempt(true, "youtube:player_client=tv,web_safari,mweb"),
        Attempt(false, "youtube:player_client=android_vr,ios,android"),
        Attempt(false, "youtube:player_client=tv_simply,web_embedded"),
    )

    @Volatile
    private var youtubeStart = 0

    fun isYoutube(url: String): Boolean {
        val h = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull() ?: return false
        return h == "youtu.be" || h == "youtube.com" || h.endsWith(".youtube.com")
    }

    /** Ways to try for this link, starting with the one that worked last time. */
    fun attemptsFor(url: String): List<Attempt> =
        if (isYoutube(url)) youtubeAttempts.drop(youtubeStart) + youtubeAttempts.take(youtubeStart)
        else listOf(Attempt(true, null))

    fun worked(url: String, a: Attempt) {
        if (isYoutube(url)) youtubeAttempts.indexOf(a).takeIf { it >= 0 }?.let { youtubeStart = it }
    }

    /** YouTube refused this way of asking (sign-in check, or no usable formats): try the next way. */
    fun isSignInError(e: Throwable): Boolean {
        val m = (e.message ?: "").lowercase()
        return m.contains("sign in") || m.contains("not a bot") || m.contains("--cookies") || m.contains("login required") ||
            m.contains("requested format is not available") || m.contains("no video formats") ||
            m.contains("only images are available") || m.contains("po token") || m.contains("http error 403")
    }

    /** Adds sign-in and player options; returns true if a cookies file was used. */
    fun applyAttempt(req: YoutubeDLRequest, ctx: Context, url: String, a: Attempt): Boolean {
        var used = false
        if (a.cookies) cookieFile(ctx, url)?.let { req.addOption("--cookies", it.absolutePath); used = true }
        a.args?.let { req.addOption("--extractor-args", it) }
        return used
    }

    fun fetch(ctx: Context, url: String): Meta {
        ensureInit(ctx)
        val attempts = attemptsFor(url)
        var lastError: Exception? = null
        for (a in attempts) {
            try {
                val meta = fetchOnce(ctx, url, a)
                worked(url, a)
                return meta
            } catch (e: Exception) {
                lastError = e
                if (!isSignInError(e)) throw e
            }
        }
        throw lastError ?: IllegalStateException("No result")
    }

    private fun fetchOnce(ctx: Context, url: String, attempt: Attempt): Meta {
        // Accept whatever the site offers when only reading the list (the user picks afterwards).
        val req = YoutubeDLRequest(url).addOption("--no-playlist").addOption("-f", "bv*+ba/b/bv*/ba")
        applyAttempt(req, ctx, url, attempt)
        val info = YoutubeDL.getInstance().getInfo(req)
        val formats = info.formats.orEmpty()
        val duration = info.duration

        // Sometimes YouTube answers a way of asking with only preview images (storyboards).
        // That is not a real answer: fail so the next way is tried.
        val real = formats.filter { (it.vcodec != null && it.vcodec != "none") || (it.acodec != null && it.acodec != "none") }
        if (formats.isNotEmpty() && real.isEmpty()) throw java.io.IOException("no video formats (only images are available)")
        if (isYoutube(url) && real.none { it.vcodec != null && it.vcodec != "none" && (it.height > 0 || it.width > 0) }) {
            throw java.io.IOException("no video formats with a resolution")
        }

        // Many sites (Facebook, Instagram…) don't send a file size; estimate it from bitrate × length.
        fun sizeOf(f: VideoFormat, kbps: Int): Long = when {
            f.fileSize > 0 -> f.fileSize
            f.fileSizeApproximate > 0 -> f.fileSizeApproximate
            kbps > 0 && duration > 0 -> kbps.toLong() * 1000 / 8 * duration
            else -> 0L
        }

        val audioOnly = formats.filter { (it.vcodec == null || it.vcodec == "none") && it.acodec != null && it.acodec != "none" }
        val bestAudio = audioOnly.maxByOrNull { if (it.abr > 0) it.abr else it.tbr }
        // Audio size: from the audio stream; else from the audio part of a combined video;
        // else ~128 kb/s × length (what most sites use). Shown with "~".
        val combinedAbr = formats.filter { it.acodec != null && it.acodec != "none" && it.abr > 0 }.maxOfOrNull { it.abr } ?: 0
        val bestAudioSize = bestAudio?.let { sizeOf(it, if (it.abr > 0) it.abr else it.tbr) }?.takeIf { it > 0 }
            ?: if (duration > 0) (if (combinedAbr > 0) combinedAbr else 128).toLong() * 1000 / 8 * duration else 0L
        // MP3 is re-encoded at ~128 kb/s (VBR), so its size depends only on the length.
        val mp3Size = if (duration > 0) 128L * 1000 / 8 * duration else bestAudioSize

        // Quality = the shorter side, so a vertical 1080×1920 video shows as 1080p (not 1920p).
        val video = formats.filter { it.vcodec != null && it.vcodec != "none" && (it.height > 0 || it.width > 0) }
        fun quality(f: VideoFormat) = if (f.width > 0 && f.height > 0) minOf(f.width, f.height) else maxOf(f.width, f.height)
        val byQuality = video
            .groupBy { quality(it) }
            .mapValues { (_, list) -> list.maxBy { it.tbr } } // best stream of each quality
            .toSortedMap(compareByDescending { it })

        val choices = mutableListOf<Choice>()
        val top = byQuality.values.firstOrNull()
        val topSize = top?.let { f -> sizeOf(f, f.tbr).let { v -> if (v > 0 && hasNoAudio(f)) v + bestAudioSize else v } } ?: 0L
        choices += Choice("BEST", BEST, topSize, "MP4")
        byQuality.forEach { (q, f) ->
            if (q in listOf(2160, 1440, 1080, 720, 480, 360, 240, 144) || byQuality.size <= 6) {
                val id = f.formatId
                // Exact stream picked by id; fall back to "best up to this size" if the id ever disappears.
                val selector = if (id != null) "$id+ba/$id/bv*[height<=$q]+ba/b" else "bv*[height<=$q]+ba/b[height<=$q]"
                val v = sizeOf(f, f.tbr)
                val size = if (v > 0 && hasNoAudio(f)) v + bestAudioSize else v
                choices += Choice(qualityName(q), selector, size, "MP4")
            }
        }
        choices += Choice("M4A", "ba[ext=m4a]/ba/b", bestAudioSize, "M4A")
        choices += Choice("MP3", MP3, mp3Size, "MP3")

        return Meta(info.title ?: info.fulltitle ?: url, duration, choices)
    }

    private fun hasNoAudio(f: VideoFormat) = f.acodec == null || f.acodec == "none"

    private fun qualityName(q: Int): String = when {
        q >= 2160 -> "4K"
        q >= 1440 -> "2K"
        else -> "${q}p"
    }

    /** Link points to a playlist (alone or together with a video). */
    fun hasPlaylist(url: String): Boolean {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        return u.getQueryParameter("list") != null || u.path.orEmpty().contains("/playlist")
    }

    /** Link is only a playlist, with no single video in it. */
    fun isPlaylistOnly(url: String): Boolean {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        return hasPlaylist(url) && u.getQueryParameter("v") == null && !url.contains("youtu.be/")
    }

    data class Entry(val index: Int, val title: String, val durationSec: Int)
    data class Playlist(val title: String, val entries: List<Entry>)

    /** The videos in a playlist (titles only, fast: pages are not opened one by one). */
    fun playlistEntries(ctx: Context, url: String): Playlist {
        ensureInit(ctx)
        var lastError: Exception? = null
        for (attempt in attemptsFor(url)) {
            try {
                val req = YoutubeDLRequest(url)
                    .addOption("--yes-playlist")
                    .addOption("--flat-playlist")
                    .addOption("-J")
                applyAttempt(req, ctx, url, attempt)
                val out = YoutubeDL.getInstance().execute(req).out
                val o = org.json.JSONObject(out.substring(out.indexOf('{')))
                val arr = o.optJSONArray("entries") ?: org.json.JSONArray()
                val entries = (0 until arr.length()).mapNotNull { i ->
                    val e = arr.optJSONObject(i) ?: return@mapNotNull null
                    Entry(
                        index = i + 1,
                        title = e.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "#${i + 1}",
                        durationSec = e.optDouble("duration", 0.0).let { if (it.isNaN()) 0 else it.toInt() },
                    )
                }
                if (entries.isEmpty()) throw IllegalStateException("empty playlist")
                worked(url, attempt)
                return Playlist(o.optString("title").takeIf { it.isNotBlank() && it != "null" } ?: "Playlist", entries)
            } catch (e: Exception) {
                lastError = e
                if (!isSignInError(e)) break
            }
        }
        throw lastError ?: IllegalStateException("playlist")
    }

    /** [1,2,3,5,7,8] → "1-3,5,7-8" (what yt-dlp --playlist-items accepts). */
    fun itemsSpec(indexes: List<Int>): String {
        val s = indexes.sorted()
        val parts = mutableListOf<String>()
        var i = 0
        while (i < s.size) {
            var j = i
            while (j + 1 < s.size && s[j + 1] == s[j] + 1) j++
            parts += if (j > i) "${s[i]}-${s[j]}" else "${s[i]}"
            i = j + 1
        }
        return parts.joinToString(",")
    }

    /** Quality list used for whole playlists (no per-video info needed). */
    fun genericChoices(): List<Choice> = listOf(
        Choice("BEST", BEST, 0, "MP4"),
        Choice("1080p", "bv*[height<=1080]+ba/b[height<=1080]", 0),
        Choice("720p", "bv*[height<=720]+ba/b[height<=720]", 0),
        Choice("480p", "bv*[height<=480]+ba/b[height<=480]", 0),
        Choice("360p", "bv*[height<=360]+ba/b[height<=360]", 0),
        Choice("M4A", "ba[ext=m4a]/ba/b", 0, "M4A"),
        Choice("MP3", MP3, 0, "MP3"),
    )

    /**
     * Your sign-in from the built-in browser, written as a cookies.txt file (the format yt-dlp
     * officially accepts). YouTube's "Please sign in / not a bot" check passes with it.
     * Kept in the app's private storage; null when you are not signed in to that site.
     */
    fun cookieFile(ctx: Context, url: String): java.io.File? = runCatching {
        val host = Uri.parse(url).host?.lowercase() ?: return null
        val parts = host.split('.')
        val site = if (parts.size >= 2) parts.takeLast(2).joinToString(".") else host
        // YouTube sign-in also lives on google.com.
        val domains = buildList {
            add(site)
            if (site == "youtube.com" || site == "youtu.be") { add("youtube.com"); add("google.com") }
        }.distinct()
        val cm = android.webkit.CookieManager.getInstance()
        val lines = StringBuilder("# Netscape HTTP Cookie File\n")
        var count = 0
        val expires = System.currentTimeMillis() / 1000 + 180L * 24 * 3600
        for (d in domains) {
            val seen = HashSet<String>()
            for (sub in listOf("https://www.$d", "https://m.$d", "https://$d", "https://accounts.$d")) {
                val raw = cm.getCookie(sub) ?: continue
                for (pair in raw.split(';')) {
                    val name = pair.substringBefore('=').trim()
                    val value = pair.substringAfter('=', "").trim()
                    if (name.isEmpty() || !seen.add(name)) continue
                    lines.append(".$d\tTRUE\t/\tTRUE\t$expires\t$name\t$value\n")
                    count++
                }
            }
        }
        if (count == 0) return null
        val f = java.io.File(ctx.cacheDir, "cookies-$site.txt")
        f.writeText(lines.toString())
        f
    }.getOrNull()

    fun cancel(id: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
    }
}
