package com.sdm.plus.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import com.sdm.plus.data.Settings
import com.sdm.plus.data.Store
import com.sdm.plus.model.DownloadItem
import com.sdm.plus.model.Kind
import com.sdm.plus.model.Notes
import com.sdm.plus.model.Segment
import com.sdm.plus.model.Status
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.libtorrent4j.AnnounceEntry
import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentFlags
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.TorrentStatus
import org.libtorrent4j.swig.torrent_flags_t
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

/**
 * The download engine: one queue for every kind of download.
 *  - HTTP: splits each file into up to 32 ranges, each on its own connection, resumable.
 *  - TORRENT: libtorrent, only the files you picked.
 *  - MEDIA: yt-dlp for video/audio pages (YouTube, TikTok, Instagram…).
 */
class DownloadEngine(
    private val context: Context,
    private val store: Store,
    private val settings: Settings,
    private val onActive: () -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * For the file parts: HTTP/1.1 so each connection is a real separate connection
     * (with HTTP/2 the server puts all of them in one, and many connections give no extra speed),
     * and a pool big enough to reuse all of them between parts.
     */
    private val partsClient = client.newBuilder()
        .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
        .connectionPool(okhttp3.ConnectionPool(40, 2, TimeUnit.MINUTES))
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val limiter = SpeedLimiter { settings.speedLimitKBps }

    private val _items = MutableStateFlow(
        // Anything that was running when the app died comes back as paused.
        store.load().map { if (it.status.isActive) it.copy(status = Status.PAUSED, speedBps = 0, note = null) else it }
    )
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    private val running = ConcurrentHashMap<String, Running>()
    private val calls = ConcurrentHashMap<String, MutableSet<Call>>()
    private val torrentHandles = ConcurrentHashMap<String, TorrentHandle>()

    val partialDir: File by lazy {
        File(context.getExternalFilesDir(null) ?: context.filesDir, "partial").apply { mkdirs() }
    }

    init {
        // Scheduled downloads whose time passed while the app was closed start now; re-arm the alarm.
        scope.launch { startDue() }
        scope.launch {
            var n = 0
            while (isActive) {
                delay(500)
                if (running.isNotEmpty()) tick()
                if (jobs.isNotEmpty() && ++n % 4 == 0) save()
            }
        }
    }

    // ================================================================ adding

    /** Adds links without asking anything: picks the right engine for each. */
    fun addAuto(urls: List<String>, cookie: String? = null, referer: String? = null, userAgent: String? = null) {
        if (urls.isEmpty()) return
        val now = System.currentTimeMillis()
        val newItems = urls.mapIndexed { i, url ->
            when {
                TorrentSupport.isTorrentLink(url) -> newTorrent(url, now + i, null, emptyList(), null)
                MediaSupport.isMediaSite(url) -> newMedia(url, now + i, MediaSupport.BEST, "BEST", null)
                else -> {
                    val name = FileUtils.nameFrom(null, url, null)
                    DownloadItem(
                        id = UUID.randomUUID().toString(), url = url, fileName = name,
                        category = FileUtils.categoryOf(name), createdAt = now + i,
                        cookie = cookie, referer = referer, userAgent = userAgent,
                    )
                }
            }
        }
        append(newItems)
    }

    /** Plain file download, skipping detection (used by the browser's download catcher). */
    fun addHttp(
        url: String, fileName: String?, cookie: String?, referer: String?, userAgent: String?,
        keepName: Boolean = false, folder: String? = null, parentId: String? = null,
    ): String {
        val name = fileName ?: FileUtils.nameFrom(null, url, null)
        val id = UUID.randomUUID().toString()
        append(
            listOf(
                DownloadItem(
                    id = id, url = url, fileName = name,
                    category = FileUtils.categoryOf(name), createdAt = System.currentTimeMillis(),
                    cookie = cookie, referer = referer, userAgent = userAgent,
                    keepName = keepName && fileName != null, folder = folder, parentId = parentId,
                )
            )
        )
        return id
    }

    fun addMedia(
        url: String, format: String, label: String, title: String?, playlist: Boolean = false,
        cookie: String? = null, referer: String? = null, userAgent: String? = null,
        playlistItems: String? = null,
        keepName: Boolean = false, folder: String? = null,
    ): String {
        val item = newMedia(url, System.currentTimeMillis(), format, label, title)
            .copy(
                playlist = playlist, cookie = cookie, referer = referer, userAgent = userAgent,
                playlistItems = if (playlist) playlistItems else null,
                keepName = keepName && title != null && !playlist, folder = if (playlist) null else folder,
            )
        append(listOf(item))
        return item.id
    }

    /** [torrentBytes] = already-fetched metadata (from the picker); null = fetch when it starts. */
    fun addTorrent(source: String, torrentBytes: ByteArray?, selection: List<Int>, name: String?) {
        append(listOf(newTorrent(source, System.currentTimeMillis(), torrentBytes, selection, name)))
    }

    private fun newMedia(url: String, at: Long, format: String, label: String, title: String?): DownloadItem {
        val audio = format == MediaSupport.MP3 || label == "M4A"
        return DownloadItem(
            id = UUID.randomUUID().toString(), url = url,
            fileName = title ?: url,
            category = if (audio) "Music" else "Video",
            createdAt = at, kind = Kind.MEDIA, format = format, formatLabel = label,
        )
    }

    private fun newTorrent(source: String, at: Long, bytes: ByteArray?, selection: List<Int>, name: String?): DownloadItem {
        val id = UUID.randomUUID().toString()
        if (bytes != null) torrentMetaFile(id).writeBytes(bytes)
        return DownloadItem(
            id = id, url = source,
            fileName = name ?: magnetName(source) ?: "Torrent",
            category = "Torrents", createdAt = at, kind = Kind.TORRENT, selection = selection,
        )
    }

    private fun magnetName(uri: String): String? =
        if (uri.startsWith("magnet:", true)) runCatching { Uri.parse(uri.replaceFirst("magnet:?", "magnet:///?")).getQueryParameter("dn") }.getOrNull()
        else null

    private fun append(newItems: List<DownloadItem>) {
        _items.update { it + newItems }
        save()
        schedule()
    }

    // ================================================================ controls

    fun pause(id: String) {
        val item = get(id) ?: return
        if (item.status != Status.QUEUED && item.status != Status.CONNECTING && item.status != Status.DOWNLOADING) return
        edit(id) { it.copy(status = Status.PAUSED, speedBps = 0, note = null) }
        stopWork(id)
        save()
    }

    fun pauseAll() {
        _items.value.filter { it.status.isActive }.forEach { pause(it.id) }
    }

    fun resume(id: String) {
        val item = get(id) ?: return
        if (item.status != Status.PAUSED && item.status != Status.FAILED) return
        edit(id) { it.copy(status = Status.QUEUED, error = null, scheduledAt = 0) }
        save()
        schedule()
        rearm()
    }

    // ================================================================ scheduled start

    /** Start these downloads at [at] (epoch ms). Running ones are paused until then. */
    fun scheduleAt(ids: Collection<String>, at: Long) {
        for (id in ids) {
            val item = get(id) ?: continue
            if (item.status == Status.COMPLETED || item.status == Status.SAVING) continue
            if (item.status.isActive) stopWork(id)
            edit(id) { it.copy(status = Status.PAUSED, speedBps = 0, note = null, scheduledAt = at) }
        }
        save()
        schedule()
        rearm()
    }

    fun cancelSchedule(id: String) {
        edit(id) { it.copy(scheduledAt = 0) }
        save()
        rearm()
    }

    /** Called by the alarm (and at app start): start everything whose time has come. */
    @Synchronized
    fun startDue() {
        val now = System.currentTimeMillis() + 30_000
        var any = false
        _items.value.filter { it.scheduledAt in 1..now }.forEach { item ->
            any = true
            edit(item.id) {
                if (it.status == Status.PAUSED || it.status == Status.FAILED)
                    it.copy(status = Status.QUEUED, error = null, scheduledAt = 0)
                else it.copy(scheduledAt = 0)
            }
        }
        if (any) {
            save()
            schedule()
        }
        rearm()
    }

    private fun rearm() {
        val next = _items.value.filter { it.scheduledAt > 0 }.minOfOrNull { it.scheduledAt }
        com.sdm.plus.service.Scheduler.arm(context, next)
    }

    fun resumeAll() {
        _items.value.filter { it.status == Status.PAUSED || it.status == Status.FAILED }
            .forEach { i -> edit(i.id) { it.copy(status = Status.QUEUED, error = null, scheduledAt = 0) } }
        save()
        schedule()
        rearm()
    }

    /**
     * Removes a download. With [deleteFile], every file it saved is deleted from the phone too.
     * Returns the files Android would not let us delete on our own (e.g. after a reinstall);
     * the screen then asks the user to allow it.
     */
    fun remove(id: String, deleteFile: Boolean): List<Uri> {
        val item = get(id) ?: return emptyList()
        stopWork(id)
        _items.update { list -> list.filterNot { it.id == id } }
        cleanup(id)
        val refused = if (deleteFile) deleteFiles(savedUris(item)) else emptyList()
        save()
        schedule()
        return refused
    }

    /** Removes several downloads at once (see [remove]). */
    fun removeMany(ids: Collection<String>, deleteFile: Boolean): List<Uri> =
        ids.toList().flatMap { remove(it, deleteFile) }

    private fun savedUris(item: DownloadItem): List<Uri> =
        (item.fileUris + listOfNotNull(item.finalUri)).distinct().map { Uri.parse(it) }

    /** Deletes files from shared storage; returns the ones that need the user's permission. */
    fun deleteFiles(uris: List<Uri>): List<Uri> {
        val refused = mutableListOf<Uri>()
        for (u in uris) {
            try {
                context.contentResolver.delete(u, null, null)
            } catch (e: SecurityException) {
                refused += u
            } catch (_: Exception) {
                // Already gone or not ours to touch.
            }
        }
        return refused
    }

    fun clearCompleted() {
        _items.update { list -> list.filterNot { it.status == Status.COMPLETED } }
        save()
    }

    /** Pieces in order, so a video can be watched while it downloads. */
    fun setSequential(id: String, on: Boolean) {
        edit(id) { it.copy(sequential = on) }
        torrentHandles[id]?.let { th ->
            runCatching { if (on) th.setFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) else th.unsetFlags(TorrentFlags.SEQUENTIAL_DOWNLOAD) }
        }
        save()
    }

    /** The partly-downloaded video of a torrent, to open in a player while it downloads. */
    fun playableFile(id: String): File? {
        val item = get(id) ?: return null
        if (item.kind != Kind.TORRENT) return null
        val dir = File(partialDir, id)
        if (!dir.exists()) return null
        return dir.walkTopDown()
            .filter { it.isFile && FileUtils.categoryOf(it.name) in listOf("Video", "Music") }
            .maxByOrNull { it.length() }
    }

    /** Replace an expired link; the download continues from where it stopped if it is the same file. */
    fun changeUrl(id: String, newUrl: String) {
        val item = get(id) ?: return
        if (item.status != Status.PAUSED && item.status != Status.FAILED) return
        edit(id) { it.copy(url = newUrl.trim(), urlChanged = true, error = null) }
        save()
    }

    /** Called when the internet comes back: retry downloads that failed because of the network. */
    fun onNetworkBack() {
        if (!settings.autoResume) return
        val networkWords = listOf(
            "unable to resolve", "timeout", "timed out", "reset", "failed to connect", "network",
            "connection", "socket", "unreachable", "closed early", "incomplete", "eof", "ssl",
        )
        var any = false
        _items.value.filter { item ->
            item.status == Status.FAILED && item.autoRetries < 5 &&
                (item.error ?: "").lowercase().let { e -> networkWords.any { e.contains(it) } }
        }.forEach { item ->
            any = true
            edit(item.id) { it.copy(status = Status.QUEUED, error = null, autoRetries = it.autoRetries + 1) }
        }
        if (any) {
            save()
            schedule()
        }
    }

    private fun stopWork(id: String) {
        jobs.remove(id)?.cancel()
        calls[id]?.forEach { it.cancel() }
        MediaSupport.cancel(id)
    }

    private fun cleanup(id: String) {
        tempFile(id).delete()
        File(partialDir, id).deleteRecursively()
        torrentMetaFile(id).delete()
    }

    /** Downloads a small file into memory (used for .torrent links). */
    fun fetchBytes(url: String, maxBytes: Int = 20 * 1024 * 1024): ByteArray {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty response")
            if (body.contentLength() > maxBytes) throw IOException("File too large")
            return body.bytes()
        }
    }

    // ================================================================ queue

    @Synchronized
    private fun schedule() {
        var free = settings.maxParallel - jobs.size
        val queued = _items.value
            .filter { it.status == Status.QUEUED && !jobs.containsKey(it.id) }
            .sortedBy { it.createdAt }
        for (q in queued) {
            if (free <= 0) break
            val job = scope.launch(start = CoroutineStart.LAZY) { run(q.id) }
            jobs[q.id] = job
            job.start()
            free--
        }
        if (jobs.isNotEmpty()) onActive()
    }

    private suspend fun run(id: String) {
        val self = coroutineContext[Job]
        try {
            val item = get(id) ?: return
            edit(id) { it.copy(status = Status.CONNECTING, error = null, speedBps = 0, note = null) }
            waitForNetwork(id, item.kind == Kind.TORRENT && settings.torrentWifiOnly)
            when (item.kind) {
                Kind.HTTP -> runHttp(id)
                Kind.TORRENT -> runTorrent(id)
                Kind.MEDIA -> runMedia(id)
            }
        } catch (e: Throwable) {
            val cancelled = e is CancellationException || !coroutineContext.isActive
            if (!cancelled) {
                edit(id) {
                    it.copy(status = Status.FAILED, speedBps = 0, note = null, error = friendlyError(e))
                }
            }
            // If cancelled, pause()/remove() already set the right state.
        } finally {
            if (self != null) jobs.remove(id, self)
            if (get(id) == null) cleanup(id)
            save()
            schedule()
        }
    }

    private fun friendlyError(e: Throwable): String {
        val msg = e.message ?: e.javaClass.simpleName
        val lower = msg.lowercase()
        if (lower.contains("sign in") || lower.contains("not a bot")) return context.getString(com.sdm.plus.R.string.signin_hint)
        return msg.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("ERROR") } ?: msg.take(200)
    }

    private suspend fun waitForNetwork(id: String, torrentWifi: Boolean) {
        while (true) {
            if (!(settings.wifiOnly || torrentWifi) || isUnmetered()) break
            edit(id) { it.copy(note = Notes.WIFI) }
            delay(5000)
        }
        edit(id) { it.copy(note = null) }
    }

    private fun isUnmetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun subFolderFor(category: String): String? = if (settings.sortByType) category else null

    // ================================================================ HTTP

    private suspend fun runHttp(id: String) {
        val temp = tempFile(id)
        var r: Running? = null
        try {
            var item = get(id) ?: return

            if (item.urlChanged) {
                // New link for the same download: keep progress only if it is the same file.
                val p = probe(id, item)
                val same = p.resumable && p.length > 0 && p.length == item.totalBytes && temp.exists()
                edit(id) { if (same) it.copy(urlChanged = false) else it.copy(urlChanged = false, segments = emptyList(), downloadedBytes = 0) }
                item = get(id) ?: return
            }

            if (item.segments.isEmpty() || !temp.exists() || !item.resumable) {
                val p = probe(id, item)
                coroutineContext.ensureActive()
                // A web page, not a file: let yt-dlp find the video in it.
                if (p.isHtml) {
                    edit(id) {
                        it.copy(kind = Kind.MEDIA, format = MediaSupport.BEST, formatLabel = "BEST", category = "Video")
                    }
                    runMedia(id)
                    return
                }
                val canSplit = p.resumable && p.length > 0
                val segs = if (canSplit) split(p.length, settings.connections) else listOf(Segment(0, -1, 0))
                RandomAccessFile(temp, "rw").use { it.setLength(if (canSplit) p.length else 0) }
                // The film title chosen in the capture stays; only the real file type is taken from the server.
                val name = if (item.keepName) FileUtils.withRealExt(item.fileName, p.fileName) else p.fileName ?: item.fileName
                edit(id) {
                    it.copy(
                        fileName = name,
                        category = FileUtils.categoryOf(name),
                        totalBytes = p.length,
                        downloadedBytes = 0,
                        resumable = canSplit,
                        segments = segs,
                    )
                }
                item = get(id) ?: return
            }

            // A .torrent file link: hand it to the torrent engine.
            if (item.category == "Torrents" && item.fileName.endsWith(".torrent", true) && (item.totalBytes in 1L..20_000_000L)) {
                val bytes = fetchBytes(item.url)
                torrentMetaFile(id).writeBytes(bytes)
                edit(id) { it.copy(kind = Kind.TORRENT, segments = emptyList(), totalBytes = -1, downloadedBytes = 0) }
                temp.delete()
                runTorrent(id)
                return
            }

            val rr = Running(item.segments, item.resumable)
            r = rr
            running[id] = rr
            edit(id) { it.copy(status = Status.DOWNLOADING) }

            coroutineScope {
                // Many small parts, a fixed number of connections: when a connection finishes its part
                // it takes the next one, so the end is not left to one slow connection.
                val queue = java.util.concurrent.ConcurrentLinkedQueue(item.segments.indices.filter { !item.segments[it].isDone })
                val workers = min(settings.connections, queue.size).coerceAtLeast(if (queue.isEmpty()) 0 else 1)
                repeat(workers) {
                    launch {
                        while (true) {
                            val i = queue.poll() ?: break
                            downloadSegment(id, item, temp, i, item.segments[i], rr)
                        }
                    }
                }
            }

            flush(id, rr)
            running.remove(id, rr)
            val done = rr.totalDone()
            if (item.totalBytes > 0 && done < item.totalBytes) throw IOException("Incomplete download")

            edit(id) {
                it.copy(
                    status = Status.SAVING,
                    speedBps = 0,
                    totalBytes = if (it.totalBytes > 0) it.totalBytes else done,
                    downloadedBytes = done,
                )
            }
            var cur = get(id) ?: return
            // Subtitles: WebVTT → SRT, which every player loads next to the film.
            val toPublish = Subtitles.toSrtIfVtt(temp, cur.fileName)?.let { (file, name) ->
                edit(id) { it.copy(fileName = name) }
                cur = get(id) ?: return
                file
            } ?: temp
            val uri = FileUtils.publish(context, toPublish, cur.fileName, cur.folder ?: subFolderFor(cur.category))
            if (toPublish != temp) toPublish.delete()
            temp.delete()
            edit(id) { it.copy(status = Status.COMPLETED, finalUri = uri.toString(), fileUris = listOf(uri.toString()), autoRetries = 0) }
        } catch (e: Throwable) {
            r?.let { flush(id, it) }
            throw e
        } finally {
            r?.let { running.remove(id, it) }
        }
    }

    private fun Request.Builder.withHeaders(item: DownloadItem): Request.Builder {
        header("User-Agent", item.userAgent ?: UA)
        item.cookie?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
        item.referer?.takeIf { it.isNotBlank() }?.let { header("Referer", it) }
        return this
    }

    private suspend fun downloadSegment(id: String, item: DownloadItem, file: File, index: Int, seg: Segment, r: Running) {
        var attempt = 0
        while (true) {
            val from = seg.start + r.done[index]
            if (seg.end >= 0 && from > seg.end) return
            try {
                val b = Request.Builder().url(item.url).withHeaders(item)
                if (r.resumable) b.header("Range", "bytes=$from-${seg.end}")
                withCall(id, (if (r.resumable) partsClient else client).newCall(b.build())) { resp ->
                    if (r.resumable && resp.code != 206) throw IOException("Server ignored range request (HTTP ${resp.code})")
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    val input = resp.body?.byteStream() ?: throw IOException("Empty response")
                    RandomAccessFile(file, "rw").use { raf ->
                        raf.seek(from)
                        // Collect up to 256 KB before writing: far fewer disk writes than one per network read.
                        val buf = ByteArray(256 * 1024)
                        var filled = 0
                        var pos = from
                        fun writeOut() {
                            if (filled == 0) return
                            raf.write(buf, 0, filled)
                            // Counted as done only once it is on disk, so resuming never skips missing bytes.
                            r.done.addAndGet(index, filled.toLong())
                            filled = 0
                        }
                        try {
                            while (true) {
                                coroutineContext.ensureActive()
                                val left = if (seg.end >= 0) seg.end - pos + 1 else Long.MAX_VALUE
                                if (left <= 0) break
                                val want = min((buf.size - filled).toLong(), left).toInt()
                                val n = input.read(buf, filled, want)
                                if (n < 0) break
                                filled += n
                                pos += n
                                r.bytesCounter.addAndGet(n.toLong())
                                limiter.acquire(n)
                                if (filled == buf.size) writeOut()
                            }
                        } finally {
                            writeOut()
                        }
                    }
                }
                if (seg.end >= 0 && seg.start + r.done[index] <= seg.end) throw IOException("Connection closed early")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                // Network hiccup: retry this range from where it stopped.
                if (!r.resumable || ++attempt > 8) throw e
                delay(1500L * attempt)
            }
        }
    }

    private class Probe(val length: Long, val resumable: Boolean, val fileName: String?, val isHtml: Boolean)

    private fun probe(id: String, item: DownloadItem): Probe {
        val req = Request.Builder().url(item.url)
            .withHeaders(item)
            .header("Range", "bytes=0-0")
            .build()
        return withCall(id, client.newCall(req)) { resp ->
            if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
            val type = resp.header("Content-Type").orEmpty().lowercase()
            val disposition = resp.header("Content-Disposition")
            val html = type.startsWith("text/html") && disposition == null
            val name = FileUtils.nameFrom(disposition, resp.request.url.toString(), resp.header("Content-Type"))
            if (resp.code == 206) {
                val total = resp.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                Probe(total, total > 0, name, html)
            } else {
                Probe(resp.body?.contentLength() ?: -1L, false, name, html)
            }
        }
    }

    /** Runs a request and tracks it so pause() can abort it instantly. */
    private inline fun <T> withCall(id: String, call: Call, block: (Response) -> T): T {
        val set = calls.getOrPut(id) { ConcurrentHashMap.newKeySet() }
        set.add(call)
        try {
            return call.execute().use(block)
        } finally {
            set.remove(call)
        }
    }

    private fun split(total: Long, wanted: Int): List<Segment> {
        // About 4 parts per connection (at least 1 MB each): connections that finish early take the next part.
        val minPart = 1024L * 1024
        val parts = (wanted.coerceIn(1, 32) * 4L).coerceAtMost(128).coerceAtMost(max(1L, total / minPart))
        val size = total / parts
        return (0L until parts).map { i ->
            val s = i * size
            val e = if (i == parts - 1) total - 1 else s + size - 1
            Segment(s, e, 0)
        }
    }

    // ================================================================ TORRENT

    private suspend fun runTorrent(id: String) {
        val metaFile = torrentMetaFile(id)
        val item0 = get(id) ?: return

        // Get the torrent's file list first if we only have a link.
        if (!metaFile.exists()) {
            edit(id) { it.copy(note = Notes.METADATA) }
            val bytes = if (item0.url.startsWith("magnet:", true)) {
                TorrentSupport.fetchMagnet(item0.url, File(partialDir, "magnet-tmp"))
            } else {
                fetchBytes(item0.url)
            }
            coroutineContext.ensureActive()
            metaFile.writeBytes(bytes)
        }

        val ti = TorrentInfo(metaFile)
        val fs = ti.files()
        val n = fs.numFiles()
        val selection = item0.selection.filter { it in 0 until n }.ifEmpty { (0 until n).toList() }
        val chosen = selection.toHashSet()
        val priorities = Array(n) { if (it in chosen) Priority.DEFAULT else Priority.IGNORE }
        edit(id) {
            it.copy(
                fileName = if (it.fileName == "Torrent" || it.fileName.startsWith("magnet:")) ti.name() else it.fileName,
                selection = selection,
                note = null,
            )
        }

        val dir = File(partialDir, id).apply { mkdirs() }
        if (settings.extraTrackers) TorrentSupport.refreshTrackers(client)
        val sm = TorrentSupport.session()
        val limit = settings.speedLimitKBps
        sm.downloadRateLimit(if (limit > 0) limit * 1024 else 0)
        val hash = ti.infoHash().toHex()
        // Fast resume: continue straight away instead of re-checking every file.
        val resume = if (File(dir, fs.filePath(selection.first())).exists()) TorrentSupport.resumeFileFor(hash) else null
        val flags = if (get(id)?.sequential == true) TorrentFlags.SEQUENTIAL_DOWNLOAD else torrent_flags_t()
        sm.download(ti, dir, resume, priorities, null, flags)

        var handle: TorrentHandle? = null
        for (i in 0 until 100) {
            val h = sm.find(ti.infoHash())
            if (h != null && h.isValid) {
                handle = h
                break
            }
            delay(200)
        }
        val th = handle ?: throw IOException("Could not start the torrent")
        torrentHandles[id] = th
        if (settings.extraTrackers) {
            // More trackers = more peers found = faster download.
            TorrentSupport.cachedTrackers().forEach { runCatching { th.addTracker(AnnounceEntry(it)) } }
        }
        var finished = false

        try {
            th.resume()
            edit(id) { it.copy(status = Status.DOWNLOADING) }
            while (true) {
                coroutineContext.ensureActive()
                val st = th.status()
                val state = st.state()
                val wanted = st.totalWanted()
                val done = st.totalWantedDone()
                val checking = state == TorrentStatus.State.CHECKING_FILES
                edit(id) {
                    if (it.status != Status.DOWNLOADING) it
                    else it.copy(
                        totalBytes = wanted,
                        downloadedBytes = done,
                        speedBps = st.downloadPayloadRate().toLong(),
                        peers = st.numPeers(),
                        seeds = st.numSeeds(),
                        note = if (checking) Notes.CHECKING else null,
                    )
                }
                if (!checking && wanted > 0 && done >= wanted) {
                    finished = true
                    break
                }
                delay(1000)
            }
        } finally {
            torrentHandles.remove(id, th)
            if (!finished) TorrentSupport.saveResume(th)
            // Stop sharing as soon as we're done or paused (saves data and battery).
            runCatching { sm.remove(th) }
            TorrentSupport.saveState()
        }
        TorrentSupport.deleteResume(hash)

        // Copy the chosen files to Download/SDM/Torrents/<name>/...
        edit(id) { it.copy(status = Status.SAVING, speedBps = 0, peers = 0, seeds = 0) }
        delay(500) // let libtorrent close the files
        var first: Uri? = null
        val saved = mutableListOf<String>()
        for (i in selection) {
            val path = fs.filePath(i)
            val f = File(dir, path)
            if (!f.exists()) continue
            val folder = "Torrents/" + path.substringBeforeLast('/', "")
            val uri = FileUtils.publish(context, f, fs.fileName(i), folder.trimEnd('/'))
            saved += uri.toString()
            if (first == null) first = uri
        }
        dir.deleteRecursively()
        metaFile.delete()
        edit(id) {
            it.copy(
                status = Status.COMPLETED,
                finalUri = if (selection.size == 1) first?.toString() else null,
                fileUris = saved,
                autoRetries = 0,
            )
        }
    }

    // ================================================================ MEDIA

    private val itemRe = Regex("""Downloading (?:item|video) (\d+) of (\d+)""")
    private val sizeRe = Regex("""of\s+~?\s*([\d.]+)\s*([KMGT]?i?B)""")
    private val speedRe = Regex("""at\s+([\d.]+)\s*([KMGT]?i?B)/s""")

    private fun toBytes(num: String, unit: String): Long {
        val v = num.toDoubleOrNull() ?: return -1
        val mult = when (unit.uppercase().firstOrNull()) {
            'K' -> 1024.0
            'M' -> 1024.0 * 1024
            'G' -> 1024.0 * 1024 * 1024
            'T' -> 1024.0 * 1024 * 1024 * 1024
            else -> 1.0
        }
        return (v * mult).toLong()
    }

    private suspend fun runMedia(id: String) {
        val item = get(id) ?: return
        edit(id) { it.copy(note = Notes.ENGINE) }
        MediaSupport.ensureInit(context)
        MediaSupport.updateIfDue(context, settings)
        coroutineContext.ensureActive()

        val dir = File(partialDir, id).apply { mkdirs() }
        val fmt = item.format ?: MediaSupport.BEST
        fun buildRequest(attempt: MediaSupport.Attempt): YoutubeDLRequest {
            val req = YoutubeDLRequest(item.url)
                .addOption("--no-mtime")
                // Streams (HLS/DASH) come in many small pieces: fetch several at once.
                .addOption("--concurrent-fragments", settings.connections.coerceIn(1, 8).toString())
                .addOption("--retries", "10")
                .addOption("--fragment-retries", "10")
                .addOption("--newline")
            if (item.playlist) {
                item.playlistItems?.let { req.addOption("--playlist-items", it) }
                req.addOption("--yes-playlist")
                    .addOption("-o", File(dir, "%(playlist_title).80B/%(playlist_index)03d - %(title).100B.%(ext)s").absolutePath)
            } else {
                // Film title from the capture: the file gets exactly that name (same as its subtitles).
                val template = if (item.keepName) FileUtils.safe(item.fileName).take(120).replace("%", "%%") + ".%(ext)s"
                else "%(title).120B.%(ext)s"
                req.addOption("--no-playlist")
                    .addOption("-o", File(dir, template).absolutePath)
            }
            if (fmt.startsWith("mp3:")) {
                req.addOption("-f", fmt.removePrefix("mp3:"))
                    .addOption("-x")
                    .addOption("--audio-format", "mp3")
            } else {
                req.addOption("-f", fmt)
                    .addOption("--merge-output-format", "mp4")
                // YouTube and other sites: the subtitle language chosen in Settings, inside the video file.
                val subLang = settings.captureSubLang
                if (subLang != "off" && item.formatLabel != "M4A") {
                    req.addOption("--write-subs")
                        .addOption("--write-auto-subs")
                        .addOption("--sub-langs", "$subLang.*")
                        .addOption("--embed-subs")
                }
            }
            // Sign-in from the built-in browser (cookies.txt) + which YouTube player to pretend to be.
            val usedFile = MediaSupport.applyAttempt(req, context, item.url, attempt)
            if (!usedFile && attempt.cookies) {
                item.cookie?.takeIf { it.isNotBlank() }?.let { req.addOption("--add-header", "Cookie:$it") }
            }
            item.referer?.takeIf { it.isNotBlank() }?.let { req.addOption("--referer", it) }
            if (attempt.cookies) item.userAgent?.let { req.addOption("--user-agent", it) }
            val limit = settings.speedLimitKBps
            if (limit > 0) req.addOption("-r", "${limit}K")
            return req
        }

        edit(id) { it.copy(status = Status.DOWNLOADING, note = null) }
        var last = 0L
        val attempts = MediaSupport.attemptsFor(item.url)
        for ((n, attempt) in attempts.withIndex()) {
            try {
                YoutubeDL.getInstance().execute(buildRequest(attempt), id) { progress, _, line ->
                    itemRe.find(line)?.let { m ->
                        val pos = "${m.groupValues[1]}/${m.groupValues[2]}"
                        edit(id) { it.copy(playlistPos = pos) }
                    }
                    val now = System.currentTimeMillis()
                    if (now - last < 500) return@execute
                    last = now
                    val total = sizeRe.find(line)?.let { toBytes(it.groupValues[1], it.groupValues[2]) } ?: -1L
                    val speed = speedRe.find(line)?.let { toBytes(it.groupValues[1], it.groupValues[2]) } ?: -1L
                    edit(id) {
                        if (it.status != Status.DOWNLOADING) return@edit it
                        val t = if (total > 0) total else it.totalBytes
                        it.copy(
                            totalBytes = t,
                            downloadedBytes = if (t > 0) (t * (progress.coerceIn(0f, 100f) / 100f)).toLong() else it.downloadedBytes,
                            speedBps = if (speed >= 0) speed else it.speedBps,
                        )
                    }
                }
                MediaSupport.worked(item.url, attempt)
                break
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                // YouTube asked for sign-in: try the next player type before giving up.
                if (!MediaSupport.isSignInError(e) || n == attempts.lastIndex) throw e
            }
        }
        coroutineContext.ensureActive()

        val outputs = dir.walkTopDown()
            .filter { f ->
                f.isFile && !f.name.endsWith(".part") && !f.name.endsWith(".ytdl") && !f.name.contains(".part-") &&
                    !f.name.endsWith(".temp") && !f.name.endsWith(".vtt") && !f.name.endsWith(".srt") && f.length() > 0
            }
            .toList()
        if (outputs.isEmpty()) throw IOException("yt-dlp finished but no file was produced")

        if (!item.playlist) {
            val out = outputs.maxBy { it.length() }
            edit(id) {
                it.copy(
                    status = Status.SAVING, speedBps = 0, fileName = out.name,
                    category = FileUtils.categoryOf(out.name),
                    totalBytes = out.length(), downloadedBytes = out.length(),
                )
            }
            val cur = get(id) ?: return
            val uri = FileUtils.publish(context, out, out.name, cur.folder ?: subFolderFor(cur.category))
            dir.deleteRecursively()
            edit(id) { it.copy(status = Status.COMPLETED, finalUri = uri.toString(), fileUris = listOf(uri.toString()), autoRetries = 0, playlistPos = null) }
            return
        }

        // Playlist: every file goes to Download/SDM/<type>/<playlist name>/
        val total = outputs.sumOf { it.length() }
        val listName = outputs.first().parentFile?.takeIf { it != dir }?.name ?: item.fileName
        edit(id) {
            it.copy(status = Status.SAVING, speedBps = 0, fileName = listName, totalBytes = total, downloadedBytes = total)
        }
        val cat = FileUtils.categoryOf(outputs.first().name)
        val saved = outputs.sortedBy { it.name }.map { f ->
            FileUtils.publish(context, f, f.name, listOfNotNull(subFolderFor(cat), listName).joinToString("/")).toString()
        }
        dir.deleteRecursively()
        edit(id) {
            it.copy(
                status = Status.COMPLETED, finalUri = null, fileUris = saved, category = cat,
                playlistPos = "${outputs.size}", autoRetries = 0,
            )
        }
    }

    // ================================================================ progress (HTTP)

    private fun tick() {
        val now = System.nanoTime()
        val snap = HashMap<String, Triple<Long, Long, List<Segment>>>()
        for ((id, r) in running) {
            val bytes = r.bytesCounter.getAndSet(0)
            val dt = (now - r.lastTick) / 1e9
            r.lastTick = now
            val inst = if (dt > 0) (bytes / dt).toLong() else 0L
            r.speed = if (r.speed == 0L) inst else (r.speed * 0.6 + inst * 0.4).toLong()
            snap[id] = Triple(r.totalDone(), r.speed, r.snapshot())
        }
        _items.update { list ->
            list.map { item ->
                val s = snap[item.id]
                if (s == null || item.status != Status.DOWNLOADING) item
                else item.copy(downloadedBytes = s.first, speedBps = s.second, segments = s.third)
            }
        }
    }

    private fun flush(id: String, r: Running) {
        val current = running[id]
        if (current != null && current !== r) return // a newer run owns this item
        val segs = r.snapshot()
        val done = r.totalDone()
        edit(id) { it.copy(segments = segs, downloadedBytes = done, speedBps = 0) }
    }

    // ================================================================ helpers

    private fun get(id: String) = _items.value.firstOrNull { it.id == id }

    private fun edit(id: String, f: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) f(it) else it } }
    }

    private fun save() = store.save(_items.value)

    private fun tempFile(id: String) = File(partialDir, "$id.part")

    private fun torrentMetaFile(id: String) = File(partialDir, "$id.torrent")

    private class Running(val segs: List<Segment>, val resumable: Boolean) {
        val done = AtomicLongArray(segs.size).also { arr -> segs.forEachIndexed { i, s -> arr.set(i, s.downloaded) } }
        val bytesCounter = AtomicLong(0)
        @Volatile var lastTick = System.nanoTime()
        @Volatile var speed = 0L

        fun totalDone(): Long {
            var sum = 0L
            for (i in 0 until done.length()) sum += done[i]
            return sum
        }

        fun snapshot(): List<Segment> = segs.mapIndexed { i, s -> s.copy(downloaded = done[i]) }
    }

    companion object {
        const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}
