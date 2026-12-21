package com.sdm.plus.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.sdm.plus.R
import com.sdm.plus.player.MusicLibrary
import com.sdm.plus.ui.PlayItem
import com.sdm.plus.ui.PlayerActivity

/**
 * Plays SDM music in the background: the player lives here, so it keeps playing after the player
 * screen or the app is closed. Media notification, lock screen, headphone buttons and the music widget
 * control it. The widget can also start it with no app open (last list, else all music shuffled).
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureSession()
    }

    /** The newest start; stopping with it never drops a start that is still on its way. */
    private var lastStartId = 0

    /** True while Android shows this service as a foreground (music) service. */
    private fun inForeground() = foregroundServiceType != 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        // Any start may have been a "foreground" start (widget, notification buttons, headphones, and
        // Media3 itself when music begins). Android then wants startForeground() within seconds, else it
        // closes the app. If the service is not in front right now (e.g. the music was paused meanwhile),
        // a short placeholder is shown at once; the music notification replaces it or it is removed.
        val fromScreen = intent?.getBooleanExtra(EXTRA_FROM_SCREEN, false) == true
        val held = !fromScreen && !inForeground()
        if (held) holdForeground()

        // Android brought the service back by itself (after it closed the app, e.g. when a permission
        // was changed): with nothing to play, leave quietly.
        if (intent == null && PlayerHolder.player == null) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            safeStop()
            return START_NOT_STICKY
        }
        val action = intent?.action
        if (action in WIDGET_ACTIONS) {
            handleWidget(action!!)
        } else if (action != null && PlayerHolder.player == null) {
            // The app was closed (by you or by Android) and play was pressed on the old notification or
            // the headphones: start the last music list again, instead of closing.
            val key = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra<android.view.KeyEvent>(Intent.EXTRA_KEY_EVENT)
            val wantsPlay = key == null || key.keyCode in setOf(
                android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK,
                android.view.KeyEvent.KEYCODE_MEDIA_NEXT, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            )
            if (key == null || key.action == android.view.KeyEvent.ACTION_DOWN) {
                if (wantsPlay) handleWidget(ACTION_TOGGLE)
                else { releaseHoldSoon(); safeStop() }
            } else releaseHoldSoon()
            return START_NOT_STICKY
        } else if (held) {
            releaseHoldSoon()
        }
        ensureSession()
        val r = super.onStartCommand(intent, flags, startId)
        // Not brought back by Android after the app is closed while nothing plays.
        return if (PlayerHolder.player?.playWhenReady == true) r else START_NOT_STICKY
    }

    private var widgetPlayer: Player? = null
    private val widgetListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (PlayerHolder.screenOpen) return // the screen updates the widget itself (with the cover)
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                val m = player.mediaMetadata
                val cover = m.artworkData?.let { runCatching { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }.getOrNull() }
                val title = m.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: PlayerHolder.items.getOrNull(player.currentMediaItemIndex)?.title ?: ""
                com.sdm.plus.extra.MusicWidget.push(this@PlaybackService, title, m.artist?.toString() ?: "", player.isPlaying, cover)
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) PlayerHolder.saveQueue(this@PlaybackService)
            }
        }
    }

    private fun ensureSession() {
        val p = PlayerHolder.player ?: return
        if (widgetPlayer !== p) { widgetPlayer?.removeListener(widgetListener); p.addListener(widgetListener); widgetPlayer = p }
        if (session?.player === p) return
        session?.let { old -> removeSession(old); old.release() }
        val s = MediaSession.Builder(this, p)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 5101,
                    Intent(this, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build()
        session = s
        // Without this Android is never told about the session: no notification, no lock-screen controls.
        addSession(s)
    }

    private fun handleWidget(action: String) {
        val p = PlayerHolder.player
        if (p != null && p.mediaItemCount > 0) {
            when (action) {
                ACTION_TOGGLE -> if (p.isPlaying) p.pause() else p.play()
                ACTION_NEXT -> p.seekToNextMediaItem()
                ACTION_PREV -> p.seekToPreviousMediaItem()
            }
            releaseHoldSoon()
            return
        }
        // Nothing loaded (app closed): the last music list, else everything shuffled.
        Thread {
            val last = PlayerHolder.loadQueue(this)
            val list: List<PlayItem>; val index: Int; val pos: Long; val shuffle: Boolean
            if (last != null) {
                list = last.first; index = last.second.first; pos = last.second.second; shuffle = last.third
            } else {
                list = runCatching { MusicLibrary.songs(this) }.getOrDefault(emptyList()).map { PlayItem(it.uri, it.title, emptyList()) }
                index = if (list.isEmpty()) 0 else list.indices.random(); pos = 0; shuffle = true
            }
            main.post {
                if (list.isEmpty()) { releaseHoldSoon(); safeStop(); return@post }
                val pl = PlayerHolder.get(this)
                PlayerHolder.items = list
                pl.setMediaItems(
                    list.map { MediaItem.Builder().setUri(it.uri).setMediaId(it.uri).setMediaMetadata(MediaMetadata.Builder().setTitle(it.title).build()).build() },
                    index.coerceIn(0, list.lastIndex), pos,
                )
                pl.shuffleModeEnabled = shuffle
                pl.prepare()
                pl.play()
                ensureSession()
                releaseHoldSoon()
            }
        }.start()
    }

    // ------------------------------------------------------------------ the short "starting…" notification

    private fun holdForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(HOLD_CH, getString(R.string.m_title), NotificationManager.IMPORTANCE_LOW))
        val n: Notification = NotificationCompat.Builder(this, HOLD_CH)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.m_title))
            .setSilent(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(HOLD_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            else startForeground(HOLD_ID, n)
        }
    }

    private fun releaseHoldSoon() {
        main.postDelayed({
            val playing = PlayerHolder.player?.isPlaying == true
            val s = session
            // Playing: the music notification takes the front place; else nothing needs to stay in front.
            if (playing && s != null) runCatching { onUpdateNotification(s, true) }
            else if (foregroundServiceType != 0) runCatching { stopForeground(STOP_FOREGROUND_DETACH) }
            getSystemService(NotificationManager::class.java).cancel(HOLD_ID)
        }, 1500)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // App swiped away: music that plays goes on; paused → stop completely.
        val p = PlayerHolder.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) {
            PlayerHolder.saveQueue(this)
            safeStop()
        }
    }

    /**
     * Stops only if no other start is on its way (a "foreground" start that finds the service
     * stopped makes Android close the app), and never while music plays.
     */
    private fun safeStop() {
        if (PlayerHolder.player?.playWhenReady == true) return
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        PlayerHolder.saveQueue(this)
        session?.let { removeSession(it); it.release() }
        session = null
        widgetPlayer?.removeListener(widgetListener); widgetPlayer = null
        // The widget keeps showing the last song (its play button continues it), now paused.
        PlayerHolder.player?.let { pl ->
            com.sdm.plus.extra.MusicWidget.push(this, pl.mediaMetadata.title?.toString()
                ?: PlayerHolder.items.getOrNull(pl.currentMediaItemIndex)?.title ?: "", pl.mediaMetadata.artist?.toString() ?: "", false)
        }
        // The player screen keeps its player if it is still open.
        if (!PlayerHolder.screenOpen) PlayerHolder.release()
        main.removeCallbacksAndMessages(null)
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        /** The SDM player (same as PlayerHolder.player), for the widget and others. */
        @Volatile var current: Player? = null
        @Volatile private var instance: PlaybackService? = null
        const val EXTRA_FROM_SCREEN = "fromScreen"

        /** The player screen closed with nothing playing: stop the service safely. */
        fun stopIfIdle(): Boolean {
            val svc = instance ?: return false
            svc.main.post { svc.safeStop() }
            return true
        }

        const val ACTION_TOGGLE = "com.sdm.plus.SVC_TOGGLE"
        const val ACTION_NEXT = "com.sdm.plus.SVC_NEXT"
        const val ACTION_PREV = "com.sdm.plus.SVC_PREV"
        private val WIDGET_ACTIONS = setOf(ACTION_TOGGLE, ACTION_NEXT, ACTION_PREV)
        private const val HOLD_CH = "music_start"
        private const val HOLD_ID = 4711

        /** For the widget's buttons: works with or without the app open. */
        fun widgetIntent(ctx: Context, action: String, code: Int): PendingIntent = PendingIntent.getForegroundService(
            ctx, code, Intent(ctx, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
