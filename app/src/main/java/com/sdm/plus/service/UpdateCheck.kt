package com.sdm.plus.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.sdm.plus.App
import com.sdm.plus.R
import com.sdm.plus.engine.Updater
import com.sdm.plus.ui.MainActivity
import java.util.concurrent.TimeUnit

/**
 * Looks for a new SDM+ version every few hours (also when the app is closed) and shows a notification:
 * "Update" downloads and installs it, "Ignore" skips that version.
 */
object UpdateCheck {
    const val ACTION_UPDATE = "com.sdm.plus.UPDATE_NOW"
    const val ACTION_IGNORE = "com.sdm.plus.UPDATE_IGNORE"
    const val EXTRA_BUILD = "build"
    private const val CH = "updates"
    private const val NOTIF_ID = 4400
    private const val WORK = "sdm-update-check"

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<Worker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun cancelNotification(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID)
    }

    fun notify(ctx: Context, r: Updater.Release) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel(CH, ctx.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 4401,
            Intent(ctx, MainActivity::class.java).setAction(ACTION_UPDATE).putExtra(EXTRA_BUILD, r.build).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val ignore = PendingIntent.getBroadcast(
            ctx, 4402,
            Intent(ctx, UpdateActionReceiver::class.java).setAction(ACTION_IGNORE).putExtra(EXTRA_BUILD, r.build),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notes = r.notes.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("---") }.take(6).joinToString("\n")
        val n = NotificationCompat.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setColor(0xFF9B5CFF.toInt())
            .setContentTitle(ctx.getString(R.string.update_notif_title, r.name))
            .setContentText(notes.lineSequence().firstOrNull() ?: ctx.getString(R.string.update_available))
            .setStyle(NotificationCompat.BigTextStyle().bigText(notes.ifBlank { ctx.getString(R.string.update_available) }))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(0, ctx.getString(R.string.update_now), open)
            .addAction(0, ctx.getString(R.string.update_ignore), ignore)
            .build()
        Notifications.notify(ctx, NOTIF_ID, n)
    }

    class Worker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
        override suspend fun doWork(): Result {
            val s = App.instance.settings
            if (!s.autoUpdateCheck) return Result.success()
            val r = runCatching { Updater.check() }.getOrElse { return Result.retry() } ?: return Result.success()
            s.lastUpdateCheck = System.currentTimeMillis()
            // Once per version, and never for a version you chose to ignore.
            if (r.build == s.ignoredUpdate || r.build == s.notifiedUpdate) return Result.success()
            s.notifiedUpdate = r.build
            notify(applicationContext, r)
            return Result.success()
        }
    }
}

/** "Ignore" on the update notification. */
class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == UpdateCheck.ACTION_IGNORE) {
            App.instance.settings.ignoredUpdate = intent.getIntExtra(UpdateCheck.EXTRA_BUILD, 0)
            UpdateCheck.cancelNotification(context)
        }
    }
}
