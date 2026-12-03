package com.sdm.plus.extra

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import android.text.format.Formatter
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.sdm.plus.App
import com.sdm.plus.R
import com.sdm.plus.engine.FileUtils
import com.sdm.plus.engine.MediaSupport
import com.sdm.plus.engine.TorrentSupport
import com.sdm.plus.model.Status
import com.sdm.plus.service.Notifications
import com.sdm.plus.ui.MainActivity

/** Shared intents for the widget, the quick notification and the quick-settings tile. */
object QuickAdd {
    const val ACTION_DOWNLOAD = "com.sdm.plus.DOWNLOAD_LINK"
    const val ACTION_BROWSER = "com.sdm.plus.OPEN_BROWSER"
    private const val CH_QUICK = "quick"
    private const val QUICK_ID = 77

    fun pasteIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 31, Intent(ctx, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun browserIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 32, Intent(ctx, MainActivity::class.java).setAction(ACTION_BROWSER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun appIntent(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 33, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The quiet notification with "Download copied link" — shown while the setting is on. */
    fun updateNotification(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (!App.instance.settings.quickNotif) {
            nm.cancel(QUICK_ID)
            return
        }
        nm.createNotificationChannel(
            NotificationChannel(CH_QUICK, ctx.getString(R.string.quick_channel), NotificationManager.IMPORTANCE_MIN)
        )
        val n: Notification = NotificationCompat.Builder(ctx, CH_QUICK)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setColor(0xFF9B5CFF.toInt())
            .setContentTitle(ctx.getString(R.string.quick_title))
            .setContentText(ctx.getString(R.string.quick_text))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(pasteIntent(ctx))
            .addAction(0, ctx.getString(R.string.quick_paste), pasteIntent(ctx))
            .addAction(0, ctx.getString(R.string.browser), browserIntent(ctx))
            .build()
        Notifications.notify(ctx, QUICK_ID, n)
    }
}

/**
 * Invisible screen that reads the copied link (Android only allows that while an app is in front),
 * starts it, and closes. Opened from the widget, the notification and the quick tile.
 */
class ClipActivity : Activity() {
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Window must have focus before the clipboard can be read: see onWindowFocusChanged.
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || done) return
        done = true
        val cm = getSystemService(ClipboardManager::class.java)
        val text = runCatching { cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() }.getOrNull()
        val url = FileUtils.extractUrls(text).firstOrNull()
            ?: text?.trim()?.takeIf { it.startsWith("magnet:", true) }
        when {
            url == null -> Toast.makeText(this, R.string.quick_no_link, Toast.LENGTH_LONG).show()
            // Videos and torrents need a choice (quality / files): open the app on that step.
            MediaSupport.isMediaSite(url) || TorrentSupport.isTorrentLink(url) -> startActivity(
                Intent(this, MainActivity::class.java).setAction(QuickAdd.ACTION_DOWNLOAD)
                    .putExtra(Intent.EXTRA_TEXT, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            else -> {
                App.instance.engine.addAuto(listOf(url))
                Toast.makeText(this, getString(R.string.quick_started, FileUtils.nameFrom(null, url, null)), Toast.LENGTH_SHORT).show()
            }
        }
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}

/** Quick-settings tile: pull down the status bar → "SDM+" → downloads the copied link. */
class QuickTile : TileService() {
    override fun onClick() {
        super.onClick()
        val i = Intent(this, ClipActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 34, i, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(i)
        }
    }
}

/** Home-screen widget: live status + Paste & download, Browser, Downloads. */
class SdmWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        push(context)
    }

    companion object {
        private var last = 0L

        /** Refresh all SDM+ widgets (throttled unless [force]). */
        fun push(ctx: Context, force: Boolean = true) {
            val now = System.currentTimeMillis()
            if (!force && now - last < 2000) return
            last = now
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = runCatching { mgr.getAppWidgetIds(ComponentName(ctx, SdmWidget::class.java)) }.getOrNull() ?: return
            if (ids.isEmpty()) return
            val items = runCatching { App.instance.engine.items.value }.getOrDefault(emptyList())
            val active = items.filter { it.status.isActive }
            val speed = active.sumOf { it.speedBps }
            val status = when {
                active.isNotEmpty() -> ctx.getString(R.string.notif_downloading, active.size) +
                    (if (speed > 0) " • " + Formatter.formatShortFileSize(ctx, speed) + "/s" else "")
                else -> ctx.getString(R.string.widget_idle, items.count { it.status == Status.COMPLETED })
            }
            val v = RemoteViews(ctx.packageName, R.layout.widget_sdm).apply {
                setTextViewText(R.id.w_status, status)
                val sized = active.filter { it.totalBytes > 0 }
                val total = sized.sumOf { it.totalBytes }
                if (total > 0) {
                    setViewVisibility(R.id.w_progress, android.view.View.VISIBLE)
                    setProgressBar(R.id.w_progress, 100, (sized.sumOf { it.downloadedBytes } * 100 / total).toInt(), false)
                } else setViewVisibility(R.id.w_progress, android.view.View.GONE)
                setOnClickPendingIntent(R.id.w_paste, QuickAdd.pasteIntent(ctx))
                setOnClickPendingIntent(R.id.w_browser, QuickAdd.browserIntent(ctx))
                setOnClickPendingIntent(R.id.w_list, QuickAdd.appIntent(ctx))
                setOnClickPendingIntent(R.id.w_title, QuickAdd.appIntent(ctx))
            }
            runCatching { mgr.updateAppWidget(ids, v) }
        }
    }
}
