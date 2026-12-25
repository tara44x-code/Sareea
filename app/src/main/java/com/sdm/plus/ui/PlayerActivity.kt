package com.sdm.plus.ui

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.util.Rational
import android.util.TypedValue
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sdm.plus.R
import com.sdm.plus.engine.FileUtils
import com.sdm.plus.engine.Subtitles
import com.sdm.plus.player.PlayerPrefs
import com.sdm.plus.service.PlayerHolder
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** How the picture fills the screen. */
enum class ResizeChoice(val label: Int) {
    AUTO(R.string.p_fit_auto), FIT(R.string.p_fit_fit), FILL(R.string.p_fit_fill),
    STRETCH(R.string.p_fit_stretch), ORIGINAL(R.string.p_fit_original),
}

/** A subtitle file that belongs to a video (saved next to it, chosen from files, or downloaded online). */
data class SubSrc(val uri: String, val name: String) {
    val lang: String? get() = name.substringBeforeLast('.').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..3 && it.all(Char::isLetter) }
    val ext: String get() = name.substringAfterLast('.', "").lowercase()
}

data class PlayItem(val uri: String, val title: String, val subs: List<SubSrc>, val mime: String? = null)

/**
 * SDM player: swipe for brightness / volume / seeking, double tap ±10 s, pinch to zoom, hold for 2×,
 * lock, speed, display modes, picture-in-picture, sleep timer, resume, next/previous in the folder,
 * audio and subtitle tracks, subtitle look and delay, subtitles from files and from OpenSubtitles.
 * Hardware decoding up to the phone's best (4K/HDR when supported), FFmpeg for AC3/DTS sound.
 */
@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {

    lateinit var player: ExoPlayer
        private set
    lateinit var view: PlayerView
        private set
    lateinit var prefs: PlayerPrefs
        private set
    private val main = Handler(Looper.getMainLooper())
    private lateinit var audio: AudioManager

    private var items: List<PlayItem> = emptyList()
    private val addedSubs = HashMap<Int, MutableList<SubSrc>>()
    private var growing = false
    private var pendingSubLabel: String? = null

    // ------------------------------------------------------------------ state read by the screen
    var title by mutableStateOf("")
    var isPlaying by mutableStateOf(false)
    var position by mutableLongStateOf(0L)
    var duration by mutableLongStateOf(0L)
    var buffered by mutableLongStateOf(0L)
    var speed by mutableFloatStateOf(1f)
    var resize by mutableStateOf(ResizeChoice.AUTO)
    var zoom by mutableFloatStateOf(1f)
    var locked by mutableStateOf(false)
    var inPip by mutableStateOf(false)
    var videoW by mutableIntStateOf(0)
    var videoH by mutableIntStateOf(0)
    var hasNext by mutableStateOf(false)
    var hasPrev by mutableStateOf(false)
    var tracks by mutableStateOf(Tracks.EMPTY)
    var sleepAt by mutableLongStateOf(0L) // 0 = off, -1 = end of this video
    var subDelayMs by mutableLongStateOf(0L)
    var resumedAt by mutableLongStateOf(0L)
    var decoderInfo by mutableStateOf("")
    var orientationLock by mutableIntStateOf(0) // 0 auto, 1 landscape, 2 portrait

    // ------------------------------------------------------------------ music
    val tap get() = PlayerHolder.tap
    /** The file has sound only (music): the visualizer is shown and it plays in the background. */
    var audioOnly by mutableStateOf(false)
    var vizMode by mutableStateOf(VizMode.VINYL)
    var artwork by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    var artist by mutableStateOf("")
    var bgVideo by mutableStateOf(false)

    // ------------------------------------------------------------------ equalizer
    val audioSessionId get() = PlayerHolder.audioSessionId
    var eq: android.media.audiofx.Equalizer?
        get() = PlayerHolder.eq
        private set(v) { PlayerHolder.eq = v }
    var bassBoost: android.media.audiofx.BassBoost?
        get() = PlayerHolder.bassBoost
        private set(v) { PlayerHolder.bassBoost = v }
    var eqOn by mutableStateOf(false)

    /** Creates the phone's equalizer for this player and puts back your saved settings. */
    fun ensureEq() {
        if (eq == null) eq = runCatching { android.media.audiofx.Equalizer(0, audioSessionId) }.getOrNull()
        if (bassBoost == null) bassBoost = runCatching { android.media.audiofx.BassBoost(0, audioSessionId) }.getOrNull()
        val e = eq ?: return
        runCatching {
            if (prefs.eqPreset >= 0 && prefs.eqPreset < e.numberOfPresets) e.usePreset(prefs.eqPreset.toShort())
            else prefs.eqLevels.split(',').mapNotNull { it.toShortOrNull() }.forEachIndexed { i, l -> if (i < e.numberOfBands) e.setBandLevel(i.toShort(), l) }
            bassBoost?.takeIf { it.strengthSupported }?.setStrength(prefs.bass.toShort())
        }
        setEqEnabled(prefs.eqOn)
    }

    fun setEqEnabled(on: Boolean) {
        prefs.eqOn = on
        eqOn = on
        runCatching { eq?.enabled = on }
        runCatching { bassBoost?.enabled = on && prefs.bass > 0 }
    }

    fun saveEqLevels() {
        val e = eq ?: return
        prefs.eqPreset = -1
        prefs.eqLevels = (0 until e.numberOfBands).joinToString(",") { e.getBandLevel(it.toShort()).toString() }
    }

    // ------------------------------------------------------------------ lyrics
    var lyrics by mutableStateOf<List<com.sdm.plus.player.Lyrics.Line>?>(null)
    var showLyrics by mutableStateOf(true)
    var lyricsSearching by mutableStateOf(false)

    private fun loadLyrics() {
        lyrics = null
        val key = player.currentMediaItem?.mediaId ?: return
        com.sdm.plus.player.Lyrics.saved(this, key)?.let { lyrics = it; return }
        if (!showLyrics || !audioOnly) return
        val t = title; val ar = artist.substringBefore(" • "); val dur = (player.duration.takeIf { it > 0 } ?: 0) / 1000
        lyricsSearching = true
        Thread {
            val lrc = runCatching { com.sdm.plus.player.Lyrics.online(t, ar, dur) }.getOrNull()
            main.post {
                lyricsSearching = false
                if (lrc != null && player.currentMediaItem?.mediaId == key) {
                    com.sdm.plus.player.Lyrics.save(this, key, lrc)
                    lyrics = com.sdm.plus.player.Lyrics.parse(lrc)
                }
            }
        }.start()
    }

    fun toggleLyrics() {
        showLyrics = !showLyrics
        prefs.showLyrics = showLyrics
        if (showLyrics && lyrics == null) loadLyrics()
    }

    /** A .lrc file picked from the phone, for this song (kept for next time). */
    fun addLyricsFromUri(src: Uri) {
        val key = player.currentMediaItem?.mediaId ?: return
        runCatching {
            val text = com.sdm.plus.player.SubText.decode(contentResolver.openInputStream(src)!!.use { it.readBytes() })
            val parsed = com.sdm.plus.player.Lyrics.parse(text) ?: error("no times")
            com.sdm.plus.player.Lyrics.save(this, key, text)
            lyrics = parsed
            showLyrics = true; prefs.showLyrics = true
        }.onFailure { Toast.makeText(this, R.string.lyr_bad_file, Toast.LENGTH_LONG).show() }
    }

    // ------------------------------------------------------------------ shuffle / repeat / fade
    var shuffle by mutableStateOf(false)
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF)
    var fade by mutableStateOf(true)

    fun toggleShuffle() { player.shuffleModeEnabled = !player.shuffleModeEnabled }
    fun cycleRepeat() {
        player.repeatMode = when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
    fun toggleFade() { fade = !fade; prefs.fade = fade; if (!fade) player.volume = 1f }

    /** Music: each song fades in, and fades out into the next one. */
    private val fader = object : Runnable {
        override fun run() {
            if (audioOnly && fade && player.isPlaying) {
                val pos = player.currentPosition
                val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
                var v = 1f
                if (dur > 6000 && player.hasNextMediaItem() && player.repeatMode != Player.REPEAT_MODE_ONE) v = minOf(v, (dur - pos) / 2500f)
                if (pos < 1500) v = minOf(v, 0.15f + pos / 1500f)
                player.volume = v.coerceIn(0.05f, 1f)
            } else if (player.volume != 1f && (!fade || !audioOnly)) player.volume = 1f
            main.postDelayed(this, 60)
        }
    }

    private var speedRestored = false

    fun cycleViz() {
        vizMode = VizMode.entries[(vizMode.ordinal + 1) % VizMode.entries.size]
        prefs.vizMode = vizMode.ordinal
    }

    fun toggleBgVideo() {
        bgVideo = !bgVideo
        prefs.bgVideo = bgVideo
    }

    /** Leaving the player keeps the sound playing: always for music, for videos when chosen. */
    private fun playsInBackground() = audioOnly || bgVideo

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = PlayerPrefs(this)
        audio = getSystemService(AudioManager::class.java)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawableResource(android.R.color.black)
        // Use the whole screen, also around the camera cut-out.
        if (Build.VERSION.SDK_INT >= 30) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideBars()

        resize = ResizeChoice.entries.getOrElse(prefs.resize) { ResizeChoice.AUTO }

        // The app's one player (lives in the background service, so music outlives this screen).
        PlayerHolder.screenOpen = true
        player = PlayerHolder.get(this)
        if (prefs.eqOn) ensureEq()
        vizMode = VizMode.entries.getOrElse(prefs.vizMode) { VizMode.VINYL }
        bgVideo = prefs.bgVideo
        // Share the player with Android (notification, lock screen, headphone buttons).
        runCatching { startService(Intent(this, com.sdm.plus.service.PlaybackService::class.java).putExtra(com.sdm.plus.service.PlaybackService.EXTRA_FROM_SCREEN, true)) }
        player.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguages(*(prefs.subLangs.split(',').map { it.trim() }.filter { it.isNotEmpty() } + java.util.Locale.getDefault().language).toTypedArray())
            .setPreferredAudioLanguages(java.util.Locale.getDefault().language)
            .setSelectUndeterminedTextLanguage(true)
            .build()

        view = PlayerView(this).apply {
            useController = false
            setShutterBackgroundColor(Color.BLACK)
            setKeepContentOnPlayerReset(true)
            player = this@PlayerActivity.player
        }
        applySubtitleStyle()
        applyResize()

        player.addListener(listener)
        analytics = object : AnalyticsListener {
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                decoderInfo = decoderName
            }

            override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
                val fps = if (format.frameRate > 0) " • %.0f fps".format(format.frameRate) else ""
                val hdr = if (format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_ST2084 || format.colorInfo?.colorTransfer == C.COLOR_TRANSFER_HLG) " • HDR" else ""
                videoFormat = "${format.width}×${format.height}$fps$hdr • ${format.sampleMimeType?.substringAfter('/') ?: ""}"
            }

            override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: androidx.media3.common.Format, decoderReuseEvaluation: DecoderReuseEvaluation?) {
                audioFormat = "${format.sampleMimeType?.substringAfter('/') ?: ""} • ${format.channelCount}ch"
            }

            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                audioDecoder = decoderName
            }
        }
        player.addAnalyticsListener(analytics!!)

        setContent {
            SDMTheme { PlayerScreen(this) }
        }
        fade = prefs.fade
        showLyrics = prefs.showLyrics
        load(intent, savedInstanceState?.getLong("pos") ?: -1L)
        startTicker()
        main.post(fader)
    }

    private var analytics: AnalyticsListener? = null

    var videoFormat by mutableStateOf("")
    var audioFormat by mutableStateOf("")
    var audioDecoder by mutableStateOf("")

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        saveCurrentPosition()
        load(intent, -1L)
    }

    // ------------------------------------------------------------------ loading

    private fun load(intent: Intent, restorePos: Long) {
        val asked = parseItems(intent)
        if (asked.isEmpty()) {
            // Opened from the notification or the widget: show what is playing now.
            if (player.mediaItemCount > 0 && PlayerHolder.items.isNotEmpty()) {
                items = PlayerHolder.items
                single = PlayerHolder.single; base = PlayerHolder.base
                isPlaying = player.isPlaying
                tracks = player.currentTracks
                listener.onTracksChanged(player.currentTracks)
                listener.onMediaMetadataChanged(player.mediaMetadata)
                refreshMeta()
                return
            }
            return finish()
        }
        items = asked
        PlayerHolder.items = items
        iptvMode = intent.getBooleanExtra(EXTRA_LIVE, false)
        lastChannel = -1
        addedSubs.clear()
        subDelayMs = 0
        growing = intent.getBooleanExtra(EXTRA_GROWING, false)
        val index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, items.lastIndex)
        scannedSubs.clear()
        autoSubs(index, now = true)
        val start = if (restorePos >= 0) restorePos else prefs.position(items[index].uri)
        resumedAt = if (restorePos < 0 && start > 0) start else 0
        // A long list (IPTV: thousands of channels) handed to the player at once fills the memory
        // (the app closed with OutOfMemoryError): then the player gets only the current item, and
        // next / previous / channel change load the next one.
        single = iptvMode || items.size > SINGLE_FROM
        base = index
        PlayerHolder.single = single; PlayerHolder.base = base
        if (single) player.setMediaItem(build(index), start.coerceAtLeast(0))
        else player.setMediaItems(items.indices.map { build(it) }, index, start.coerceAtLeast(0))
        player.shuffleModeEnabled = intent.getBooleanExtra(EXTRA_SHUFFLE, false)
        player.prepare()
        player.play()
        refreshMeta()
    }

    private fun parseItems(intent: Intent): List<PlayItem> {
        if (intent.getBooleanExtra(EXTRA_HANDOFF, false)) handoff?.let { handoff = null; return it }
        intent.getStringExtra(EXTRA_PLAYLIST)?.let { raw ->
            return runCatching {
                val a = JSONArray(raw)
                (0 until a.length()).map { i ->
                    val o = a.getJSONObject(i)
                    val s = o.optJSONArray("subs") ?: JSONArray()
                    PlayItem(
                        o.getString("uri"), o.optString("title"),
                        (0 until s.length()).map { j -> s.getJSONObject(j).let { SubSrc(it.getString("uri"), it.getString("name")) } },
                        o.optString("mime").takeIf { it.isNotEmpty() },
                    )
                }
            }.getOrDefault(emptyList())
        }
        val uri = intent.data ?: return emptyList()
        // A stream link from another app ("Open with") may say it is HLS / DASH only by its type.
        val mime = intent.type?.lowercase()?.let { t ->
            when {
                "mpegurl" in t -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
                "dash+xml" in t -> androidx.media3.common.MimeTypes.APPLICATION_MPD
                else -> null
            }
        }
        return listOf(PlayItem(uri.toString(), intent.getStringExtra(EXTRA_TITLE).orEmpty(), emptyList(), mime))
    }

    private fun subsOf(i: Int): List<SubSrc> = items[i].subs + addedSubs[i].orEmpty()

    // ------------------------------------------------------------------ subtitles found next to the video

    private val scannedSubs = HashSet<String>()
    private val prefLang by lazy { com.sdm.plus.data.Settings(this).captureSubLang.takeIf { it == "ar" || it == "en" } ?: "ar" }

    /**
     * Looks in the video's folder for its subtitle files (same name, Film.ar.srt, same episode, …).
     * [now]: before the video starts (the first one); otherwise in the background, then shown.
     */
    private fun autoSubs(i: Int, now: Boolean) {
        val item = items.getOrNull(i) ?: return
        if (item.subs.isNotEmpty() || !scannedSubs.add(item.uri)) return
        if (item.uri.contains("/audio/") || com.sdm.plus.engine.FileUtils.categoryOf(item.title) == "Music") return
        val find = {
            com.sdm.plus.player.VideoLibrary.pathOf(this, Uri.parse(item.uri))
                ?.let { com.sdm.plus.player.VideoLibrary.findSubs(this, it, prefLang) }.orEmpty()
        }
        if (now) {
            val found = runCatching { find() }.getOrDefault(emptyList())
            if (found.isNotEmpty()) addedSubs.getOrPut(i) { mutableListOf() }.addAll(found)
            return
        }
        Thread {
            val found = runCatching { find() }.getOrDefault(emptyList())
            if (found.isEmpty()) return@Thread
            main.post {
                if (isDestroyed || items.getOrNull(i)?.uri != item.uri) return@post
                addedSubs.getOrPut(i) { mutableListOf() }.addAll(found)
                if (cur() == i) rebuildCurrent()
            }
        }.start()
    }

    /** The video with its subtitle files (shifted when a delay is set). */
    private fun build(i: Int): MediaItem {
        val it = items[i]
        val all = subsOf(i)
        // Shown by itself: your language, else (only subtitles with no language) the first one.
        // ("~ …": found in the folder but maybe not this video's, so only in the menu.)
        val sure = all.filterNot { s -> s.name.startsWith("~ ") }
        val defaultSub = sure.firstOrNull { s -> s.lang == prefLang }
            ?: sure.firstOrNull { s -> s.lang == "ar" }
            ?: sure.firstOrNull()?.takeIf { _ -> sure.all { s -> s.lang == null } }
        val configs = all.mapNotNull { s ->
            val uri = if (subDelayMs != 0L && i == cur()) shifted(s) ?: return@mapNotNull null else Uri.parse(s.uri)
            MediaItem.SubtitleConfiguration.Builder(uri)
                .setMimeType(
                    when {
                        subDelayMs != 0L -> MimeTypes.APPLICATION_SUBRIP
                        s.ext == "vtt" -> MimeTypes.TEXT_VTT
                        s.ext == "ass" || s.ext == "ssa" -> MimeTypes.TEXT_SSA
                        else -> MimeTypes.APPLICATION_SUBRIP
                    }
                )
                .setLanguage(s.lang)
                .setLabel(labelFor(s))
                .setSelectionFlags(if (s === defaultSub) C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        return MediaItem.Builder()
            .setUri(it.uri)
            .apply { it.mime?.let { m -> setMimeType(m) } }
            .setMediaId(it.uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).build())
            .setSubtitleConfigurations(configs)
            .build()
    }

    private fun labelFor(s: SubSrc): String = when (s.lang) {
        "ar" -> "العربية"
        "en" -> "English"
        "fr" -> "Français"
        "tr" -> "Türkçe"
        null -> s.name
        else -> s.lang!!.uppercase()
    } + if (s.name.startsWith("online-")) " (OpenSubtitles)" else if (s.name.startsWith("file-")) " ★"
        // Found in the video's folder: its file name too (there may be several Arabic ones).
        else if (s.uri.contains("/autosubs/") && s.lang != null) " · " + s.name.take(40) else ""

    /** Rebuilds the current video's subtitles (after adding one or changing the delay) without losing the place. */
    private fun rebuildCurrent() {
        val i = cur()
        val pos = player.currentPosition
        val playing = player.playWhenReady
        if (single) player.setMediaItem(build(i), pos)
        else player.setMediaItems(items.indices.map { build(it) }, i, pos)
        player.prepare()
        player.playWhenReady = playing
    }

    // ------------------------------------------------------------------ subtitles

    /** A copy of the subtitle with every time moved by [subDelayMs]. */
    private fun shifted(s: SubSrc): Uri? = runCatching {
        if (s.ext != "srt" && s.ext != "vtt") return Uri.parse(s.uri)
        val text = contentResolver.openInputStream(Uri.parse(s.uri))!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val srt = if (text.trimStart('﻿', ' ', '\n', '\r').startsWith("WEBVTT")) Subtitles.convert(text.trimStart('﻿')) else text
        val out = File(File(cacheDir, "subs").apply { mkdirs() }, "shift_${s.uri.hashCode()}_$subDelayMs.srt")
        out.writeText(Subtitles.shift(srt, subDelayMs))
        Uri.fromFile(out)
    }.getOrNull()

    fun changeDelay(deltaMs: Long) {
        subDelayMs = (subDelayMs + deltaMs).coerceIn(-60_000, 60_000)
        rebuildCurrent()
    }

    fun resetDelay() {
        subDelayMs = 0
        rebuildCurrent()
    }

    /** Subtitle file picked from the phone (copied so it keeps working). */
    fun addSubtitleFromUri(src: Uri) {
        runCatching {
            val display = contentResolver.query(src, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: "subtitle.srt"
            val ext = display.substringAfterLast('.', "srt").lowercase().takeIf { it in setOf("srt", "vtt", "ass", "ssa") } ?: "srt"
            val dir = File(filesDir, "subs").apply { mkdirs() }
            // Keep the language part (Film.ar.srt) if the file has one.
            val lang = display.substringBeforeLast('.').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..3 && it.all(Char::isLetter) }
            val out = File(dir, "file-${System.currentTimeMillis()}" + (lang?.let { ".$it" } ?: "") + ".$ext")
            val bytes = contentResolver.openInputStream(src)!!.use { it.readBytes() }
            // Old Arabic files (Windows-1256) would show as ÇáÚ…: save as proper UTF-8.
            out.writeText(com.sdm.plus.player.SubText.decode(bytes, lang), Charsets.UTF_8)
            addSubtitle(SubSrc(Uri.fromFile(out).toString(), out.name))
        }.onFailure { Toast.makeText(this, R.string.p_sub_failed, Toast.LENGTH_SHORT).show() }
    }

    /** Adds a subtitle to the current video and shows it. */
    fun addSubtitle(s: SubSrc) {
        val i = cur()
        addedSubs.getOrPut(i) { mutableListOf() }.add(s)
        pendingSubLabel = labelFor(s)
        rebuildCurrent()
        Toast.makeText(this, getString(R.string.p_sub_added, labelFor(s)), Toast.LENGTH_SHORT).show()
    }

    fun applySubtitleStyle() {
        view.subtitleView?.apply {
            setApplyEmbeddedStyles(false) // your colours/edges win over the file's
            setApplyEmbeddedFontSizes(false)
            setStyle(prefs.captionStyle())
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, prefs.subSize)
            setBottomPaddingFraction(prefs.subBottom)
        }
    }

    fun selectText(group: Tracks.Group?, index: Int) {
        val b = player.trackSelectionParameters.buildUpon()
        if (group == null) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index))
        }
        player.trackSelectionParameters = b.build()
    }

    fun selectAudio(group: Tracks.Group, index: Int) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, index)).build()
    }

    /** Film name for the online subtitle search ("Drishyam.The.Conclusion.2026.1080p.mkv" → "Drishyam The Conclusion 2026"). */
    fun searchName(): String {
        val t = items.getOrNull(cur())?.title ?: title
        var n = t.substringBeforeLast('.').takeIf { t.substringAfterLast('.', "").length in 2..4 } ?: t
        n = n.replace(Regex("[._]+"), " ")
        n = n.replace(Regex("(?i)\\b(1080p|720p|480p|2160p|4k|x264|x265|hevc|web-?dl|webrip|bluray|brrip|hdrip|aac|ddp?5\\.1|h264|h265)\\b.*"), "")
        return n.replace(Regex("\\s{2,}"), " ").trim()
    }

    // ------------------------------------------------------------------ player events

    private val listener = object : Player.Listener {
        override fun onShuffleModeEnabledChanged(enabled: Boolean) { shuffle = enabled }
        override fun onRepeatModeChanged(mode: Int) { repeat = mode }

        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            if (playing) reconnects = 0
            if (audioOnly) com.sdm.plus.extra.MusicWidget.push(this@PlayerActivity, title, artist, playing, artwork?.asAndroidBitmap())
            if (Build.VERSION.SDK_INT >= 31) runCatching { setPictureInPictureParams(pipParams()) }
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width <= 0 || videoSize.height <= 0) return
            videoW = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
            videoH = videoSize.height
            applyOrientation()
            applyResize()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
                // Next video: continue where it was left last time.
                mediaItem?.mediaId?.let { id ->
                    val p = prefs.position(id)
                    if (p > 0) {
                        player.seekTo(p)
                        resumedAt = p
                    }
                }
                if (subDelayMs != 0L) subDelayMs = 0
                zoom = 1f
                autoSubs(cur(), now = false)
            }
            refreshMeta()
            if (audioOnly) loadLyrics()
        }

        override fun onTracksChanged(t: Tracks) {
            tracks = t
            // Sound only (mp3, m4a, flac …): show the visualizer instead of a black picture.
            if (!t.isEmpty) {
                val wasAudio = audioOnly
                audioOnly = t.groups.none { it.type == C.TRACK_TYPE_VIDEO } && t.groups.any { it.type == C.TRACK_TYPE_AUDIO }
                tap.enabled = audioOnly
                if (audioOnly && !speedRestored) {
                    // Music and podcasts keep the speed you chose last time.
                    speedRestored = true
                    if (prefs.audioSpeed != 1f) player.playbackParameters = PlaybackParameters(prefs.audioSpeed)
                }
                if (audioOnly && !wasAudio) loadLyrics()
            }
            // Show the subtitle that was just added.
            pendingSubLabel?.let { label ->
                for (g in t.groups) {
                    if (g.type != C.TRACK_TYPE_TEXT) continue
                    for (k in 0 until g.length) {
                        if (g.getTrackFormat(k).label == label) {
                            pendingSubLabel = null
                            selectText(g, k)
                            return
                        }
                    }
                }
            }
        }

        override fun onMediaMetadataChanged(m: MediaMetadata) {
            artwork = m.artworkData?.let { d ->
                runCatching { android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size)?.asImageBitmap() }.getOrNull()
            }
            artist = listOfNotNull(m.artist?.toString(), m.albumTitle?.toString()).filter { it.isNotBlank() }.joinToString(" • ")
            m.title?.toString()?.takeIf { it.isNotBlank() && audioOnly }?.let { title = it }
            if (audioOnly) com.sdm.plus.extra.MusicWidget.push(this@PlayerActivity, title, artist, player.isPlaying, artwork?.asAndroidBitmap())
        }

        override fun onPlaybackParametersChanged(p: PlaybackParameters) {
            speed = p.speed
        }

        override fun onPlaybackStateChanged(state: Int) {
            // One item at a time: at the end go on to the next one (not live TV; not "stop after this one").
            if (state == Player.STATE_ENDED && single && !iptvMode && sleepAt != -1L && base < items.lastIndex) main.post { next() }
            if (state == Player.STATE_ENDED && sleepAt == -1L) sleepAt = 0
        }

        override fun onPlayerError(error: PlaybackException) {
            if (growing) {
                // The torrent has not downloaded that part yet: wait and continue from here.
                val pos = player.currentPosition
                Toast.makeText(this@PlayerActivity, R.string.player_waiting, Toast.LENGTH_SHORT).show()
                main.postDelayed({ player.seekTo(pos); player.prepare(); player.play() }, 4000)
            } else if (isOnline() && reconnects < 6 && error.errorCode != PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                // A link / live channel that dropped: connect again (live: back to the live edge).
                reconnects++
                Toast.makeText(this@PlayerActivity, R.string.link_reconnecting, Toast.LENGTH_SHORT).show()
                main.postDelayed({
                    if (player.isCurrentMediaItemLive || error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) player.seekToDefaultPosition()
                    player.prepare(); player.play()
                }, 1500L * reconnects)
            } else {
                Toast.makeText(this@PlayerActivity, getString(R.string.player_error, error.errorCodeName), Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Times the current link was connected again after it dropped (reset when it plays). */
    private var reconnects = 0

    private fun isOnline(): Boolean = (items.getOrNull(cur())?.uri ?: "").let { it.startsWith("http://") || it.startsWith("https://") }

    private fun refreshMeta() {
        title = items.getOrNull(cur())?.title.orEmpty()
        hasNext = if (single) base < items.lastIndex else player.hasNextMediaItem()
        hasPrev = if (single) base > 0 || player.currentPosition > 3000 else player.hasPreviousMediaItem()
        channelIdx = cur()
        isLive = iptvMode || player.isCurrentMediaItemLive
    }

    // ------------------------------------------------------------------ live TV (IPTV)

    /** Opened from an IPTV list: swipe sideways changes channel, channel list, last channel, recording. */
    var iptvMode by mutableStateOf(false)
    var isLive by mutableStateOf(false)
    var channelIdx by mutableIntStateOf(0)
    private var lastChannel = -1

    val channelNames: List<String> get() = items.map { it.title }
    fun currentUrl(): String = items.getOrNull(cur())?.uri.orEmpty()
    fun itemUrl(i: Int): String = items.getOrNull(i)?.uri.orEmpty()
    fun hasLastChannel() = lastChannel in items.indices && lastChannel != cur()

    fun playChannel(i: Int) {
        if (i !in items.indices) return
        val now = cur()
        if (i == now) return
        lastChannel = now
        playAt(i)
    }

    // ------------------------------------------------------------------ one item at a time (long lists)

    private var single = false
    private var base = 0
    /** The item playing now, in [items]. */
    private fun cur(): Int = if (single) base else player.currentMediaItemIndex

    /** Plays item [i] of the list (one item at a time, or a jump in the player's list). */
    private fun playAt(i: Int) {
        if (i !in items.indices) return
        if (!single) { player.seekToDefaultPosition(i); player.prepare(); player.play(); return }
        saveCurrentPosition()
        base = i; PlayerHolder.base = i
        subDelayMs = 0
        autoSubs(i, now = true)
        val start = if (iptvMode) 0L else prefs.position(items[i].uri)
        player.setMediaItem(build(i), start)
        player.prepare(); player.play()
        refreshMeta()
    }

    fun channelBy(step: Int) {
        if (items.size < 2) return
        playChannel(Math.floorMod(cur() + step, items.size))
    }

    fun backChannel() { if (hasLastChannel()) playChannel(lastChannel) }

    fun toggleRecord() {
        val url = currentUrl()
        if (!url.startsWith("http")) return
        if (com.sdm.plus.service.RecordService.isRecording(url)) com.sdm.plus.service.RecordService.stopUrl(this, url)
        else {
            com.sdm.plus.service.RecordService.start(this, url, title.ifBlank { "Live" })
            Toast.makeText(this, R.string.rec_started, Toast.LENGTH_SHORT).show()
        }
    }

    private fun startTicker() {
        main.post(object : Runnable {
            override fun run() {
                position = player.currentPosition.coerceAtLeast(0)
                duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0
                buffered = player.bufferedPosition
                if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) {
                    sleepAt = 0
                    player.pause()
                }
                main.postDelayed(this, 300)
            }
        })
    }

    // ------------------------------------------------------------------ actions used by the screen

    fun togglePlay() {
        if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
        if (player.isPlaying) player.pause() else player.play()
    }

    fun seekBy(ms: Long) = player.seekTo((player.currentPosition + ms).coerceIn(0, duration.takeIf { it > 0 } ?: Long.MAX_VALUE))

    fun next() {
        if (single) {
            // (shuffle in a very long music list: a random one)
            if (!iptvMode && player.shuffleModeEnabled && items.size > 1) { lastChannel = base; playAt((items.indices - base).random()); return }
            if (base < items.lastIndex) { lastChannel = base; playAt(base + 1) }
            return
        }
        saveCurrentPosition(); player.seekToNextMediaItem()
    }
    fun previous() {
        if (single) {
            // Like other players: back to the start first, the item before only near its start.
            if (!iptvMode && player.currentPosition > 3000) player.seekTo(0)
            else if (base > 0) { lastChannel = base; playAt(base - 1) }
            return
        }
        saveCurrentPosition(); player.seekToPreviousMediaItem()
    }

    fun setSpeedTo(s: Float) {
        player.playbackParameters = PlaybackParameters(s)
        if (audioOnly) prefs.audioSpeed = s
    }

    fun setSleep(minutes: Int) {
        // minutes: 0 = off, -1 = at the end of this video
        sleepAt = when (minutes) {
            0 -> 0
            -1 -> -1
            else -> System.currentTimeMillis() + minutes * 60_000L
        }
        player.pauseAtEndOfMediaItems = minutes == -1
    }

    fun cycleResize() {
        resize = ResizeChoice.entries[(resize.ordinal + 1) % ResizeChoice.entries.size]
        prefs.resize = resize.ordinal
        zoom = 1f
        applyResize()
    }

    fun applyResize() {
        val vw = view.width.toFloat()
        val vh = view.height.toFloat()
        var extra = 1f
        view.resizeMode = when (resize) {
            ResizeChoice.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            ResizeChoice.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            ResizeChoice.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            ResizeChoice.ORIGINAL -> {
                // Real pixel size: shrink the fitted picture back to the video's own size.
                if (videoW > 0 && vw > 0 && vh > 0) {
                    val fit = minOf(vw / videoW, vh / videoH)
                    extra = (1f / fit).coerceIn(0.2f, 4f)
                }
                AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
            ResizeChoice.AUTO -> {
                // Close to the screen's shape → fill it (almost nothing is cut); otherwise show it all.
                if (videoW > 0 && vw > 0 && vh > 0) {
                    val va = videoW.toFloat() / videoH
                    val sa = vw / vh
                    if (kotlin.math.abs(va - sa) / sa < 0.12f) AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else AspectRatioFrameLayout.RESIZE_MODE_FIT
                } else AspectRatioFrameLayout.RESIZE_MODE_FIT
            }
        }
        val s = extra * zoom
        view.videoSurfaceView?.apply { scaleX = s; scaleY = s }
    }

    fun setZoomTo(z: Float) {
        zoom = z.coerceIn(0.5f, 5f)
        applyResize()
    }

    fun cycleOrientation() {
        orientationLock = (orientationLock + 1) % 3
        applyOrientation()
    }

    private fun applyOrientation() {
        requestedOrientation = when (orientationLock) {
            1 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            2 -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> when {
                videoW <= 0 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                videoW > videoH -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }
        }
    }

    // Brightness 0..1 for this screen only (the phone's setting is not changed).
    fun brightness(): Float {
        val b = window.attributes.screenBrightness
        if (b >= 0) return b
        return runCatching { android.provider.Settings.System.getInt(contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
    }

    fun setBrightness(v: Float) {
        window.attributes = window.attributes.apply { screenBrightness = v.coerceIn(0.01f, 1f) }
    }

    fun volume(): Float = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    fun setVolume(v: Float) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (v.coerceIn(0f, 1f) * max).toInt(), 0)
    }

    // ------------------------------------------------------------------ picture in picture

    private fun pipParams(): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
        if (videoW > 0 && videoH > 0) {
            val r = videoW.toFloat() / videoH
            // Android accepts 1:2.39 … 2.39:1.
            b.setAspectRatio(if (r > 2.39f) Rational(239, 100) else if (r < 0.42f) Rational(100, 239) else Rational(videoW, videoH))
        }
        if (Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(player.isPlaying && !playsInBackground()).setSeamlessResizeEnabled(true)
        return b.build()
    }

    fun enterPip() {
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            Toast.makeText(this, R.string.p_pip_unsupported, Toast.LENGTH_SHORT).show()
            return
        }
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Home button while playing → keep watching in a small window (Android 12+ does this by itself);
        // music and "sound in background" keep playing with the notification instead.
        if (Build.VERSION.SDK_INT < 31 && player.isPlaying && !playsInBackground()) enterPip()
    }

    /** Back while music plays: leave the player but keep the music (it stays in the notification). */
    fun leave() {
        if (player.isPlaying && playsInBackground()) moveTaskToBack(true) else finish()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (!isInPictureInPictureMode) hideBars()
    }

    // ------------------------------------------------------------------ lifecycle

    private fun hideBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
    }

    private fun saveCurrentPosition() {
        if (growing || player.isCurrentMediaItemLive) return // live TV has no place to come back to
        val id = player.currentMediaItem?.mediaId ?: return
        prefs.savePosition(id, player.currentPosition, player.duration.takeIf { it != C.TIME_UNSET } ?: 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong("pos", player.currentPosition)
    }

    override fun onPause() {
        super.onPause()
        saveCurrentPosition()
        if (audioOnly) PlayerHolder.saveQueue(this)
    }

    override fun onStop() {
        super.onStop()
        // Closing the small window (or leaving without it) stops the sound — except music and
        // "sound in background", which go on with the notification.
        if (!playsInBackground() || isFinishing) player.pause()
    }

    override fun onDestroy() {
        saveCurrentPosition()
        main.removeCallbacksAndMessages(null)
        player.removeListener(listener)
        analytics?.let { player.removeAnalyticsListener(it) }
        view.player = null
        PlayerHolder.screenOpen = false
        // Music (or "sound in background") that is playing goes on in the background service;
        // anything else stops here.
        if (player.isPlaying && playsInBackground()) {
            PlayerHolder.saveQueue(this)
            player.volume = 1f
        } else {
            // (Stopped from inside the service: a start still on its way is never dropped.)
            player.pause()
            // No service running (it never started): free the player here.
            if (!com.sdm.plus.service.PlaybackService.stopIfIdle()) PlayerHolder.release()
        }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_GROWING = "growing"
        const val EXTRA_PLAYLIST = "playlist"
        const val EXTRA_INDEX = "index"
        const val EXTRA_SHUFFLE = "shuffle"
        const val EXTRA_HANDOFF = "handoff"
        const val EXTRA_LIVE = "live"
        /** From this many items the player gets one at a time. */
        private const val SINGLE_FROM = 2000
        @Volatile private var handoff: List<PlayItem>? = null

        fun canPlay(name: String, category: String? = null): Boolean =
            FileUtils.categoryOf(name) in listOf("Video", "Music") || category in listOf("Video", "Music")

        /** One file (e.g. a torrent still downloading). */
        fun open(ctx: Context, uri: Uri, title: String, growing: Boolean = false) {
            ctx.startActivity(
                Intent(ctx, PlayerActivity::class.java)
                    .setData(uri)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_GROWING, growing)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }

        /** A list (the folder's videos) starting at [index]; next/previous move through it. */
        fun openList(ctx: Context, list: List<PlayItem>, index: Int, shuffle: Boolean = false, live: Boolean = false) {
            val a = JSONArray()
            if (list.size <= 150) for (it in list) {
                val subs = JSONArray()
                it.subs.forEach { s -> subs.put(JSONObject().put("uri", s.uri).put("name", s.name)) }
                a.put(JSONObject().put("uri", it.uri).put("title", it.title).put("subs", subs).put("mime", it.mime ?: ""))
            }
            // A long list (IPTV channels) does not fit in an Android message: handed over in memory.
            val big = list.size > 150
            if (big) handoff = list
            ctx.startActivity(
                Intent(ctx, PlayerActivity::class.java)
                    .apply { if (big) putExtra(EXTRA_HANDOFF, true) else putExtra(EXTRA_PLAYLIST, a.toString()) }
                    .putExtra(EXTRA_INDEX, index)
                    .putExtra(EXTRA_SHUFFLE, shuffle)
                    .putExtra(EXTRA_LIVE, live)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
