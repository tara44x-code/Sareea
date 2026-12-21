package com.sdm.plus.service

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateMapOf
import androidx.core.app.NotificationCompat
import com.sdm.plus.R
import com.sdm.plus.player.Streams
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Records live channels (and any stream link) to Download/SDM/Recordings while you watch or not:
 * HLS (m3u8, also AES-128) by collecting its parts, other streams (MPEG-TS …) by saving the data.
 * Can stop by itself after a set time; scheduled recordings are started by an alarm.
 */
class RecordService : Service() {

    data class Rec(val id: String, val url: String, val title: String, val started: Long, val endsAt: Long, var bytes: Long = 0, var error: String? = null)

    private val main = Handler(Looper.getMainLooper())
    private val threads = HashMap<String, Thread>()
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A "foreground" start must show its notification at once.
        startForegroundNow()
        when (intent?.action) {
            ACTION_START -> {
                val url = intent.getStringExtra(EXTRA_URL)
                if (url != null) begin(url, intent.getStringExtra(EXTRA_TITLE) ?: "Live", intent.getIntExtra(EXTRA_MINUTES, 0))
                intent.getStringExtra(EXTRA_SCHEDULE_ID)?.let { RecordSchedule.remove(this, it) }
            }
            ACTION_STOP -> intent.getStringExtra(EXTRA_ID)?.let { stop(it) } ?: stopAll()
        }
        if (active.isEmpty()) finishIfIdle()
        return START_NOT_STICKY
    }

    private fun begin(url: String, title: String, minutes: Int) {
        if (active.values.any { it.url == url }) return
        val id = System.currentTimeMillis().toString(36)
        val rec = Rec(id, url, title, System.currentTimeMillis(), if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0)
        active[id] = rec
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sdm:record").apply { acquire(6 * 3600_000L) }
        val t = Thread({ record(rec) }, "record-$id")
        threads[id] = t
        t.start()
        tick()
    }

    private fun stop(id: String) { threads[id]?.interrupt() }
    private fun stopAll() { threads.values.forEach { it.interrupt() } }

    // ------------------------------------------------------------------ the recording itself

    private fun record(rec: Rec) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.US).format(Date(rec.started))
        val name = (rec.title.replace(Regex("""[\\/:*?"<>|]"""), "_").take(60) + " $stamp").trim()
        val hls = isHls(rec.url)
        val ext = if (hls == "fmp4") "mp4" else "ts"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$name.$ext")
            put(MediaStore.Downloads.MIME_TYPE, if (ext == "mp4") "video/mp4" else "video/mp2t")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SDM/Recordings")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = runCatching { contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) }.getOrNull()
        if (uri == null) { done(rec, "storage"); return }
        try {
            contentResolver.openOutputStream(uri, "w")!!.use { out ->
                if (hls != null) recordHls(rec, out) else recordStream(rec, out)
            }
        } catch (e: InterruptedException) {
            // stopped by you
        } catch (e: Exception) {
            if (!Thread.currentThread().isInterrupted) rec.error = e.message ?: e.javaClass.simpleName
        }
        if (rec.bytes > 0) {
            values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
            runCatching { contentResolver.update(uri, values, null, null) }
        } else runCatching { contentResolver.delete(uri, null, null) }
        done(rec, rec.error)
    }

    private fun timeUp(rec: Rec) = Thread.currentThread().isInterrupted || (rec.endsAt > 0 && System.currentTimeMillis() >= rec.endsAt)

    private fun get(url: String): okhttp3.Response {
        val h = Streams.headersFor(Uri.parse(url))
        val req = Request.Builder().url(url).header("User-Agent", h["User-Agent"] ?: Streams.DEFAULT_UA)
            .apply { h["Referer"]?.let { header("Referer", it) } }.build()
        return Streams.http.newCall(req).execute()
    }

    /** null: not HLS; "ts" or "fmp4". */
    private fun isHls(url: String): String? = runCatching {
        get(url).use { r ->
            val text = r.body?.byteStream()?.use { s -> ByteArray(8192).let { b -> String(b, 0, s.read(b).coerceAtLeast(0)) } }.orEmpty()
            if (!text.trimStart().startsWith("#EXTM3U")) return null
            val media = if ("#EXT-X-STREAM-INF" in text) bestVariant(url, text)?.let { v -> get(v).use { it.body?.string().orEmpty() } } ?: text else text
            if ("#EXT-X-MAP" in media) "fmp4" else "ts"
        }
    }.getOrNull()

    private fun resolve(base: String, ref: String): String = java.net.URI(base).resolve(ref.trim()).toString()

    private fun bestVariant(url: String, master: String): String? {
        var best: String? = null; var bw = -1L
        val lines = master.lines()
        lines.forEachIndexed { i, l ->
            if (l.startsWith("#EXT-X-STREAM-INF")) {
                val b = Regex("""BANDWIDTH=(\d+)""").find(l)?.groupValues?.get(1)?.toLongOrNull() ?: 0
                val next = lines.drop(i + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
                if (next != null && b > bw) { bw = b; best = resolve(url, next) }
            }
        }
        return best
    }

    private fun recordHls(rec: Rec, out: OutputStream) {
        var playlistUrl = rec.url
        val seen = LinkedHashSet<String>()
        var mapWritten = false
        var errors = 0
        val keys = HashMap<String, ByteArray>()
        while (!timeUp(rec)) {
            val text = try {
                get(playlistUrl).use { it.body?.string().orEmpty() }.also { errors = 0 }
            } catch (e: Exception) {
                if (++errors > 20) throw e
                Thread.sleep(2000); continue
            }
            if ("#EXT-X-STREAM-INF" in text) { bestVariant(playlistUrl, text)?.let { playlistUrl = it }; continue }
            var seq = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            val target = Regex("""#EXT-X-TARGETDURATION:(\d+)""").find(text)?.groupValues?.get(1)?.toLongOrNull() ?: 6
            var keyUri: String? = null; var iv: ByteArray? = null; var method = "NONE"
            for (line in text.lines().map { it.trim() }) {
                if (timeUp(rec)) break
                when {
                    line.startsWith("#EXT-X-KEY") -> {
                        method = Regex("""METHOD=([A-Z0-9-]+)""").find(line)?.groupValues?.get(1) ?: "NONE"
                        keyUri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)?.let { resolve(playlistUrl, it) }
                        iv = Regex("""IV=0[xX]([0-9a-fA-F]+)""").find(line)?.groupValues?.get(1)?.let { hex ->
                            hex.padStart(32, '0').chunked(2).map { it.toInt(16).toByte() }.toByteArray()
                        }
                        if (method != "NONE" && method != "AES-128") error("encrypted ($method)")
                    }
                    line.startsWith("#EXT-X-MAP") && !mapWritten -> {
                        Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)?.let { m ->
                            get(resolve(playlistUrl, m)).use { r -> r.body!!.byteStream().use { write(rec, it, out) } }
                            mapWritten = true
                        }
                    }
                    line.isNotEmpty() && !line.startsWith("#") -> {
                        val segUrl = resolve(playlistUrl, line)
                        val mySeq = seq++
                        if (!seen.add(segUrl)) continue
                        if (seen.size > 400) seen.remove(seen.first())
                        try {
                            get(segUrl).use { r ->
                                if (!r.isSuccessful) return@use
                                if (method == "AES-128" && keyUri != null) {
                                    val key = keys.getOrPut(keyUri!!) { get(keyUri!!).use { it.body!!.bytes() } }
                                    val ivBytes = iv ?: ByteArray(16).also { b -> for (k in 0 until 8) b[15 - k] = (mySeq shr (8 * k)).toByte() }
                                    val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
                                    c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(ivBytes))
                                    val plain = c.doFinal(r.body!!.bytes())
                                    out.write(plain); rec.bytes += plain.size
                                } else r.body!!.byteStream().use { write(rec, it, out) }
                            }
                        } catch (e: InterruptedException) { throw e } catch (_: Exception) { /* one part missing: go on */ }
                    }
                }
            }
            if ("#EXT-X-ENDLIST" in text) break
            Thread.sleep((target * 1000 / 2).coerceIn(1000, 6000))
        }
    }

    private fun recordStream(rec: Rec, out: OutputStream) {
        var errors = 0
        while (!timeUp(rec)) {
            try {
                var finite = false
                get(rec.url).use { r ->
                    if (!r.isSuccessful) error("HTTP ${r.code}")
                    finite = (r.body?.contentLength() ?: -1L) > 0
                    r.body!!.byteStream().use { write(rec, it, out) }
                }
                if (finite) break // a whole file (not live): done
                errors = 0
                Thread.sleep(1000) // live stream ended by the server: connect again
            } catch (e: InterruptedException) { throw e } catch (e: Exception) {
                if (Thread.currentThread().isInterrupted) return
                if (++errors > 30) throw e
                Thread.sleep(2000) // the stream dropped: connect again
            }
        }
    }

    private fun write(rec: Rec, input: java.io.InputStream, out: OutputStream) {
        val buf = ByteArray(64 * 1024)
        while (true) {
            if (timeUp(rec)) throw InterruptedException()
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            rec.bytes += n
        }
    }

    private fun done(rec: Rec, error: String?) = main.post {
        active.remove(rec.id)
        threads.remove(rec.id)
        val nm = getSystemService(NotificationManager::class.java)
        val text = if (error != null && rec.bytes == 0L) getString(R.string.rec_failed, rec.title, error)
            else getString(R.string.rec_saved, rec.title, fmt(rec.bytes))
        nm.notify(("rec" + rec.id).hashCode(), NotificationCompat.Builder(this, CH_DONE).setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.rec_title)).setContentText(text).setAutoCancel(true).build())
        if (active.isEmpty()) finishIfIdle() else tick()
    }

    // ------------------------------------------------------------------ notification

    private fun channels() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, getString(R.string.rec_title), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, getString(R.string.rec_done_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun notification(): android.app.Notification {
        val stopAll = PendingIntent.getService(this, 7301, Intent(this, RecordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val list = active.values.toList()
        val text = list.joinToString("\n") { r -> "⏺ ${r.title} • ${fmtTime(System.currentTimeMillis() - r.started)} • ${fmt(r.bytes)}" }
        return NotificationCompat.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.rec_running, list.size))
            .setContentText(text.lineSequence().firstOrNull() ?: getString(R.string.rec_title))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true).setSilent(true)
            .addAction(0, getString(R.string.rec_stop), stopAll)
            .build()
    }

    private fun startForegroundNow() {
        channels()
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(NOTIF, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(NOTIF, notification())
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (active.isEmpty()) return
            getSystemService(NotificationManager::class.java).notify(NOTIF, notification())
            version.value++
            main.postDelayed(this, 2000)
        }
    }

    private fun tick() { main.removeCallbacks(ticker); main.post(ticker) }

    private fun finishIfIdle() {
        main.removeCallbacks(ticker)
        version.value++
        runCatching { wake?.release() }; wake = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        stopAll()
        main.removeCallbacksAndMessages(null)
        runCatching { wake?.release() }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.sdm.plus.REC_START"
        const val ACTION_STOP = "com.sdm.plus.REC_STOP"
        const val EXTRA_URL = "url"; const val EXTRA_TITLE = "title"; const val EXTRA_MINUTES = "minutes"
        const val EXTRA_ID = "id"; const val EXTRA_SCHEDULE_ID = "scheduleId"
        private const val CH = "recording"; private const val CH_DONE = "recording_done"
        private const val NOTIF = 7300

        /** Recordings running now (the screens show them). */
        val active = mutableStateMapOf<String, Rec>()
        /** Changes every 2 s while recording, so sizes on screen move. */
        val version = androidx.compose.runtime.mutableIntStateOf(0)

        fun isRecording(url: String) = active.values.any { it.url == url }

        fun start(ctx: Context, url: String, title: String, minutes: Int = 0) {
            ctx.startForegroundService(Intent(ctx, RecordService::class.java).setAction(ACTION_START)
                .putExtra(EXTRA_URL, url).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_MINUTES, minutes))
        }

        fun stopUrl(ctx: Context, url: String) {
            active.values.firstOrNull { it.url == url }?.let {
                ctx.startService(Intent(ctx, RecordService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_ID, it.id))
            }
        }

        fun fmt(b: Long) = when {
            b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
            b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
            else -> "${b / 1024} KB"
        }

        fun fmtTime(ms: Long): String { val s = ms / 1000; return "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) }
    }
}

/** Recordings set for later: kept in a file, started by an exact alarm. */
object RecordSchedule {
    data class Item(val id: String, val url: String, val title: String, val at: Long, val minutes: Int, val ua: String?, val referer: String?)

    private fun file(ctx: Context) = File(ctx.filesDir, "record-schedule.json")

    fun list(ctx: Context): List<Item> = runCatching {
        val a = JSONArray(file(ctx).readText())
        (0 until a.length()).map { a.getJSONObject(it).let { o ->
            Item(o.getString("id"), o.getString("url"), o.getString("title"), o.getLong("at"), o.getInt("min"),
                o.optString("ua").takeIf { s -> s.isNotEmpty() }, o.optString("ref").takeIf { s -> s.isNotEmpty() })
        } }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, l: List<Item>) {
        val a = JSONArray()
        l.forEach { a.put(JSONObject().put("id", it.id).put("url", it.url).put("title", it.title).put("at", it.at).put("min", it.minutes).put("ua", it.ua ?: "").put("ref", it.referer ?: "")) }
        file(ctx).writeText(a.toString())
    }

    fun add(ctx: Context, url: String, title: String, at: Long, minutes: Int, ua: String?, referer: String?) {
        val it = Item(System.currentTimeMillis().toString(36), url, title, at, minutes, ua, referer)
        save(ctx, list(ctx) + it)
        arm(ctx, it)
    }

    fun remove(ctx: Context, id: String) {
        list(ctx).firstOrNull { it.id == id }?.let { ctx.getSystemService(AlarmManager::class.java)?.cancel(pending(ctx, it)) }
        save(ctx, list(ctx).filter { it.id != id })
    }

    private fun pending(ctx: Context, it: Item): PendingIntent = PendingIntent.getBroadcast(
        ctx, ("rec" + it.id).hashCode(),
        Intent(ctx, RecordAlarm::class.java).putExtra(RecordService.EXTRA_SCHEDULE_ID, it.id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun arm(ctx: Context, it: Item) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        runCatching {
            if (Scheduler.canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at, pending(ctx, it))
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at, pending(ctx, it))
        }
    }

    /** After a restart / update the alarms are gone: set them again (past ones are dropped). */
    fun rearm(ctx: Context) {
        val now = System.currentTimeMillis()
        val (keep, old) = list(ctx).partition { it.at + it.minutes * 60_000L > now }
        if (old.isNotEmpty()) save(ctx, keep)
        keep.forEach { arm(ctx, it) }
    }
}

/** The alarm of a scheduled recording: starts it (for the time left if it is late). */
class RecordAlarm : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            RecordSchedule.rearm(ctx); return
        }
        val id = intent.getStringExtra(RecordService.EXTRA_SCHEDULE_ID) ?: return
        val it = RecordSchedule.list(ctx).firstOrNull { s -> s.id == id } ?: return
        val left = ((it.at + it.minutes * 60_000L - System.currentTimeMillis()) / 60_000L).toInt()
        if (left <= 0) { RecordSchedule.remove(ctx, id); return }
        Streams.setHeaders(it.url, it.ua, it.referer)
        runCatching {
            ctx.startForegroundService(Intent(ctx, RecordService::class.java).setAction(RecordService.ACTION_START)
                .putExtra(RecordService.EXTRA_URL, it.url).putExtra(RecordService.EXTRA_TITLE, it.title)
                .putExtra(RecordService.EXTRA_MINUTES, left).putExtra(RecordService.EXTRA_SCHEDULE_ID, id))
        }
    }
}
