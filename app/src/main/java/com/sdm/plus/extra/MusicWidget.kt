package com.sdm.plus.extra

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.sdm.plus.R
import com.sdm.plus.service.PlaybackService
import com.sdm.plus.ui.MainActivity

/** Home-screen music widget: song, artist, previous / play-pause / next; tap opens the music. */
class MusicWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val p = PlaybackService.current
        // Nothing playing: show the last song played (the play button continues it).
        if (last.first.isBlank()) com.sdm.plus.service.PlayerHolder.loadQueue(context)?.let { q ->
            last = (q.first.getOrNull(q.second.first)?.title ?: "") to ""
        }
        push(context, last.first, last.second, p?.isPlaying == true, lastCover)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val p = PlaybackService.current
        when (intent.action) {
            ACTION_TOGGLE -> if (p == null) openMusic(context) else if (p.isPlaying) p.pause() else p.play()
            ACTION_NEXT -> p?.seekToNextMediaItem() ?: openMusic(context)
            ACTION_PREV -> p?.seekToPreviousMediaItem() ?: openMusic(context)
        }
    }

    companion object {
        private const val ACTION_TOGGLE = "com.sdm.plus.MUSIC_TOGGLE"
        private const val ACTION_NEXT = "com.sdm.plus.MUSIC_NEXT"
        private const val ACTION_PREV = "com.sdm.plus.MUSIC_PREV"
        const val ACTION_OPEN_MUSIC = "com.sdm.plus.OPEN_MUSIC"
        private var last = "" to ""
        private var lastCover: android.graphics.Bitmap? = null

        private fun openMusic(ctx: Context) {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).setAction(ACTION_OPEN_MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        private fun pi(ctx: Context, action: String, code: Int) = PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, MusicWidget::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Shows the song now playing on every music widget. */
        fun push(ctx: Context, title: String, artist: String, playing: Boolean, cover: android.graphics.Bitmap? = lastCover) {
            last = title to artist
            // Small copy of the cover (big pictures do not fit in a widget update).
            if (cover !== lastCover) lastCover = cover?.let { b ->
                val s = 160f / maxOf(b.width, b.height)
                if (s < 1f) android.graphics.Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
            }
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, MusicWidget::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            val v = RemoteViews(ctx.packageName, R.layout.widget_music).apply {
                setTextViewText(R.id.mw_title, title.ifBlank { ctx.getString(R.string.m_title) })
                setTextViewText(R.id.mw_artist, artist)
                setTextViewText(R.id.mw_play, if (playing) "❚❚" else "▶")
                // Moving bars while playing, still bars when paused.
                setViewVisibility(R.id.mw_eq, if (playing) android.view.View.VISIBLE else android.view.View.GONE)
                setViewVisibility(R.id.mw_eq_still, if (playing) android.view.View.GONE else android.view.View.VISIBLE)
                val c = lastCover
                if (c != null) setImageViewBitmap(R.id.mw_cover, c) else setImageViewResource(R.id.mw_cover, R.drawable.ic_stat_download)
                // Straight to the background player: works even with the app closed.
                setOnClickPendingIntent(R.id.mw_play, PlaybackService.widgetIntent(ctx, PlaybackService.ACTION_TOGGLE, 61))
                setOnClickPendingIntent(R.id.mw_next, PlaybackService.widgetIntent(ctx, PlaybackService.ACTION_NEXT, 62))
                setOnClickPendingIntent(R.id.mw_prev, PlaybackService.widgetIntent(ctx, PlaybackService.ACTION_PREV, 63))
                setOnClickPendingIntent(
                    R.id.mw_title_box,
                    PendingIntent.getActivity(
                        ctx, 64, Intent(ctx, MainActivity::class.java).setAction(ACTION_OPEN_MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            runCatching { mgr.updateAppWidget(ids, v) }
        }
    }
}
