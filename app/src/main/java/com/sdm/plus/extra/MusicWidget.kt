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
        push(context, last.first, last.second, p?.isPlaying == true)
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

        private fun openMusic(ctx: Context) {
            ctx.startActivity(Intent(ctx, MainActivity::class.java).setAction(ACTION_OPEN_MUSIC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        private fun pi(ctx: Context, action: String, code: Int) = PendingIntent.getBroadcast(
            ctx, code, Intent(ctx, MusicWidget::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        /** Shows the song now playing on every music widget. */
        fun push(ctx: Context, title: String, artist: String, playing: Boolean) {
            last = title to artist
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, MusicWidget::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            val v = RemoteViews(ctx.packageName, R.layout.widget_music).apply {
                setTextViewText(R.id.mw_title, title.ifBlank { ctx.getString(R.string.m_title) })
                setTextViewText(R.id.mw_artist, artist)
                setTextViewText(R.id.mw_play, if (playing) "❚❚" else "▶")
                setOnClickPendingIntent(R.id.mw_play, pi(ctx, ACTION_TOGGLE, 61))
                setOnClickPendingIntent(R.id.mw_next, pi(ctx, ACTION_NEXT, 62))
                setOnClickPendingIntent(R.id.mw_prev, pi(ctx, ACTION_PREV, 63))
                setOnClickPendingIntent(
                    R.id.mw_title,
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
