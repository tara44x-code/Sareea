package com.sdm.plus.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.sdm.plus.ui.SubSrc
import java.io.File

/** All videos on the phone (from Android's media library), and the subtitle files sitting next to them. */
object VideoLibrary {

    data class Video(
        val id: Long,
        val uri: String,
        val name: String, // file name with extension
        val title: String, // without extension
        val folder: String, // e.g. Movies/Marvel
        val path: String?,
        val durationMs: Long,
        val size: Long,
        val addedAt: Long,
    )

    private val BASE: Uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    /** Reads every video (needs the "videos" permission). Off the main thread. */
    fun videos(ctx: Context): List<Video> {
        val cols = arrayOf(
            MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.RELATIVE_PATH,
            MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.DATE_ADDED,
        )
        val out = mutableListOf<Video>()
        ctx.contentResolver.query(BASE, cols, null, null, "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1).orEmpty()
                if (name.endsWith(".part") || name.startsWith(".")) continue
                out += Video(
                    id = id,
                    uri = ContentUris.withAppendedId(BASE, id).toString(),
                    name = name,
                    title = name.substringBeforeLast('.'),
                    folder = c.getString(2).orEmpty().trimEnd('/').ifBlank { "/" },
                    path = c.getString(3),
                    durationMs = c.getLong(4),
                    size = c.getLong(5),
                    addedAt = c.getLong(6),
                )
            }
        }
        return out
    }

    fun thumb(ctx: Context, uri: String): android.graphics.Bitmap? = runCatching {
        ctx.contentResolver.loadThumbnail(Uri.parse(uri), android.util.Size(320, 180), null)
    }.getOrNull()

    /** Reading subtitle files (.srt …) from folders needs "all files access" on Android 11+. */
    fun canReadFolders(): Boolean = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()

    // ------------------------------------------------------------------ where a video really is

    /** The real file path of a video link (media library, file, or a file manager's link). Off the main thread. */
    fun pathOf(ctx: Context, uri: Uri): String? = runCatching {
        when (uri.scheme) {
            "file" -> return uri.path
            "content" -> {}
            else -> return null
        }
        // 1) Android's own file picker: "primary:Movies/film.mp4"
        if (uri.authority == "com.android.externalstorage.documents") runCatching {
            val id = DocumentsContract.getDocumentId(uri)
            val (vol, rel) = id.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            val root = if (vol.equals("primary", true)) Environment.getExternalStorageDirectory().path else "/storage/$vol"
            return "$root/$rel"
        }
        // 2) Media library, and file managers that tell the path
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.startsWith("/") }?.let { return it }
            }
        }
        // 3) The end of the link is often the path (…/device_storage/0/Movies/film.mp4)
        val segs = uri.pathSegments.map { Uri.decode(it) }
        val storage = Environment.getExternalStorageDirectory().path
        if (canReadFolders()) for (i in segs.indices) {
            val f = File(storage, segs.drop(i).joinToString("/"))
            if (segs.size - i >= 1 && f.isFile) return f.path
        }
        // 4) Same name and size in the media library
        val (name, size) = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) to (if (c.isNull(1)) -1L else c.getLong(1)) else null
        } ?: return null
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME}=?" + if (size > 0) " AND ${MediaStore.MediaColumns.SIZE}=?" else ""
        val args = if (size > 0) arrayOf(name, size.toString()) else arrayOf(name)
        for (base in listOf(BASE, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)) {
            ctx.contentResolver.query(base, arrayOf(MediaStore.MediaColumns.DATA), sel, args, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        }
        null
    }.getOrNull()

    /** The media-library videos of one folder (by path), sorted by name; for next/previous. */
    fun folderVideos(ctx: Context, dir: String): List<Video> = runCatching {
        val out = mutableListOf<Video>()
        val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DATA)
        ctx.contentResolver.query(BASE, cols, "${MediaStore.Video.Media.DATA} LIKE ?", arrayOf("$dir/%"), "${MediaStore.Video.Media.DISPLAY_NAME} COLLATE NOCASE")?.use { c ->
            while (c.moveToNext()) {
                val p = c.getString(2) ?: continue
                if (File(p).parent != dir) continue // not sub-folders
                val name = c.getString(1).orEmpty()
                out += Video(c.getLong(0), ContentUris.withAppendedId(BASE, c.getLong(0)).toString(), name, name.substringBeforeLast('.'), "", p, 0, 0, 0)
            }
        }
        out
    }.getOrDefault(emptyList())

    // ------------------------------------------------------------------ subtitles next to a video

    private val SUB_EXT = setOf("srt", "vtt", "ass", "ssa", "sub")
    private val EP = Regex("""(?i)(?:s(\d{1,2})[ ._-]*e(\d{1,3})|\b(\d{1,2})x(\d{2,3})\b|\b(?:ep?|episode|الحلقة)[ ._-]*(\d{1,3}))""")

    private fun episode(name: String): Pair<Int, Int>? = EP.find(name)?.groupValues?.let { g ->
        when {
            g[1].isNotEmpty() -> g[1].toInt() to g[2].toInt()
            g[3].isNotEmpty() -> g[3].toInt() to g[4].toInt()
            g[5].isNotEmpty() -> -1 to g[5].toInt()
            else -> null
        }
    }

    private fun sameEpisode(a: Pair<Int, Int>, b: Pair<Int, Int>) =
        a.second == b.second && (a.first == b.first || a.first == -1 || b.first == -1)

    /**
     * Subtitle files for the video at [videoPath], best first:
     * same name → same name + language (Film.ar.srt) → same episode (S01E05) → the folder's only subtitle →
     * (folder with this one video) all of them → otherwise every subtitle in the folder, to choose from.
     * Also looks in a "Subs" / "Subtitles" folder beside it. Copies are saved as UTF-8 (old Arabic files).
     */
    fun findSubs(ctx: Context, videoPath: String, preferLang: String): List<SubSrc> = runCatching {
        if (!canReadFolders()) return emptyList()
        val video = File(videoPath)
        val dir = video.parentFile ?: return emptyList()
        val base = video.name.substringBeforeLast('.').lowercase()
        val files = buildList {
            dir.listFiles()?.let { addAll(it) }
            dir.listFiles()?.filter { it.isDirectory && it.name.lowercase() in setOf("subs", "sub", "subtitles", "subtitle", "ترجمة", "الترجمة") }
                ?.forEach { d ->
                    d.listFiles()?.let { addAll(it) }
                    // Subs/<video name>/*.srt (common in downloaded series)
                    d.listFiles()?.filter { it.isDirectory && it.name.lowercase() == base }?.forEach { e -> e.listFiles()?.let { addAll(it) } }
                }
        }.filter { it.isFile && it.extension.lowercase() in SUB_EXT && it.length() in 1..8_000_000 }
        if (files.isEmpty()) return emptyList()

        val exact = files.filter { it.nameWithoutExtension.lowercase() == base }
        val withLang = files.filter {
            val n = it.nameWithoutExtension.lowercase()
            n.startsWith("$base.") && n.substring(base.length + 1).split('.').all { p -> p.length in 1..12 }
        }
        val ep = episode(video.name)
        val byEpisode = if (ep == null) emptyList() else files.filter { f -> episode(f.name)?.let { sameEpisode(it, ep) } == true }
        val inSubFolderNamed = files.filter { it.parentFile?.name?.lowercase() == base }
        val videosHere = dir.listFiles()?.count { it.isFile && it.extension.lowercase() in setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "flv", "wmv", "3gp") } ?: 1

        var chosen = (exact + withLang + byEpisode + inSubFolderNamed).distinct()
        var unsure = false
        if (chosen.isEmpty()) chosen = when {
            files.size == 1 -> files
            videosHere <= 1 -> files
            // A series folder whose other subtitles all name an episode: none belongs to this one.
            ep != null && files.all { episode(it.name) != null } -> emptyList()
            else -> files.also { unsure = true } // not sure: all of them in the menu, none turned on by itself
        }
        chosen.take(12).mapNotNull { f -> copyUtf8(ctx, f, preferLang)?.let { if (unsure) it.copy(name = "~ " + it.name) else it } }
            // the preferred language first
            .sortedByDescending { it.lang == preferLang }
    }.getOrDefault(emptyList())

    /** A UTF-8 copy (Arabic in old encodings would show as ÇáÚ…), named so the language shows in the menu. */
    private fun copyUtf8(ctx: Context, f: File, preferLang: String): SubSrc? = runCatching {
        val ext = f.extension.lowercase().let { if (it == "sub") "srt" else it }
        var name = f.name
        val langInName = f.nameWithoutExtension.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..3 && it.all(Char::isLetter) }
        val text = SubText.decode(f.readBytes(), langInName)
        if (ext == "srt" && !text.contains("-->")) return null // MicroDVD .sub and other formats the player cannot read
        // No language in the name: find it from the text (Arabic letters → ar).
        val lang = langInName ?: run {
            val letters = text.count { it.isLetter() }
            val arabic = text.count { it in '\u0600'..'\u06FF' }
            when {
                letters == 0 -> null
                arabic * 3 > letters -> "ar"
                preferLang == "en" && arabic == 0 -> "en"
                else -> null
            }
        }
        if (langInName == null && lang != null) name = f.nameWithoutExtension + ".$lang.$ext"
        val dir = File(ctx.cacheDir, "autosubs").apply { mkdirs() }
        val out = File(dir, "${(f.path + f.lastModified()).hashCode().toUInt()}" + (lang?.let { ".$it" } ?: "") + ".$ext")
        if (!out.exists()) out.writeText(text, Charsets.UTF_8)
        SubSrc(Uri.fromFile(out).toString(), name)
    }.getOrNull()
}
