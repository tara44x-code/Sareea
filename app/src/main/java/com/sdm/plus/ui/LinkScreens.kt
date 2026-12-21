@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package com.sdm.plus.ui

import android.net.Uri
import android.widget.Toast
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.sdm.plus.R
import com.sdm.plus.player.Iptv
import com.sdm.plus.player.Streams
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ============================================================== play a link

private enum class LinkType(val label: Int) { AUTO(R.string.link_auto), FILE(R.string.link_file), HLS(R.string.link_hls), DASH(R.string.link_dash) }

/**
 * Plays a link without downloading it: a film file, an HLS (m3u8) or DASH (mpd) stream, or opens an
 * IPTV (M3U) list. Optional User-Agent / Referer for servers that want them; remembers the links played.
 */
@Composable
fun PlayLinkDialog(initial: String, onDismiss: () -> Unit, onOpenIptv: (Iptv.Source) -> Unit) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(initial.trim()) }
    var ua by remember { mutableStateOf("") }
    var referer by remember { mutableStateOf("") }
    var type by remember { mutableStateOf(LinkType.AUTO) }
    var advanced by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(Streams.history(ctx)) }
    var bad by remember { mutableStateOf(false) }

    fun go() {
        val link = url.trim().let { if (it.startsWith("www.")) "https://$it" else it }
        if (!(link.startsWith("http://") || link.startsWith("https://") || link.startsWith("rtsp://"))) { bad = true; return }
        busy = true
        scope.launch {
            val probe = when (type) {
                LinkType.AUTO -> withContext(Dispatchers.IO) { Streams.probe(link, ua, referer) }
                LinkType.FILE -> Streams.Probe(Streams.Kind.FILE, null, null)
                LinkType.HLS -> Streams.Probe(Streams.Kind.HLS, androidx.media3.common.MimeTypes.APPLICATION_M3U8, null)
                LinkType.DASH -> Streams.Probe(Streams.Kind.DASH, androidx.media3.common.MimeTypes.APPLICATION_MPD, null)
            }
            busy = false
            val host = Uri.parse(link).host
            val raw = probe.title?.takeIf { it.isNotBlank() } ?: host ?: link
            // "Film.mp4" → "Film" (but keep a host name as it is)
            val title = if (raw != host && '.' in raw && raw.substringAfterLast('.').length in 2..4) raw.substringBeforeLast('.') else raw
            if (probe.kind == Streams.Kind.IPTV_LIST) {
                val s = withContext(Dispatchers.IO) { Iptv.add(ctx, Uri.parse(link).host ?: "IPTV", link, ua) }
                onDismiss(); onOpenIptv(s); return@launch
            }
            // (A server that refuses the quick look may still play: try anyway.)
            if (probe.kind == Streams.Kind.ERROR) Toast.makeText(ctx, ctx.getString(R.string.link_probe_failed, probe.error ?: ""), Toast.LENGTH_SHORT).show()
            Streams.setHeaders(link, ua, referer)
            Streams.remember(ctx, Streams.Played(link, title, ua, referer, System.currentTimeMillis()))
            PlayerActivity.openList(ctx, listOf(PlayItem(link, title, emptyList(), probe.mime)), 0)
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.link_play_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    url, { url = it; bad = false },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
                    placeholder = { Text(stringResource(R.string.link_hint)) },
                    isError = bad,
                    supportingText = if (bad) { { Text(stringResource(R.string.no_valid_links)) } } else null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { clipboard.getText()?.text?.trim()?.let { url = it; bad = false } }) {
                        Icon(Icons.Filled.ContentPaste, null); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.paste))
                    }
                    TextButton(onClick = { advanced = !advanced }) { Text(stringResource(R.string.link_advanced)) }
                }
                if (advanced) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinkType.entries.forEach { t -> FilterChip(selected = type == t, onClick = { type = t }, label = { Text(stringResource(t.label)) }) }
                    }
                    OutlinedTextField(ua, { ua = it }, singleLine = true, label = { Text("User-Agent") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(referer, { referer = it }, singleLine = true, label = { Text("Referer") }, modifier = Modifier.fillMaxWidth())
                }
                if (history.isNotEmpty()) {
                    Spacer(Modifier.size(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.History, null, tint = Neon.Cyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.link_recent), style = MaterialTheme.typography.titleSmall)
                    }
                    history.take(8).forEach { h ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .combinedClickable(onClick = {
                                    url = h.url; ua = h.ua; referer = h.referer
                                    if (h.ua.isNotBlank() || h.referer.isNotBlank()) advanced = true
                                }).padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(h.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                Text(h.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { Streams.forget(ctx, h.url); history = Streams.history(ctx) }) {
                                Icon(Icons.Filled.Close, null, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (busy) CircularProgressIndicator(Modifier.size(28.dp).padding(4.dp))
            else TextButton(onClick = { go() }) {
                Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.link_play))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ============================================================== IPTV

/** Your IPTV lists (M3U link, Xtream Codes account, a file, or your own lists) and their channels. */
@Composable
fun IptvScreen(openId: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf(Iptv.sources(ctx)) }
    var open by remember { mutableStateOf(sources.firstOrNull { it.id == openId }) }
    var adding by remember { mutableStateOf(false) }
    var recordings by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var renaming by remember { mutableStateOf<Iptv.Source?>(null) }
    var exporting by remember { mutableStateOf<Iptv.Source?>(null) }
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    val selecting = selected.isNotEmpty()

    BackHandler {
        when {
            recordings -> recordings = false
            open != null -> { open = null; sources = Iptv.sources(ctx) }
            selecting -> selected = emptySet()
            else -> onBack()
        }
    }

    if (recordings) { RecordingsView(onBack = { recordings = false }); return }
    val current = open
    if (current != null) {
        ChannelsView(current, onBack = { open = null; sources = Iptv.sources(ctx) }, onRecordings = { recordings = true })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (selecting) selected = emptySet() else onBack() }) {
                        Icon(if (selecting) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                },
                title = { Text(if (selecting) stringResource(R.string.sel_count, selected.size) else stringResource(R.string.iptv_title)) },
                actions = {
                    if (selecting) {
                        IconButton(onClick = { selected = sources.map { it.id }.toSet() }) { Icon(Icons.Filled.SelectAll, stringResource(R.string.sel_all)) }
                        IconButton(onClick = { confirmDelete = selected }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error) }
                    } else {
                        IconButton(onClick = { recordings = true }) { Icon(Icons.Filled.FiberManualRecord, stringResource(R.string.rec_list), tint = Neon.Pink) }
                    }
                },
            )
        },
        floatingActionButton = {
            if (!selecting) ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(stringResource(R.string.iptv_add)) },
                containerColor = Neon.Violet,
            )
        },
    ) { pad ->
        if (sources.isEmpty()) Box(Modifier.fillMaxSize().padding(pad).padding(24.dp), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.iptv_empty))
        } else LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            items(sources, key = { it.id }) { s ->
                var menu by remember { mutableStateOf(false) }
                val isSel = s.id in selected
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (isSel) Neon.Violet.copy(alpha = 0.2f) else androidx.compose.ui.graphics.Color.Transparent)
                        .combinedClickable(
                            onClick = { if (selecting) selected = if (isSel) selected - s.id else selected + s.id else open = s },
                            onLongClick = { selected = if (isSel) selected - s.id else selected + s.id },
                        ).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (selecting) androidx.compose.material3.Checkbox(checked = isSel, onCheckedChange = null)
                    else Icon(if (s.isCustom) Icons.Filled.Star else Icons.Filled.LiveTv, null, tint = if (s.isCustom) Neon.Pink else Neon.Cyan)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            when {
                                s.isCustom -> stringResource(R.string.iptv_my_list)
                                s.url == Iptv.FILE -> stringResource(R.string.iptv_from_file)
                                else -> Uri.parse(s.url).host ?: s.url
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!selecting) Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (!s.isLocal) DropdownMenuItem(
                                text = { Text(stringResource(R.string.iptv_refresh)) },
                                leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                                onClick = {
                                    menu = false
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) { runCatching { Iptv.refresh(ctx, s) }.isSuccess }
                                        Toast.makeText(ctx, if (ok) R.string.iptv_refreshed else R.string.iptv_failed, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            )
                            DropdownMenuItem(text = { Text(stringResource(R.string.iptv_rename)) }, leadingIcon = { Icon(Icons.Filled.Edit, null) },
                                onClick = { menu = false; renaming = s })
                            DropdownMenuItem(text = { Text(stringResource(R.string.iptv_export)) }, leadingIcon = { Icon(Icons.Filled.Save, null) },
                                onClick = { menu = false; exporting = s })
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; confirmDelete = setOf(s.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (adding) AddIptvDialog(onDismiss = { adding = false }) { s -> adding = false; sources = Iptv.sources(ctx); open = s }
    renaming?.let { s ->
        NameDialog(stringResource(R.string.iptv_rename), s.name, onDismiss = { renaming = null }) { n ->
            Iptv.rename(ctx, s.id, n); sources = Iptv.sources(ctx); renaming = null
        }
    }
    exporting?.let { s ->
        ExportFlow(s.name, load = { Iptv.load(ctx, s).let { it.channels to it.epgUrls } }, onDone = { exporting = null })
    }
    confirmDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.iptv_delete_lists, ids.size)) },
            confirmButton = {
                TextButton(onClick = {
                    ids.forEach { Iptv.remove(ctx, it) }
                    sources = Iptv.sources(ctx); selected = emptySet(); confirmDelete = null
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** A name: for renaming a list or making a new one. */
@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_name)) }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onOk(name.trim()) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/**
 * Saves channels as an .m3u file: you choose the file name (and then where to keep it).
 * [load] runs off the main thread.
 */
@Composable
private fun ExportFlow(defaultName: String, load: () -> Pair<List<Iptv.Channel>, List<String>>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(defaultName.replace(Regex("""[\\/:*?"<>|]"""), "_")) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        if (uri == null) { onDone(); return@rememberLauncherForActivityResult }
        scope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { val (c, e) = load(); Iptv.export(ctx, uri, c, e) }.isSuccess }
            Toast.makeText(ctx, if (ok) R.string.iptv_exported else R.string.iptv_failed, Toast.LENGTH_SHORT).show()
            onDone()
        }
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.iptv_export)) },
        text = {
            OutlinedTextField(
                name, { name = it }, singleLine = true,
                label = { Text(stringResource(R.string.iptv_file_name)) },
                suffix = { Text(".m3u") },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val n = name.trim().removeSuffix(".m3u").removeSuffix(".m3u8").ifBlank { "playlist" }
                save.launch("$n.m3u")
            }) { Text(stringResource(R.string.iptv_save)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

private enum class IptvKind(val label: Int) { M3U(R.string.iptv_m3u), XTREAM(R.string.iptv_xtream), FILE(R.string.iptv_file), MINE(R.string.iptv_mine) }

@Composable
private fun AddIptvDialog(onDismiss: () -> Unit, onAdded: (Iptv.Source) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(IptvKind.M3U) }
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var ua by remember { mutableStateOf("") }
    var epg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    /** Adds the list and checks it really is one (else removes it again). */
    fun addChecked(make: () -> Iptv.Source) {
        busy = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val s = make()
                    runCatching { Iptv.channels(ctx, s, forceRefresh = !s.isLocal).also { if (it.isEmpty()) error("empty") } }
                        .onFailure { Iptv.remove(ctx, s.id) }.getOrThrow()
                    s
                }
            }
            busy = false
            r.onSuccess(onAdded).onFailure { error = ctx.getString(R.string.iptv_failed) + " (" + (it.message ?: "") + ")" }
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) addChecked { Iptv.importFile(ctx, uri, name.ifBlank { uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "IPTV" }) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.iptv_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IptvKind.entries.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k; error = null }, label = { Text(stringResource(k.label)) }) }
                }
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_name)) }, modifier = Modifier.fillMaxWidth())
                when (kind) {
                    IptvKind.M3U -> {
                        OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.iptv_url)) }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        OutlinedTextField(ua, { ua = it }, singleLine = true, label = { Text("User-Agent " + stringResource(R.string.optional)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(epg, { epg = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_epg_url)) }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    }
                    IptvKind.XTREAM -> {
                        OutlinedTextField(server, { server = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_server)) }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        OutlinedTextField(user, { user = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_user)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(pass, { pass = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_pass)) }, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation())
                    }
                    IptvKind.FILE -> Text(stringResource(R.string.iptv_file_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    IptvKind.MINE -> Text(stringResource(R.string.iptv_mine_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            if (busy) CircularProgressIndicator(Modifier.size(28.dp).padding(4.dp))
            else TextButton(onClick = {
                when (kind) {
                    IptvKind.M3U -> if (url.isNotBlank()) addChecked { Iptv.add(ctx, name, url.trim(), ua, epg) }
                    IptvKind.XTREAM -> if (server.isNotBlank() && user.isNotBlank()) addChecked {
                        Iptv.add(ctx, name.ifBlank { Uri.parse(Iptv.xtreamUrl(server, user, pass)).host ?: "Xtream" }, Iptv.xtreamUrl(server, user, pass))
                    }
                    IptvKind.FILE -> pickFile.launch(arrayOf("*/*"))
                    IptvKind.MINE -> onAdded(Iptv.createCustom(ctx, name.ifBlank { ctx.getString(R.string.iptv_my_list) }))
                }
            }) { Text(stringResource(if (kind == IptvKind.FILE) R.string.iptv_pick else R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Puts channels in one of your lists (or a new one). */
@Composable
private fun AddToListDialog(channels: List<Iptv.Channel>, exclude: String, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val mine = remember { Iptv.sources(ctx).filter { it.isCustom && it.id != exclude } }
    var newName by remember { mutableStateOf("") }
    fun put(target: Iptv.Source) {
        val n = Iptv.addTo(ctx, target, channels)
        Toast.makeText(ctx, ctx.getString(R.string.iptv_added_to, n, target.name), Toast.LENGTH_SHORT).show()
        onDone()
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.iptv_add_to, channels.size)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                mine.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = { put(s) }).padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Star, null, tint = Neon.Pink); Spacer(Modifier.width(10.dp)); Text(s.name)
                    }
                }
                OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_new_list)) }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            TextButton(onClick = { if (newName.isNotBlank()) put(Iptv.createCustom(ctx, newName.trim())) }) { Text(stringResource(R.string.iptv_create_add)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ChannelsView(source: Iptv.Source, onBack: () -> Unit, onRecordings: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<Iptv.Channel>?>(null) }
    var epgUrls by remember { mutableStateOf<List<String>>(emptyList()) }
    var failed by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var group by remember { mutableStateOf<String?>(null) } // null = all, "★" = favourites
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var favs by remember { mutableStateOf(Iptv.favourites(ctx)) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var addTo by remember { mutableStateOf<List<Iptv.Channel>?>(null) }
    var exportSel by remember { mutableStateOf<List<Iptv.Channel>?>(null) }
    var exportAll by remember { mutableStateOf(false) }
    var schedule by remember { mutableStateOf<Iptv.Channel?>(null) }
    var confirmDel by remember { mutableStateOf<Set<String>?>(null) }
    var epgTick by remember { mutableIntStateOf(0) }
    var hiddenN by remember { mutableIntStateOf(Iptv.hiddenCount(ctx, source.id)) }
    var topMenu by remember { mutableStateOf(false) }
    val selecting = selected.isNotEmpty()

    BackHandler(selecting) { selected = emptySet() }

    LaunchedEffect(source.id, reload) {
        failed = null
        if (reload > 0) channels = null
        withContext(Dispatchers.IO) { runCatching { Iptv.load(ctx, source, forceRefresh = reload > 0 && !source.isLocal) } }
            .onSuccess { channels = it.channels; epgUrls = it.epgUrls }.onFailure { failed = it.message ?: it.javaClass.simpleName }
    }
    // Program guide, after the channels show (it can take a while for big guides)
    LaunchedEffect(channels, epgUrls) {
        val c = channels ?: return@LaunchedEffect
        if (epgUrls.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.IO) { runCatching { com.sdm.plus.player.Epg.load(ctx, source.id, epgUrls, c) } }
        epgTick++
    }
    // the "now" line moves on
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); epgTick++ } }

    val all = channels.orEmpty()
    val groups = remember(all) { all.map { it.group }.filter { it.isNotBlank() }.distinct() }
    val q = query.trim().lowercase()
    val shown = remember(all, group, q, favs) {
        all.filter { c ->
            (group == null || (group == "★" && c.url in favs) || c.group == group) && (q.isEmpty() || q in c.name.lowercase())
        }
    }

    fun play(i: Int) {
        // The shown list is the playlist: next / previous channel, swipe sideways in the player.
        shown.forEach { c -> if (c.ua != null || c.referer != null) Streams.setHeaders(c.url, c.ua, c.referer) }
        val mime = { u: String -> if (Uri.parse(u).path.orEmpty().lowercase().endsWith(".m3u8")) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null }
        PlayerActivity.openList(ctx, shown.map { PlayItem(it.url, it.name, emptyList(), mime(it.url)) }, i, live = true)
    }

    fun recordNow(c: Iptv.Channel) {
        Streams.setHeaders(c.url, c.ua, c.referer)
        com.sdm.plus.service.RecordService.start(ctx, c.url, c.name)
        Toast.makeText(ctx, R.string.rec_started, Toast.LENGTH_SHORT).show()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (selecting) selected = emptySet() else onBack() }) {
                        Icon(if (selecting) Icons.Filled.Close else Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                },
                title = {
                    when {
                        selecting -> Text(stringResource(R.string.sel_count, selected.size))
                        searching -> OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.iptv_search)) }, modifier = Modifier.fillMaxWidth())
                        else -> Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                actions = {
                    if (selecting) {
                        val sel = all.filter { it.url in selected }
                        IconButton(onClick = { selected = shown.map { it.url }.toSet() }) { Icon(Icons.Filled.SelectAll, stringResource(R.string.sel_all)) }
                        IconButton(onClick = { addTo = sel }) { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, stringResource(R.string.iptv_add_to_short)) }
                        IconButton(onClick = { exportSel = sel }) { Icon(Icons.Filled.Save, stringResource(R.string.iptv_export)) }
                        IconButton(onClick = { confirmDel = selected }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error) }
                    } else {
                        IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, null) }
                        Box {
                            IconButton(onClick = { topMenu = true }) { Icon(Icons.Filled.MoreVert, null) }
                            DropdownMenu(expanded = topMenu, onDismissRequest = { topMenu = false }) {
                                if (!source.isLocal) DropdownMenuItem(text = { Text(stringResource(R.string.iptv_refresh)) }, leadingIcon = { Icon(Icons.Filled.Refresh, null) },
                                    onClick = { topMenu = false; reload++ })
                                if (epgUrls.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.iptv_refresh_epg)) }, leadingIcon = { Icon(Icons.Filled.Schedule, null) },
                                    onClick = {
                                        topMenu = false
                                        scope.launch {
                                            val n = withContext(Dispatchers.IO) { runCatching { com.sdm.plus.player.Epg.load(ctx, source.id, epgUrls, all, force = true) }.getOrDefault(0) }
                                            epgTick++
                                            Toast.makeText(ctx, ctx.getString(R.string.iptv_epg_loaded, n), Toast.LENGTH_SHORT).show()
                                        }
                                    })
                                DropdownMenuItem(text = { Text(stringResource(R.string.iptv_export)) }, leadingIcon = { Icon(Icons.Filled.Save, null) },
                                    onClick = { topMenu = false; exportAll = true })
                                DropdownMenuItem(text = { Text(stringResource(R.string.rec_list)) }, leadingIcon = { Icon(Icons.Filled.FiberManualRecord, null, tint = Neon.Pink) },
                                    onClick = { topMenu = false; onRecordings() })
                                if (hiddenN > 0) DropdownMenuItem(text = { Text(stringResource(R.string.iptv_restore_hidden, hiddenN)) }, leadingIcon = { Icon(Icons.Filled.Restore, null) },
                                    onClick = { topMenu = false; Iptv.restoreHidden(ctx, source.id); hiddenN = 0; reload++ })
                                DropdownMenuItem(text = { Text(stringResource(R.string.sel_start)) }, leadingIcon = { Icon(Icons.Filled.Checklist, null) },
                                    onClick = { topMenu = false; shown.firstOrNull()?.let { selected = setOf(it.url) } })
                            }
                        }
                    }
                },
            )
        },
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad)) {
            when {
                failed != null -> Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(stringResource(R.string.iptv_failed) + "\n" + failed)
                    Spacer(Modifier.size(12.dp))
                    Button(onClick = { reload++ }) { Text(stringResource(R.string.retry)) }
                }
                channels == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> {
                    val tabs = listOf<String?>(null, "★") + groups
                    ScrollableTabRow(selectedTabIndex = tabs.indexOf(group).coerceAtLeast(0), edgePadding = 8.dp) {
                        tabs.forEach { g ->
                            Tab(selected = group == g, onClick = { group = g }, text = {
                                Text(
                                    when (g) { null -> stringResource(R.string.iptv_all, all.size); "★" -> "★ " + stringResource(R.string.iptv_favs); else -> g },
                                    maxLines = 1,
                                )
                            })
                        }
                    }
                    if (shown.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(if (source.isCustom && all.isEmpty()) R.string.iptv_mine_empty else R.string.iptv_no_channels), modifier = Modifier.padding(24.dp))
                    }
                    else LazyColumn(Modifier.fillMaxSize()) {
                        items(shown.size, key = { shown[it].url + "#" + it }) { i ->
                            val c = shown[i]
                            val isSel = c.url in selected
                            var menu by remember { mutableStateOf(false) }
                            Row(
                                Modifier.fillMaxWidth()
                                    .background(if (isSel) Neon.Violet.copy(alpha = 0.2f) else androidx.compose.ui.graphics.Color.Transparent)
                                    .combinedClickable(
                                        onClick = { if (selecting) selected = if (isSel) selected - c.url else selected + c.url else play(i) },
                                        onLongClick = { selected = if (isSel) selected - c.url else selected + c.url },
                                    ).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (selecting) { androidx.compose.material3.Checkbox(checked = isSel, onCheckedChange = null); Spacer(Modifier.width(4.dp)) }
                                Logo(c.logo)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                    NowOnAir(c.url, epgTick, c.group)
                                }
                                if (!selecting) {
                                    val fav = c.url in favs
                                    IconButton(onClick = { Iptv.toggleFavourite(ctx, c.url); favs = Iptv.favourites(ctx) }) {
                                        Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, null, tint = if (fav) Neon.Pink else MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Box {
                                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                            DropdownMenuItem(text = { Text(stringResource(R.string.rec_now)) }, leadingIcon = { Icon(Icons.Filled.FiberManualRecord, null, tint = Neon.Pink) },
                                                onClick = { menu = false; recordNow(c) })
                                            DropdownMenuItem(text = { Text(stringResource(R.string.rec_schedule)) }, leadingIcon = { Icon(Icons.Filled.Schedule, null) },
                                                onClick = { menu = false; schedule = c })
                                            DropdownMenuItem(text = { Text(stringResource(R.string.iptv_add_to_short)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) },
                                                onClick = { menu = false; addTo = listOf(c) })
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                                onClick = { menu = false; confirmDel = setOf(c.url) },
                                            )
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

    addTo?.let { list -> AddToListDialog(list, exclude = source.id) { addTo = null; selected = emptySet() } }
    exportSel?.let { list ->
        ExportFlow(source.name, load = { list to epgUrls }, onDone = { exportSel = null; selected = emptySet() })
    }
    if (exportAll) ExportFlow(source.name, load = { all to epgUrls }, onDone = { exportAll = false })
    schedule?.let { c -> ScheduleDialog(c) { schedule = null } }
    confirmDel?.let { urls ->
        AlertDialog(
            onDismissRequest = { confirmDel = null },
            title = { Text(stringResource(R.string.iptv_delete_channels, urls.size)) },
            text = { if (!source.isLocal) Text(stringResource(R.string.iptv_delete_hint)) },
            confirmButton = {
                TextButton(onClick = {
                    Iptv.removeChannels(ctx, source, urls)
                    channels = all.filter { it.url !in urls }
                    hiddenN = Iptv.hiddenCount(ctx, source.id)
                    selected = emptySet(); confirmDel = null
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDel = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** "Now: …" with a small progress bar, or the group name when there is no guide. */
@Composable
private fun NowOnAir(url: String, tick: Int, group: String) {
    val (now, next) = remember(url, tick) { com.sdm.plus.player.Epg.nowNext(url) }
    val hm = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
    if (now == null && next == null) {
        if (group.isNotBlank()) Text(group, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    now?.let { p ->
        Text("▶ " + p.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = Neon.Cyan)
        val f = ((System.currentTimeMillis() - p.start).toFloat() / (p.stop - p.start)).coerceIn(0f, 1f)
        Box(Modifier.padding(vertical = 2.dp).fillMaxWidth(0.7f).height(3.dp).clip(RoundedCornerShape(2.dp)).background(Neon.Panel2)) {
            Box(Modifier.fillMaxWidth(f).height(3.dp).background(Neon.brush))
        }
    }
    next?.let { p ->
        Text("⏭ ${hm.format(java.util.Date(p.start))}  ${p.title}", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Record a channel later: day, start time and how long. */
@Composable
private fun ScheduleDialog(c: Iptv.Channel, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val cal = remember { java.util.Calendar.getInstance() }
    // Suggest the next program of the guide, if there is one.
    val next = remember { com.sdm.plus.player.Epg.nowNext(c.url).second }
    val startAt = next?.start ?: (System.currentTimeMillis() + 10 * 60_000L)
    val startCal = remember { java.util.Calendar.getInstance().apply { timeInMillis = startAt } }
    val time = androidx.compose.material3.rememberTimePickerState(startCal.get(java.util.Calendar.HOUR_OF_DAY), startCal.get(java.util.Calendar.MINUTE), true)
    var tomorrow by remember { mutableStateOf(startCal.get(java.util.Calendar.DAY_OF_YEAR) != cal.get(java.util.Calendar.DAY_OF_YEAR)) }
    var minutes by remember { mutableStateOf(next?.let { ((it.stop - it.start) / 60_000L).toString() } ?: "60") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.rec_schedule) + " • " + c.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                next?.let { Text(stringResource(R.string.rec_next_prog, it.title), style = MaterialTheme.typography.bodySmall, color = Neon.Cyan) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !tomorrow, onClick = { tomorrow = false }, label = { Text(stringResource(R.string.rec_today)) })
                    FilterChip(selected = tomorrow, onClick = { tomorrow = true }, label = { Text(stringResource(R.string.rec_tomorrow)) })
                }
                androidx.compose.material3.TimeInput(time)
                OutlinedTextField(
                    minutes, { minutes = it.filter(Char::isDigit).take(4) }, singleLine = true,
                    label = { Text(stringResource(R.string.rec_minutes)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!com.sdm.plus.service.Scheduler.canExact(ctx)) TextButton(onClick = {
                    com.sdm.plus.service.Scheduler.exactSettingsIntent(ctx)?.let { runCatching { ctx.startActivity(it) } }
                }) { Text(stringResource(R.string.rec_exact_hint)) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val at = java.util.Calendar.getInstance().apply {
                    if (tomorrow) add(java.util.Calendar.DAY_OF_YEAR, 1)
                    set(java.util.Calendar.HOUR_OF_DAY, time.hour); set(java.util.Calendar.MINUTE, time.minute)
                    set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
                }.timeInMillis
                val min = minutes.toIntOrNull() ?: 0
                when {
                    min <= 0 -> error = ctx.getString(R.string.rec_bad_minutes)
                    at + min * 60_000L <= System.currentTimeMillis() -> error = ctx.getString(R.string.rec_in_past)
                    else -> {
                        com.sdm.plus.service.RecordSchedule.add(ctx, c.url, c.name, at, min, c.ua, c.referer)
                        Toast.makeText(ctx, R.string.rec_scheduled, Toast.LENGTH_SHORT).show()
                        onDone()
                    }
                }
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Recordings running now and set for later; finished ones are in Download/SDM/Recordings (and in Videos). */
@Composable
private fun RecordingsView(onBack: () -> Unit) {
    val ctx = LocalContext.current
    @Suppress("UNUSED_VARIABLE") val v = com.sdm.plus.service.RecordService.version.intValue
    val active = com.sdm.plus.service.RecordService.active.values.toList()
    var planned by remember { mutableStateOf(com.sdm.plus.service.RecordSchedule.list(ctx)) }
    val fmt = remember { java.text.SimpleDateFormat("EEE d/M  HH:mm", java.util.Locale.getDefault()) }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                title = { Text(stringResource(R.string.rec_list)) },
            )
        },
    ) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad).padding(horizontal = 12.dp)) {
            item { Text(stringResource(R.string.rec_now_running), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan, modifier = Modifier.padding(vertical = 8.dp)) }
            if (active.isEmpty()) item { Text(stringResource(R.string.rec_none), style = MaterialTheme.typography.bodySmall) }
            items(active, key = { "a" + it.id }) { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.FiberManualRecord, null, tint = androidx.compose.ui.graphics.Color.Red)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            com.sdm.plus.service.RecordService.fmtTime(System.currentTimeMillis() - r.started) + " • " + com.sdm.plus.service.RecordService.fmt(r.bytes) +
                                (if (r.endsAt > 0) " • ⏱ " + fmt.format(java.util.Date(r.endsAt)) else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { com.sdm.plus.service.RecordService.stopUrl(ctx, r.url) }) { Text(stringResource(R.string.rec_stop)) }
                }
            }
            item { Text(stringResource(R.string.rec_planned), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) }
            if (planned.isEmpty()) item { Text(stringResource(R.string.rec_none), style = MaterialTheme.typography.bodySmall) }
            items(planned, key = { "p" + it.id }) { p ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Schedule, null, tint = Neon.Cyan)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmt.format(java.util.Date(p.at)) + " • " + stringResource(R.string.rec_min_n, p.minutes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { com.sdm.plus.service.RecordSchedule.remove(ctx, p.id); planned = com.sdm.plus.service.RecordSchedule.list(ctx) }) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item {
                Text(stringResource(R.string.rec_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
            }
        }
    }
}

@Composable
private fun Logo(url: String?) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, url) {
        value = url?.let { withContext(Dispatchers.IO) { Streams.logo(it)?.asImageBitmap() } }
    }
    Box(Modifier.size(52.dp, 40.dp).clip(RoundedCornerShape(8.dp)).background(Neon.Panel2), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(3.dp))
        else Icon(Icons.Filled.Tv, null, tint = Neon.Cyan)
    }
}
