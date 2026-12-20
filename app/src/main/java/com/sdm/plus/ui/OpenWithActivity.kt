package com.sdm.plus.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import com.sdm.plus.player.VideoLibrary
import java.io.File

/**
 * SDM+ in Android's "Open with" list for videos and music. Passes the file (or a video/stream link)
 * to the SDM player; a video from a folder comes with the folder's other videos (next / previous),
 * and the player then picks up the subtitle files beside it.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class OpenWithActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null) { finish(); return }
        val mime = intent.type ?: contentResolver.getType(uri) ?: ""
        val title = nameOf(uri)
        val isVideo = mime.startsWith("video/") || com.sdm.plus.engine.FileUtils.categoryOf(title) == "Video"

        Thread {
            // Video in a folder: play it from the media library with its neighbours.
            val list = if (isVideo && uri.scheme != "http" && uri.scheme != "https") runCatching {
                val path = VideoLibrary.pathOf(this, uri) ?: return@runCatching null
                val dir = File(path).parent ?: return@runCatching null
                val here = VideoLibrary.folderVideos(this, dir)
                val i = here.indexOfFirst { it.path == path }
                if (i < 0) null else here to i
            }.getOrNull() else null
            runOnUiThread {
                if (list != null) {
                    PlayerActivity.openList(this, list.first.map { PlayItem(it.uri, it.title, emptyList()) }, list.second)
                } else {
                    startActivity(
                        Intent(this, PlayerActivity::class.java)
                            .setDataAndType(uri, intent.type)
                            .putExtra(PlayerActivity.EXTRA_TITLE, title.substringBeforeLast('.').ifBlank { title })
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    )
                }
                finish()
            }
        }.start()
    }

    private fun nameOf(uri: Uri): String = runCatching {
        if (uri.scheme == "content") contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } else null
    }.getOrNull() ?: Uri.decode(uri.lastPathSegment ?: "").substringAfterLast('/').ifBlank { "Video" }
}
