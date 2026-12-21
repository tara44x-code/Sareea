@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.sdm.plus.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.sdm.plus.R
import com.sdm.plus.player.PlayerPrefs
import com.sdm.plus.player.VideoLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class VideoTab(val label: Int) { FOLDERS(R.string.v_folders), ALL(R.string.v_all), CONTINUE(R.string.v_continue) }
private enum class VideoSort(val label: Int) { NAME(R.string.v_sort_name), DATE(R.string.v_sort_date), SIZE(R.string.v_sort_size) }

/** Videos on the phone: by folder, all of them, and the ones to continue; plays in the SDM player. */
@Composable
fun VideoScreen(onBack: () -> Unit, onPlayLink: () -> Unit = {}, onOpenIptv: () -> Unit = {}) {
    val ctx = LocalContext.current
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var videos by remember { mutableStateOf<List<VideoLibrary.Video>?>(null) }
    var tab by remember { mutableStateOf(VideoTab.FOLDERS) }
    var sort by remember { mutableStateOf(VideoSort.NAME) }
    var sortMenu by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var folder by remember { mutableStateOf<String?>(null) }
    // Back from the player / from Android's settings: fresh progress and permission.
    var resumed by remember { mutableIntStateOf(0) }
    var canReadSubs by remember { mutableStateOf(VideoLibrary.canReadFolders()) }
    val prefs = remember { PlayerPrefs(ctx) }

    LifecycleResumeEffect(Unit) {
        resumed++
        canReadSubs = VideoLibrary.canReadFolders()
        granted = ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }
    LaunchedEffect(granted) {
        if (granted) videos = withContext(Dispatchers.IO) { runCatching { VideoLibrary.videos(ctx) }.getOrDefault(emptyList()) }
        else ask.launch(perm)
    }

    BackHandler { if (folder != null) folder = null else onBack() }

    val all = videos.orEmpty()
    val q = query.trim().lowercase()
    val filtered = (if (q.isEmpty()) all else all.filter { q in it.name.lowercase() || q in it.folder.lowercase() }).let { l ->
        when (sort) {
            VideoSort.NAME -> l
            VideoSort.DATE -> l.sortedByDescending { it.addedAt }
            VideoSort.SIZE -> l.sortedByDescending { it.size }
        }
    }

    fun play(list: List<VideoLibrary.Video>, index: Int) {
        if (list.isEmpty()) return
        PlayerActivity.openList(ctx, list.map { PlayItem(it.uri, it.title, emptyList()) }, index)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (folder != null) folder = null else onBack() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                },
                title = {
                    if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.v_search)) }, modifier = Modifier.fillMaxWidth())
                    else Text(folder?.substringAfterLast('/') ?: stringResource(R.string.v_title), maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    IconButton(onClick = onPlayLink) { Icon(Icons.Filled.Link, stringResource(R.string.link_play_title)) }
                    IconButton(onClick = onOpenIptv) { Icon(Icons.Filled.LiveTv, stringResource(R.string.iptv_title)) }
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, null) }
                    Box {
                        IconButton(onClick = { sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.v_sort)) }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            VideoSort.entries.forEach { s ->
                                DropdownMenuItem(
                                    text = { Text(stringResource(s.label), color = if (s == sort) Neon.Cyan else Color.Unspecified) },
                                    onClick = { sort = s; sortMenu = false },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            if (granted && !canReadSubs) SubsAccessBanner()
            when {
                !granted -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.v_need_perm))
                    Spacer(Modifier.size(12.dp))
                    Button(onClick = { ask.launch(perm) }) { Text(stringResource(R.string.m_allow)) }
                }
                videos == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                folder != null -> {
                    val list = filtered.filter { it.folder == folder }
                    VideoList(list, prefs, resumed) { i -> play(list, i) }
                }
                else -> {
                    TabRow(selectedTabIndex = tab.ordinal) {
                        VideoTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(stringResource(t.label)) }) }
                    }
                    when (tab) {
                        VideoTab.FOLDERS -> FolderList(filtered.groupBy { it.folder }) { folder = it }
                        VideoTab.ALL -> VideoList(filtered, prefs, resumed) { i -> play(filtered, i) }
                        VideoTab.CONTINUE -> {
                            val list = remember(filtered, resumed) {
                                filtered.filter { prefs.position(it.uri) > 0 }.sortedByDescending { prefs.positionAt(it.uri) }
                            }
                            // Each one continues by itself; next/previous go through its folder.
                            VideoList(list, prefs, resumed) { i ->
                                val v = list[i]
                                val inFolder = all.filter { it.folder == v.folder }
                                play(inFolder, inFolder.indexOfFirst { it.uri == v.uri }.coerceAtLeast(0))
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Asks once for "all files access", needed to read the subtitle files beside the videos. */
@Composable
private fun SubsAccessBanner() {
    val ctx = LocalContext.current
    Card(
        Modifier.fillMaxWidth().padding(10.dp),
        colors = CardDefaults.cardColors(containerColor = Neon.Panel2),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Subtitles, null, tint = Neon.Cyan)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.v_subs_access), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = {
                runCatching {
                    ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                }.onFailure { runCatching { ctx.startActivity(Intent(AndroidSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } }
            }) { Text(stringResource(R.string.m_allow)) }
        }
    }
}

@Composable
private fun FolderList(groups: Map<String, List<VideoLibrary.Video>>, onOpen: (String) -> Unit) {
    val keys = remember(groups) { groups.keys.sortedBy { it.lowercase() } }
    if (keys.isEmpty()) return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.v_empty)) }
    LazyColumn(Modifier.fillMaxSize()) {
        items(keys, key = { it }) { k ->
            val l = groups[k].orEmpty()
            Row(
                Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(k) }).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The folder's newest video as its picture
                Box {
                    Thumb(l.maxByOrNull { it.addedAt }!!.uri, Modifier.width(112.dp).height(63.dp))
                    Icon(Icons.Filled.Folder, null, tint = Neon.Cyan, modifier = Modifier.align(Alignment.TopStart).padding(4.dp).size(18.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(k.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.v_count, l.size) + " • " + k,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoList(list: List<VideoLibrary.Video>, prefs: PlayerPrefs, resumed: Int, onPlay: (Int) -> Unit) {
    if (list.isEmpty()) return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.v_empty)) }
    LazyColumn(Modifier.fillMaxSize()) {
        items(list.size, key = { list[it].uri }) { i ->
            val v = list[i]
            val pos = remember(v.uri, resumed) { prefs.position(v.uri) }
            Row(
                Modifier.fillMaxWidth().combinedClickable(onClick = { onPlay(i) }).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(128.dp).height(72.dp)) {
                    Thumb(v.uri, Modifier.fillMaxSize())
                    if (v.durationMs > 0) Text(
                        fmtTime(v.durationMs), fontSize = 11.sp, color = Color.White,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                            .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                    // Watched so far
                    if (pos > 0 && v.durationMs > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth((pos.toFloat() / v.durationMs).coerceIn(0.02f, 1f)).background(Neon.brush))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(v.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        listOf(fmtBytes(v.size), v.name.substringAfterLast('.', "").uppercase()).filter { it.isNotBlank() }.joinToString(" • "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Thumb(uri: String, modifier: Modifier) {
    val ctx = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { VideoLibrary.thumb(ctx, uri)?.asImageBitmap() }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(Neon.Violet.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Filled.Movie, null, tint = Neon.Cyan)
    }
}

private fun fmtBytes(b: Long): String = when {
    b <= 0 -> ""
    b >= 1L shl 30 -> "%.2f GB".format(b / (1024.0 * 1024 * 1024))
    b >= 1L shl 20 -> "%.0f MB".format(b / (1024.0 * 1024))
    else -> "%.0f KB".format(b / 1024.0)
}
