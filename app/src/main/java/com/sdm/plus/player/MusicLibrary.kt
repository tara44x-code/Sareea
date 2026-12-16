package com.sdm.plus.player

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** All music on the phone (from Android's media library), and the user's own playlists. */
object MusicLibrary {

    data class Song(
        val id: Long,
        val uri: String,
        val title: String,
        val artist: String,
        val album: String,
        val albumId: Long,
        val durationMs: Long,
        val folder: String,
        val addedAt: Long,
    )

    /** Reads every song (needs the "music and audio" permission). Off the main thread. */
    fun songs(ctx: Context): List<Song> {
        val base = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val cols = arrayOf(
            MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.RELATIVE_PATH, MediaStore.Audio.Media.DATE_ADDED, MediaStore.Audio.Media.DISPLAY_NAME,
        )
        // Real songs: not ringtones/notification sounds, and longer than 20 s.
        val where = "${MediaStore.Audio.Media.DURATION} >= 20000"
        val out = mutableListOf<Song>()
        ctx.contentResolver.query(base, cols, where, null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val artist = c.getString(2)?.takeIf { it.isNotBlank() && it != "<unknown>" } ?: ""
                out += Song(
                    id = id,
                    uri = ContentUris.withAppendedId(base, id).toString(),
                    title = c.getString(1)?.takeIf { it.isNotBlank() } ?: c.getString(8).orEmpty().substringBeforeLast('.'),
                    artist = artist,
                    album = c.getString(3).orEmpty(),
                    albumId = c.getLong(4),
                    durationMs = c.getLong(5),
                    folder = c.getString(6).orEmpty().trimEnd('/'),
                    addedAt = c.getLong(7),
                )
            }
        }
        return out
    }

    /** Small cover picture of a song (null if it has none). Off the main thread. */
    fun cover(ctx: Context, uri: String, size: Int = 160): android.graphics.Bitmap? = runCatching {
        ctx.contentResolver.loadThumbnail(Uri.parse(uri), android.util.Size(size, size), null)
    }.getOrNull()

    // ------------------------------------------------------------------ playlists

    data class Entry(val uri: String, val title: String, val artist: String)
    data class Playlist(val name: String, val items: List<Entry>)

    private fun file(ctx: Context) = File(ctx.filesDir, "playlists.json")

    fun playlists(ctx: Context): List<Playlist> = runCatching {
        val a = JSONArray(file(ctx).readText())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val it = o.optJSONArray("items") ?: JSONArray()
            Playlist(o.getString("name"), (0 until it.length()).map { k ->
                it.getJSONObject(k).let { e -> Entry(e.getString("uri"), e.optString("title"), e.optString("artist")) }
            })
        }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(ctx: Context, list: List<Playlist>) {
        val a = JSONArray()
        list.forEach { p ->
            val items = JSONArray()
            p.items.forEach { e -> items.put(JSONObject().put("uri", e.uri).put("title", e.title).put("artist", e.artist)) }
            a.put(JSONObject().put("name", p.name).put("items", items))
        }
        val tmp = File(file(ctx).path + ".tmp")
        tmp.writeText(a.toString())
        tmp.renameTo(file(ctx))
    }

    fun createPlaylist(ctx: Context, name: String) {
        val list = playlists(ctx)
        if (list.none { it.name == name }) save(ctx, list + Playlist(name, emptyList()))
    }

    fun deletePlaylist(ctx: Context, name: String) = save(ctx, playlists(ctx).filter { it.name != name })

    fun addTo(ctx: Context, name: String, songs: List<Entry>) {
        save(ctx, playlists(ctx).map { p ->
            if (p.name == name) p.copy(items = p.items + songs.filter { s -> p.items.none { it.uri == s.uri } }) else p
        })
    }

    fun removeFrom(ctx: Context, name: String, uri: String) {
        save(ctx, playlists(ctx).map { p -> if (p.name == name) p.copy(items = p.items.filter { it.uri != uri }) else p })
    }
}
