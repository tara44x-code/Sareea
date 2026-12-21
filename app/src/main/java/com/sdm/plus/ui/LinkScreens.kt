@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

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

/** Your IPTV lists (M3U link, Xtream Codes account, or a file) and their channels. */
@Composable
fun IptvScreen(openId: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf(Iptv.sources(ctx)) }
    var open by remember { mutableStateOf(sources.firstOrNull { it.id == openId }) }
    var adding by remember { mutableStateOf(false) }

    BackHandler { if (open != null) open = null else onBack() }

    val current = open
    if (current != null) {
        ChannelsView(current, onBack = { open = null })
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                title = { Text(stringResource(R.string.iptv_title)) },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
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
                Row(
                    Modifier.fillMaxWidth().combinedClickable(onClick = { open = s }, onLongClick = { menu = true }).padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.LiveTv, null, tint = Neon.Cyan)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (s.url == "file:local") stringResource(R.string.iptv_from_file) else Uri.parse(s.url).host ?: s.url,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            if (s.url != "file:local") DropdownMenuItem(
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
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                                leadingIcon = { Icon(Icons.Filled.Delete, null, tint = MaterialTheme.colorScheme.error) },
                                onClick = { menu = false; Iptv.remove(ctx, s.id); sources = Iptv.sources(ctx) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (adding) AddIptvDialog(onDismiss = { adding = false }) { s -> adding = false; sources = Iptv.sources(ctx); open = s }
}

private enum class IptvKind(val label: Int) { M3U(R.string.iptv_m3u), XTREAM(R.string.iptv_xtream), FILE(R.string.iptv_file) }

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
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    /** Adds the list and checks it really is one (else removes it again). */
    fun addChecked(make: () -> Iptv.Source) {
        busy = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching {
                    val s = make()
                    runCatching { Iptv.channels(ctx, s, forceRefresh = s.url != "file:local").also { if (it.isEmpty()) error("empty") } }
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
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IptvKind.entries.forEach { k -> FilterChip(selected = kind == k, onClick = { kind = k; error = null }, label = { Text(stringResource(k.label)) }) }
                }
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_name)) }, modifier = Modifier.fillMaxWidth())
                when (kind) {
                    IptvKind.M3U -> {
                        OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.iptv_url)) }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        OutlinedTextField(ua, { ua = it }, singleLine = true, label = { Text("User-Agent " + stringResource(R.string.optional)) }, modifier = Modifier.fillMaxWidth())
                    }
                    IptvKind.XTREAM -> {
                        OutlinedTextField(server, { server = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_server)) }, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                        OutlinedTextField(user, { user = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_user)) }, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(pass, { pass = it }, singleLine = true, label = { Text(stringResource(R.string.iptv_pass)) }, modifier = Modifier.fillMaxWidth(),
                            visualTransformation = PasswordVisualTransformation())
                    }
                    IptvKind.FILE -> Text(stringResource(R.string.iptv_file_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            if (busy) CircularProgressIndicator(Modifier.size(28.dp).padding(4.dp))
            else TextButton(onClick = {
                when (kind) {
                    IptvKind.M3U -> if (url.isNotBlank()) addChecked { Iptv.add(ctx, name, url.trim(), ua) }
                    IptvKind.XTREAM -> if (server.isNotBlank() && user.isNotBlank()) addChecked {
                        Iptv.add(ctx, name.ifBlank { Uri.parse(Iptv.xtreamUrl(server, user, pass)).host ?: "Xtream" }, Iptv.xtreamUrl(server, user, pass))
                    }
                    IptvKind.FILE -> pickFile.launch(arrayOf("*/*"))
                }
            }) { Text(stringResource(if (kind == IptvKind.FILE) R.string.iptv_pick else R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ChannelsView(source: Iptv.Source, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var channels by remember { mutableStateOf<List<Iptv.Channel>?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var group by remember { mutableStateOf<String?>(null) } // null = all, "★" = favourites
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var favs by remember { mutableStateOf(Iptv.favourites(ctx)) }

    LaunchedEffect(source.id, reload) {
        failed = null
        if (reload > 0) channels = null
        withContext(Dispatchers.IO) { runCatching { Iptv.channels(ctx, source, forceRefresh = reload > 0 && source.url != "file:local") } }
            .onSuccess { channels = it }.onFailure { failed = it.message ?: it.javaClass.simpleName }
    }

    val all = channels.orEmpty()
    val groups = remember(all) { all.map { it.group }.filter { it.isNotBlank() }.distinct() }
    val q = query.trim().lowercase()
    val shown = remember(all, group, q, favs) {
        all.filter { c ->
            (group == null || (group == "★" && c.url in favs) || c.group == group) && (q.isEmpty() || q in c.name.lowercase())
        }
    }

    fun play(i: Int) {
        // The shown list is the playlist: next / previous channel.
        shown.forEach { c -> if (c.ua != null || c.referer != null) Streams.setHeaders(c.url, c.ua, c.referer) }
        val mime = { u: String -> if (Uri.parse(u).path.orEmpty().lowercase().endsWith(".m3u8")) androidx.media3.common.MimeTypes.APPLICATION_M3U8 else null }
        PlayerActivity.openList(ctx, shown.map { PlayItem(it.url, it.name, emptyList(), mime(it.url)) }, i)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                title = {
                    if (searching) OutlinedTextField(query, { query = it }, singleLine = true, placeholder = { Text(stringResource(R.string.iptv_search)) }, modifier = Modifier.fillMaxWidth())
                    else Text(source.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                },
                actions = {
                    IconButton(onClick = { searching = !searching; if (!searching) query = "" }) { Icon(Icons.Filled.Search, null) }
                    if (source.url != "file:local") IconButton(onClick = { reload++ }) { Icon(Icons.Filled.Refresh, stringResource(R.string.iptv_refresh)) }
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
                    if (shown.isEmpty()) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.iptv_no_channels)) }
                    else LazyColumn(Modifier.fillMaxSize()) {
                        items(shown.size, key = { shown[it].url + it }) { i ->
                            val c = shown[i]
                            Row(
                                Modifier.fillMaxWidth().combinedClickable(onClick = { play(i) }).padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Logo(c.logo)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(c.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                                    if (c.group.isNotBlank()) Text(c.group, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val fav = c.url in favs
                                IconButton(onClick = { Iptv.toggleFavourite(ctx, c.url); favs = Iptv.favourites(ctx) }) {
                                    Icon(if (fav) Icons.Filled.Star else Icons.Filled.StarBorder, null, tint = if (fav) Neon.Pink else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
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
