package com.sdm.plus.service

import android.content.Context
import android.media.AudioManager
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import com.sdm.plus.player.AudioTap
import com.sdm.plus.ui.PlayItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The one SDM player of the app. It lives here (not in the player screen), so music keeps playing
 * after the screen or the whole app is closed; the screen, the notification and the widget all use it.
 */
@UnstableApi
object PlayerHolder {
    var player: ExoPlayer? = null
        private set
    val tap = AudioTap()
    var audioSessionId = 0
        private set
    /** What is loaded (titles, subtitle files), shared with the player screen. */
    var items: List<PlayItem> = emptyList()
    var eq: android.media.audiofx.Equalizer? = null
    var bassBoost: android.media.audiofx.BassBoost? = null
    /** Long list: the player holds only item [base] of [items]. */
    var single = false
    var base = 0
    /** The player screen is open (then it decides when to stop). */
    @Volatile var screenOpen = false

    fun get(ctx: Context): ExoPlayer {
        player?.let { return it }
        val app = ctx.applicationContext
        // FFmpeg sound (AC3, DTS …), decoder fallback, and the sound copied to the visualizer.
        val renderers = object : DefaultRenderersFactory(app) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): androidx.media3.exoplayer.audio.AudioSink? =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(androidx.media3.exoplayer.audio.TeeAudioProcessor(tap)))
                    .build()
        }
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        audioSessionId = app.getSystemService(AudioManager::class.java).generateAudioSessionId()
        // Links: follows redirects (http ↔ https), and sends the User-Agent / Referer a server wants.
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setUserAgent(com.sdm.plus.player.Streams.DEFAULT_UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000).setReadTimeoutMs(30_000)
        val dataFactory = androidx.media3.datasource.ResolvingDataSource.Factory(
            androidx.media3.datasource.DefaultDataSource.Factory(app, httpFactory)
        ) { spec ->
            val h = if (spec.uri.scheme == "http" || spec.uri.scheme == "https") com.sdm.plus.player.Streams.headersFor(spec.uri) else emptyMap()
            if (h.isEmpty()) spec else spec.withAdditionalHeaders(h)
        }
        // Live TV (MPEG-TS) streams that start between key frames still show a picture.
        val extractors = androidx.media3.extractor.DefaultExtractorsFactory()
            .setTsExtractorFlags(
                androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS or
                    androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES
            )
        val sources = androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataFactory, extractors)
        val p = ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(sources)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setHandleAudioBecomingNoisy(true) // headphones out → pause
            .setWakeMode(C.WAKE_MODE_LOCAL) // keeps playing with the screen off
            .build()
        p.setAudioSessionId(audioSessionId)
        p.setAudioAttributes(
            androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),
            true,
        )
        player = p
        PlaybackService.current = p
        return p
    }

    fun release() {
        runCatching { eq?.release(); bassBoost?.release() }
        eq = null; bassBoost = null
        player?.release()
        player = null
        PlaybackService.current = null
        items = emptyList()
    }

    // ------------------------------------------------------------------ last music list (for the widget)

    private fun queueFile(ctx: Context) = File(ctx.filesDir, "last-queue.json")

    fun saveQueue(ctx: Context) {
        val p = player ?: return
        if (items.isEmpty()) return
        runCatching {
            val a = JSONArray()
            items.forEach { a.put(JSONObject().put("uri", it.uri).put("title", it.title)) }
            queueFile(ctx).writeText(
                JSONObject().put("items", a).put("index", if (single) base else p.currentMediaItemIndex).put("pos", p.currentPosition)
                    .put("shuffle", p.shuffleModeEnabled).toString()
            )
        }
    }

    /** (items, index, position, shuffle) of the last music list, or null. */
    fun loadQueue(ctx: Context): Triple<List<PlayItem>, Pair<Int, Long>, Boolean>? = runCatching {
        val o = JSONObject(queueFile(ctx).readText())
        val a = o.getJSONArray("items")
        val list = (0 until a.length()).map { a.getJSONObject(it).let { e -> PlayItem(e.getString("uri"), e.optString("title"), emptyList()) } }
        if (list.isEmpty()) null else Triple(list, o.optInt("index") to o.optLong("pos"), o.optBoolean("shuffle"))
    }.getOrNull()
}
