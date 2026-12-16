@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.sdm.plus.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.sdm.plus.R
import com.sdm.plus.player.MusicLibrary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private enum class MusicTab(val label: Int) { SONGS(R.string.m_songs), ARTISTS(R.string.m_artists), ALBUMS(R.string.m_albums), FOLDERS(R.string.m_folders), PLAYLISTS(R.string.m_playlists) }

/** Music on the phone: songs, artists, albums, folders and your playlists; plays in the SDM player. */
@Composable
fun MusicScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val perm = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, perm) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    var songs by remember { mutableStateOf<List<MusicLibrary.Song>?>(null) }
    var tab by remember { mutableStateOf(MusicTab.SONGS) }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    // Opened group (artist / album / folder / playlist name) and its songs
    var group by remember { mutableStateOf<Pair<String, List<MusicLibrary.Song>>?>(null) }
    var openPlaylist by remember { mutableStateOf<String?>(null) }
    var playlists by remember { mutableStateOf(MusicLibrary.playlists(ctx)) }
    var addToList by remember { mutableStateOf<List<MusicLibrary.Song>?>(null) }
    var newList by remember { mutableStateOf(false) }
    val unknown = stringResource(R.string.m_unknown)

    LaunchedEffect(granted) {
        if (granted) songs = withContext(Dispatchers.IO) { runCatching { MusicLibrary.songs(ctx) }.getOrDefault(emptyList()) }
        else ask.launch(perm)
    }

    fun play(list: List<MusicLibrary.Song>, index: Int, shuffle: Boolean = false) {
        if (list.isEmpty()) return
        PlayerActivity.openList(ctx, list.map { PlayItem(it.uri, it.title, emptyList()) }, index, shuffle)
    }

    BackHandler {
        when {
            group != null -> group = null
            openPlaylist != null -> openPlaylist = null
            else -> onBack()
        }
    }

    val all = songs.orEmpty()
    val q = query.trim().lowercase()
    val filtered = if (q.isEmpty()) all else all.filter { q in it.title.lowercase() || q in it.artist.lowercase() || q in it.album.lowercase() }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (group != null) group = null else if (openPlaylist != null) openPlaylist = null else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                },
                title = {
                    if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.m_search)) }, modifier = Modifier.fillMaxWidth())
                    else Text(group?.first ?: openPlaylist ?: stringResource(R.string.m_title))
                },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, null) }
                },
            )
        },
        floatingActionButton = {
            val list = group?.second ?: if (tab == MusicTab.SONGS) filtered else null
            if (!list.isNullOrEmpty()) ExtendedFloatingActionButton(
                onClick = { play(list, (list.indices).random(), shuffle = true) },
                icon = { Icon(Icons.Filled.Shuffle, null) },
                text = { Text(stringResource(R.string.m_shuffle_all)) },
                containerColor = Neon.Violet,
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                !granted -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.m_need_perm))
                    Spacer(Modifier.size(12.dp))
                    Button(onClick = { ask.launch(perm) }) { Text(stringResource(R.string.m_allow)) }
                }
                songs == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                group != null -> SongList(group!!.second, onPlay = { l, i -> play(l, i) }, onLong = { addToList = listOf(it) })
                openPlaylist != null -> {
                    val pl = playlists.firstOrNull { it.name == openPlaylist }
                    val items = pl?.items.orEmpty()
                    val asSongs = items.map { e -> all.firstOrNull { it.uri == e.uri } ?: MusicLibrary.Song(0, e.uri, e.title, e.artist, "", 0, 0, "", 0) }
                    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.m_count, asSongs.size), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = {
                            MusicLibrary.deletePlaylist(ctx, openPlaylist!!); playlists = MusicLibrary.playlists(ctx); openPlaylist = null
                        }) { Text(stringResource(R.string.m_delete_list), color = MaterialTheme.colorScheme.error) }
                    }
                    SongList(asSongs, onPlay = { l, i -> play(l, i) }, onLong = { s ->
                        MusicLibrary.removeFrom(ctx, openPlaylist!!, s.uri); playlists = MusicLibrary.playlists(ctx)
                    }, longIcon = true)
                }
                else -> {
                    ScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 8.dp) {
                        MusicTab.entries.forEach { t -> Tab(selected = tab == t, onClick = { tab = t }, text = { Text(stringResource(t.label)) }) }
                    }
                    when (tab) {
                        MusicTab.SONGS -> if (filtered.isEmpty()) Empty() else SongList(filtered, onPlay = { l, i -> play(l, i) }, onLong = { addToList = listOf(it) })
                        MusicTab.ARTISTS -> GroupList(filtered.groupBy { it.artist.ifBlank { unknown } }, Icons.Filled.Person) { k, l -> group = k to l }
                        MusicTab.ALBUMS -> GroupList(filtered.groupBy { it.album.ifBlank { unknown } }, Icons.Filled.Album) { k, l -> group = k to l }
                        MusicTab.FOLDERS -> GroupList(filtered.groupBy { it.folder.ifBlank { "/" } }, Icons.Filled.Folder) { k, l -> group = k to l }
                        MusicTab.PLAYLISTS -> Column {
                            TextButton(onClick = { newList = true }, modifier = Modifier.padding(8.dp)) {
                                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.m_new_list))
                            }
                            LazyColumn {
                                items(playlists, key = { it.name }) { p ->
                                    Row(
                                        Modifier.fillMaxWidth().combinedClickable(onClick = { openPlaylist = p.name }).padding(horizontal = 16.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(Icons.Filled.QueueMusic, null, tint = Neon.Cyan)
                                        Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(p.name, style = MaterialTheme.typography.titleSmall)
                                            Text(stringResource(R.string.m_count, p.items.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Add songs to a playlist (long press on a song)
    addToList?.let { chosen ->
        AlertDialog(
            onDismissRequest = { addToList = null },
            title = { Text(stringResource(R.string.m_add_to)) },
            text = {
                Column {
                    if (playlists.isEmpty()) Text(stringResource(R.string.m_no_lists))
                    playlists.forEach { p ->
                        Text(
                            p.name,
                            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {
                                MusicLibrary.addTo(ctx, p.name, chosen.map { MusicLibrary.Entry(it.uri, it.title, it.artist) })
                                playlists = MusicLibrary.playlists(ctx); addToList = null
                            }).padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { newList = true }) { Text(stringResource(R.string.m_new_list)) } },
            dismissButton = { TextButton(onClick = { addToList = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (newList) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { newList = false },
            title = { Text(stringResource(R.string.m_new_list)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.m_list_name)) }) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    MusicLibrary.createPlaylist(ctx, name.trim())
                    addToList?.let { chosen -> MusicLibrary.addTo(ctx, name.trim(), chosen.map { MusicLibrary.Entry(it.uri, it.title, it.artist) }); addToList = null }
                    playlists = MusicLibrary.playlists(ctx); newList = false
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { newList = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Empty() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.m_empty)) }
}

@Composable
private fun SongList(
    list: List<MusicLibrary.Song>,
    onPlay: (List<MusicLibrary.Song>, Int) -> Unit,
    onLong: (MusicLibrary.Song) -> Unit,
    longIcon: Boolean = false,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        items(list.size, key = { list[it].uri + it }) { i ->
            val s = list[i]
            Row(
                Modifier.fillMaxWidth().combinedClickable(onClick = { onPlay(list, i) }, onLongClick = { onLong(s) })
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(s.uri)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        listOf(s.artist, if (s.durationMs > 0) fmtTime(s.durationMs) else "").filter { it.isNotBlank() }.joinToString(" • "),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { onLong(s) }) {
                    Icon(if (longIcon) Icons.Filled.Delete else Icons.AutoMirrored.Filled.PlaylistAdd, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Cover(uri: String) {
    val ctx = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { MusicLibrary.cover(ctx, uri)?.asImageBitmap() }
    }
    Box(
        Modifier.size(46.dp).clip(RoundedCornerShape(10.dp)).background(Neon.Violet.copy(alpha = 0.25f)),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(Icons.Filled.MusicNote, null, tint = Neon.Cyan)
    }
}

@Composable
private fun GroupList(
    groups: Map<String, List<MusicLibrary.Song>>,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onOpen: (String, List<MusicLibrary.Song>) -> Unit,
) {
    val keys = remember(groups) { groups.keys.sortedBy { it.lowercase() } }
    if (keys.isEmpty()) return Empty()
    LazyColumn(Modifier.fillMaxSize()) {
        items(keys, key = { it }) { k ->
            val l = groups[k].orEmpty()
            Row(
                Modifier.fillMaxWidth().combinedClickable(onClick = { onOpen(k, l) }).padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, tint = Neon.Cyan)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(k, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.m_count, l.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
