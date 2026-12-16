package com.sdm.plus.service

import android.app.PendingIntent
import android.content.Intent
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.sdm.plus.ui.PlayerActivity

/**
 * Keeps the SDM player sounding in the background (music, or a video's sound when chosen):
 * a media notification with play/pause/next/previous, lock-screen and headphone buttons.
 * The player itself belongs to [PlayerActivity]; this service only shares it with Android.
 */
@UnstableApi
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        ensureSession()
    }

    /** Each time the player screen starts us: a session for its player, registered with Android. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureSession()
        return super.onStartCommand(intent, flags, startId)
    }

    private fun ensureSession() {
        val p = current ?: return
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

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away while paused: stop completely.
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        /** The player of the open SDM player screen. */
        @Volatile var current: Player? = null
    }
}
