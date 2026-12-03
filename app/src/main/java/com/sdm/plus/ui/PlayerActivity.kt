package com.sdm.plus.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.sdm.plus.R
import com.sdm.plus.engine.FileUtils

/**
 * SDM player: plays finished downloads, and torrents while they are still downloading
 * ([EXTRA_GROWING]: when it reaches the part not downloaded yet, it waits and continues).
 * Speed, audio track and subtitles are in the gear button; tap the screen-fit button to zoom.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerActivity : Activity() {

    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private val main = Handler(Looper.getMainLooper())
    private var growing = false
    private var resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }

        val uri = intent.data ?: return finish()
        val title = intent.getStringExtra(EXTRA_TITLE) ?: ""
        growing = intent.getBooleanExtra(EXTRA_GROWING, false)

        view = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowSubtitleButton(true)
            setShowNextButton(false)
            setShowPreviousButton(false)
            controllerAutoShow = true
            setFullscreenButtonClickListener { cycleFit() }
        }
        val titleView = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 1
            setPadding(48, 36, 48, 12)
            setShadowLayer(6f, 0f, 0f, Color.BLACK)
        }
        view.setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> titleView.visibility = v })
        val root = FrameLayout(this)
        root.addView(view)
        root.addView(titleView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        setContentView(root)

        val p = ExoPlayer.Builder(this)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        player = p
        view.player = p
        p.setMediaItem(mediaItem(uri))
        // Arabic subtitles first when the film has them, then the phone's language.
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setPreferredTextLanguages("ar", java.util.Locale.getDefault().language)
            .setSelectUndeterminedTextLanguage(true)
            .build()
        p.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                // Wide video → landscape, tall video → portrait, audio → as the phone is held.
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                requestedOrientation = if (videoSize.width > videoSize.height)
                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            }

            override fun onPlayerError(error: PlaybackException) {
                if (growing) {
                    // Reached the part that is not downloaded yet: wait a bit, then continue from here.
                    val pos = p.currentPosition
                    Toast.makeText(this@PlayerActivity, R.string.player_waiting, Toast.LENGTH_SHORT).show()
                    main.postDelayed({
                        player?.let { it.setMediaItem(mediaItem(uri), pos); it.prepare(); it.play() }
                    }, 4000)
                } else {
                    Toast.makeText(this@PlayerActivity, getString(R.string.player_error, error.errorCodeName), Toast.LENGTH_LONG).show()
                }
            }
        })
        val start = savedInstanceState?.getLong("pos") ?: 0L
        if (start > 0) p.seekTo(start)
        p.prepare()
        p.play()
    }

    /** The film plus its subtitle files (same folder, same name: Film.ar.srt …). */
    private fun mediaItem(uri: Uri): MediaItem {
        val subUris = intent.getStringArrayListExtra(EXTRA_SUBS).orEmpty()
        val subNames = intent.getStringArrayListExtra(EXTRA_SUB_NAMES).orEmpty()
        val configs = subUris.mapIndexed { i, s ->
            val name = subNames.getOrNull(i).orEmpty()
            val ext = name.substringAfterLast('.', "").lowercase()
            val lang = name.substringBeforeLast('.').substringAfterLast('.', "").lowercase().takeIf { it.length in 2..3 }
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(s))
                .setMimeType(
                    when (ext) {
                        "vtt" -> MimeTypes.TEXT_VTT
                        "ass", "ssa" -> MimeTypes.TEXT_SSA
                        else -> MimeTypes.APPLICATION_SUBRIP
                    }
                )
                .setLanguage(lang)
                .setLabel(
                    when (lang) {
                        "ar" -> "العربية"
                        "en" -> "English"
                        else -> lang ?: name
                    }
                )
                .setSelectionFlags(if (lang == "ar") C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
        return MediaItem.Builder().setUri(uri).setSubtitleConfigurations(configs).build()
    }

    private fun cycleFit() {
        resizeMode = when (resizeMode) {
            AspectRatioFrameLayout.RESIZE_MODE_FIT -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            AspectRatioFrameLayout.RESIZE_MODE_ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        view.resizeMode = resizeMode
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong("pos", it.currentPosition) }
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_GROWING = "growing"
        const val EXTRA_SUBS = "subs"
        const val EXTRA_SUB_NAMES = "subNames"

        fun canPlay(name: String, category: String? = null): Boolean =
            FileUtils.categoryOf(name) in listOf("Video", "Music") || category in listOf("Video", "Music")

        /** [subs] = (uri, file name) of subtitles saved with the film. */
        fun open(ctx: Context, uri: Uri, title: String, growing: Boolean = false, subs: List<Pair<String, String>> = emptyList()) {
            ctx.startActivity(
                Intent(ctx, PlayerActivity::class.java)
                    .setData(uri)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_GROWING, growing)
                    .putStringArrayListExtra(EXTRA_SUBS, ArrayList(subs.map { it.first }))
                    .putStringArrayListExtra(EXTRA_SUB_NAMES, ArrayList(subs.map { it.second }))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
