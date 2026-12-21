@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.text.ExperimentalTextApi::class)

package com.sdm.plus.ui

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import android.text.format.Formatter
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.graphics.Color
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.core.content.FileProvider
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sdm.plus.R
import com.sdm.plus.data.Settings
import com.sdm.plus.engine.DownloadEngine
import com.sdm.plus.engine.FileUtils
import com.sdm.plus.engine.MediaSupport
import com.sdm.plus.model.DownloadItem
import com.sdm.plus.model.Kind
import com.sdm.plus.model.Notes
import com.sdm.plus.model.Status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private enum class Screen { MAIN, BROWSER, SDM_BROWSER, SETTINGS, MUSIC, VIDEO, IPTV }

private const val GITHUB_URL = "https://github.com/tara44x-code"

/** Things handed to the app from outside (share, browser "open with", .torrent files, clipboard). */
class Incoming {
    val text = mutableStateOf<String?>(null)
    val torrent = mutableStateOf<ByteArray?>(null)
    val clipboardUrl = mutableStateOf<String?>(null)
    // From the widget / notification / quick tile
    val openBrowser = mutableStateOf(false)
    val openMusic = mutableStateOf(false)
    val download = mutableStateOf<String?>(null)
}

@Composable
fun AppRoot(engine: DownloadEngine, settings: Settings, incoming: Incoming) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val flow = remember { AddFlow(engine, context, scope, snackbar) }
    var screen by rememberSaveable { mutableStateOf(Screen.MAIN) }
    var browserUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var addText by remember { mutableStateOf<String?>(null) }
    var playLink by remember { mutableStateOf<String?>(null) }
    var iptvOpen by remember { mutableStateOf<String?>(null) }

    // Shared link / "open with SDM+" → add dialog, pre-filled.
    val text = incoming.text.value
    LaunchedEffect(text) {
        if (text != null) {
            screen = Screen.MAIN
            addText = text
            incoming.text.value = null
        }
    }
    // Music widget: open the music.
    val wantMusic = incoming.openMusic.value
    LaunchedEffect(wantMusic) {
        if (wantMusic) { screen = Screen.MUSIC; incoming.openMusic.value = false }
    }
    // Widget "Browser" button.
    val wantBrowser = incoming.openBrowser.value
    LaunchedEffect(wantBrowser) {
        if (wantBrowser) {
            browserUrl = null
            screen = if (settings.sdmDefault) Screen.SDM_BROWSER else Screen.BROWSER
            incoming.openBrowser.value = false
        }
    }
    // Copied video/torrent link from the widget → straight to the quality / file picker.
    val quick = incoming.download.value
    LaunchedEffect(quick) {
        if (quick != null) {
            screen = Screen.MAIN
            flow.submit(listOf(quick))
            incoming.download.value = null
        }
    }
    // .torrent file opened from the phone → file picker.
    val torrent = incoming.torrent.value
    LaunchedEffect(torrent) {
        if (torrent != null) {
            screen = Screen.MAIN
            flow.openTorrentFile(torrent)
            incoming.torrent.value = null
        }
    }

    when (screen) {
        Screen.MUSIC -> MusicScreen(onBack = { screen = Screen.MAIN })
        Screen.VIDEO -> VideoScreen(
            onBack = { screen = Screen.MAIN },
            onPlayLink = { playLink = "" },
            onOpenIptv = { iptvOpen = null; screen = Screen.IPTV },
        )
        Screen.IPTV -> IptvScreen(iptvOpen, onBack = { screen = Screen.VIDEO })
        Screen.SETTINGS -> {
            BackHandler { screen = Screen.MAIN }
            SettingsScreen(settings, onOpenInSdm = { url -> browserUrl = url; screen = Screen.SDM_BROWSER }) { screen = Screen.MAIN }
        }
        Screen.BROWSER -> BrowserScreen(
            engine, settings, flow, browserUrl,
            onOpenInSdm = { url -> browserUrl = url; screen = Screen.SDM_BROWSER },
        ) { screen = Screen.MAIN }
        Screen.SDM_BROWSER -> SdmBrowserScreen(
            engine, settings, flow, browserUrl ?: settings.homePage,
            onBack = { screen = Screen.MAIN },
            onUseWebView = { url -> browserUrl = url; screen = Screen.BROWSER },
        )
        Screen.MAIN -> MainScreen(
            engine = engine,
            snackbar = snackbar,
            clipboardUrl = incoming.clipboardUrl,
            flow = flow,
            onAdd = { addText = "" },
            onOpenBrowser = {
                browserUrl = null
                screen = if (settings.sdmDefault) Screen.SDM_BROWSER else Screen.BROWSER
            },
            onOpenSettings = { screen = Screen.SETTINGS },
            onOpenMusic = { screen = Screen.MUSIC },
            onOpenVideos = { screen = Screen.VIDEO },
        )
    }

    addText?.let { initial ->
        AddDialog(
            initial = initial,
            onDismiss = { addText = null },
            onPlay = { url -> addText = null; playLink = url },
            onAdd = { urls ->
                addText = null
                flow.submit(urls)
            },
        )
    }
    playLink?.let { initial ->
        PlayLinkDialog(initial, onDismiss = { playLink = null }) { s -> iptvOpen = s.id; screen = Screen.IPTV }
    }
    PrepDialogs(flow, engine)
    UpdateHost()
    com.sdm.plus.extra.CrashReportDialog()
}

// ============================================================== main list

@Composable
private fun MainScreen(
    engine: DownloadEngine,
    snackbar: SnackbarHostState,
    clipboardUrl: MutableState<String?>,
    flow: AddFlow,
    onAdd: () -> Unit,
    onOpenBrowser: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMusic: () -> Unit,
    onOpenVideos: () -> Unit,
) {
    val context = LocalContext.current
    val all by engine.items.collectAsStateWithLifecycle()
    val requestDelete = rememberDeleteRequester(engine)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var scheduleAll by remember { mutableStateOf(false) }
    // Long-press a download to select several, then delete them together.
    val selected = remember { mutableStateListOf<String>() }
    var confirmMany by remember { mutableStateOf(false) }
    val deletedManyMsg = stringResource(R.string.deleted_from_phone)
    // Forget selections of downloads that are gone.
    LaunchedEffect(all) { selected.retainAll(all.map { it.id }.toSet()) }
    BackHandler(enabled = selected.isNotEmpty()) { selected.clear() }
    if (confirmMany) {
        val chosen = all.filter { it.id in selected }
        val hasFiles = chosen.any { it.status == Status.COMPLETED && (it.fileUris.isNotEmpty() || it.finalUri != null) }
        AlertDialog(
            onDismissRequest = { confirmMany = false },
            title = { Text(stringResource(R.string.delete_n_title, chosen.size)) },
            text = {
                if (hasFiles) Text(
                    stringResource(R.string.delete_choice_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Row {
                    TextButton(onClick = {
                        confirmMany = false
                        engine.removeMany(chosen.map { it.id }, false)
                        selected.clear()
                    }) { Text(stringResource(if (hasFiles) R.string.delete_list_only else R.string.delete)) }
                    if (hasFiles) TextButton(onClick = {
                        confirmMany = false
                        val refused = engine.removeMany(chosen.map { it.id }, true)
                        selected.clear()
                        if (refused.isEmpty()) Toast.makeText(context, deletedManyMsg, Toast.LENGTH_SHORT).show()
                        else requestDelete(refused)
                    }) { Text(stringResource(R.string.delete_forever), color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(onClick = { confirmMany = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    val scheduledMsg = stringResource(R.string.scheduled_ok)
    val nothingMsg = stringResource(R.string.schedule_nothing)
    if (scheduleAll) {
        ScheduleDialog(onDismiss = { scheduleAll = false }) { at ->
            scheduleAll = false
            val ids = all.filter { it.status != Status.COMPLETED }.map { it.id }
            if (ids.isEmpty()) Toast.makeText(context, nothingMsg, Toast.LENGTH_SHORT).show()
            else {
                engine.scheduleAt(ids, at)
                Toast.makeText(context, scheduledMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }
    val clipMsg = stringResource(R.string.clipboard_found)
    val clipAction = stringResource(R.string.download)
    val exportEmpty = stringResource(R.string.export_empty)
    val exportTitle = stringResource(R.string.export_links)

    // Link found in the clipboard → offer to download it.
    val clip = clipboardUrl.value
    LaunchedEffect(clip) {
        if (clip != null) {
            val res = snackbar.showSnackbar(clipMsg, clipAction, withDismissAction = true, duration = SnackbarDuration.Long)
            if (res == SnackbarResult.ActionPerformed) flow.submit(listOf(clip))
            if (clipboardUrl.value == clip) clipboardUrl.value = null
        }
    }

    Scaffold(
        topBar = {
            if (selected.isNotEmpty()) TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { selected.clear() }) { Icon(Icons.Filled.Close, stringResource(R.string.cancel)) }
                },
                title = { Text(stringResource(R.string.selected_n, selected.size)) },
                actions = {
                    IconButton(onClick = {
                        val visible = when (tab) {
                            1 -> all.filter { it.status != Status.COMPLETED }
                            2 -> all.filter { it.status == Status.COMPLETED }
                            else -> all
                        }.map { it.id }
                        if (selected.containsAll(visible)) selected.clear()
                        else { selected.clear(); selected.addAll(visible) }
                    }) { Icon(Icons.Filled.SelectAll, stringResource(R.string.select_all)) }
                    IconButton(onClick = { confirmMany = true }) {
                        Icon(Icons.Filled.Delete, stringResource(R.string.delete), tint = MaterialTheme.colorScheme.error)
                    }
                },
            ) else TopAppBar(
                title = { AnimatedLogo(Modifier.height(46.dp).width(86.dp)) },
                actions = {
                    IconButton(onClick = onOpenVideos) {
                        Icon(Icons.Filled.VideoLibrary, contentDescription = stringResource(R.string.v_title))
                    }
                    IconButton(onClick = onOpenMusic) {
                        Icon(Icons.Filled.LibraryMusic, contentDescription = stringResource(R.string.m_title))
                    }
                    IconButton(onClick = onOpenBrowser) {
                        Icon(Icons.Filled.Public, contentDescription = stringResource(R.string.browser))
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.resume_all)) },
                                leadingIcon = { Icon(Icons.Filled.PlayCircle, null) },
                                onClick = { menu = false; engine.resumeAll() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.pause_all)) },
                                leadingIcon = { Icon(Icons.Filled.PauseCircle, null) },
                                onClick = { menu = false; engine.pauseAll() },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.schedule_all)) },
                                leadingIcon = { Icon(Icons.Filled.Schedule, null) },
                                onClick = { menu = false; scheduleAll = true },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.clear_completed)) },
                                leadingIcon = { Icon(Icons.Filled.DeleteSweep, null) },
                                onClick = { menu = false; engine.clearCompleted() },
                            )
                            DropdownMenuItem(
                                text = { Text(exportTitle) },
                                leadingIcon = { Icon(Icons.Filled.IosShare, null) },
                                onClick = {
                                    menu = false
                                    val links = all.sortedBy { it.createdAt }.joinToString("\n") { it.url }
                                    if (links.isBlank()) {
                                        Toast.makeText(context, exportEmpty, Toast.LENGTH_SHORT).show()
                                    } else {
                                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, links)
                                        context.startActivity(Intent.createChooser(send, exportTitle))
                                    }
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.settings)) },
                                leadingIcon = { Icon(Icons.Filled.Settings, null) },
                                onClick = { menu = false; onOpenSettings() },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            NeonButton(stringResource(R.string.add_download), Icons.Filled.Add, onAdd)
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            val active = all.count { it.status != Status.COMPLETED }
            val done = all.size - active
            val tabs = listOf(
                stringResource(R.string.tab_all) + " (${all.size})",
                stringResource(R.string.tab_active) + " ($active)",
                stringResource(R.string.tab_done) + " ($done)",
            )
            TabRow(selectedTabIndex = tab) {
                tabs.forEachIndexed { i, label ->
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(label, maxLines = 1) })
                }
            }
            val totalSpeed = all.filter { it.status == Status.DOWNLOADING }.sumOf { it.speedBps }
            if (totalSpeed > 0) {
                Text(
                    "⬇ " + Formatter.formatShortFileSize(context, totalSpeed) + "/s",
                    style = MaterialTheme.typography.labelLarge,
                    color = Neon.Cyan,
                    modifier = Modifier.padding(start = 16.dp, top = 8.dp),
                )
            }
            val shown = when (tab) {
                1 -> all.filter { it.status != Status.COMPLETED }
                2 -> all.filter { it.status == Status.COMPLETED }
                else -> all
            }.sortedByDescending { it.createdAt }

            if (shown.isEmpty()) {
                EmptyState(onOpenBrowser)
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(shown, key = { it.id }) { d ->
                        DownloadCard(
                            d, engine, requestDelete,
                            selecting = selected.isNotEmpty(),
                            isSelected = d.id in selected,
                            onSelect = { if (d.id in selected) selected.remove(d.id) else selected.add(d.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(onOpenBrowser: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Filled.CloudDownload, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.empty_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = onOpenBrowser) {
            Icon(Icons.Filled.Public, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.browser))
        }
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun DownloadCard(
    item: DownloadItem, engine: DownloadEngine, requestDelete: (List<Uri>) -> Unit,
    selecting: Boolean = false, isSelected: Boolean = false, onSelect: () -> Unit = {},
) {
    val context = LocalContext.current
    var confirm by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var newLink by remember { mutableStateOf<String?>(null) }
    var scheduling by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val scheduledMsg = stringResource(R.string.scheduled_ok)
    if (scheduling) {
        ScheduleDialog(onDismiss = { scheduling = false }) { at ->
            scheduling = false
            engine.scheduleAt(listOf(item.id), at)
            Toast.makeText(context, scheduledMsg, Toast.LENGTH_SHORT).show()
        }
    }
    val torrentSaved = stringResource(R.string.torrent_files_saved)
    val noVideoMsg = stringResource(R.string.no_video_yet)
    val copiedMsg = stringResource(R.string.link_copied)
    val deletedMsg = stringResource(R.string.deleted_from_phone)

    val active = item.status == Status.DOWNLOADING
    val open = {
        if (item.status == Status.COMPLETED) {
                if (item.finalUri != null && com.sdm.plus.App.instance.settings.builtInPlayer && PlayerActivity.canPlay(item.fileName, item.category))
                    openInPlayer(context, engine, item)
                else if (item.finalUri != null) FileUtils.open(context, item)
                else Toast.makeText(context, torrentSaved, Toast.LENGTH_LONG).show()
            }
    }
    Card(
        border = when {
            isSelected -> BorderStroke(2.dp, Neon.brush)
            else -> BorderStroke(if (active) 1.5.dp else 1.dp, if (active) Neon.brush else SolidColor(MaterialTheme.colorScheme.outlineVariant))
        },
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = { if (selecting) onSelect() else open() },
                onLongClick = onSelect,
            ),
    ) {
        Row(
            Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) {
                Icon(
                    if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked, null, Modifier.size(36.dp),
                    tint = if (isSelected) Neon.Cyan else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else Icon(
                itemIcon(item), null, Modifier.size(36.dp),
                tint = when (item.kind) { Kind.TORRENT -> Neon.Magenta; Kind.MEDIA -> Neon.Pink; Kind.HTTP -> Neon.Cyan },
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.fileName, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(6.dp))
                if (item.status != Status.COMPLETED && item.status != Status.QUEUED) {
                    if (item.totalBytes > 0 && item.note == null) {
                        NeonProgress(item.progress)
                    } else if (item.status == Status.DOWNLOADING || item.status == Status.CONNECTING || item.status == Status.SAVING) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = Neon.Cyan,
                            trackColor = Neon.Panel2,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    statusLine(item),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.status == Status.FAILED) MaterialTheme.colorScheme.error
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when (item.status) {
                Status.QUEUED, Status.CONNECTING, Status.DOWNLOADING ->
                    IconButton(onClick = { engine.pause(item.id) }) {
                        Icon(Icons.Filled.Pause, stringResource(R.string.pause))
                    }
                Status.PAUSED ->
                    IconButton(onClick = { engine.resume(item.id) }) {
                        Icon(Icons.Filled.PlayArrow, stringResource(R.string.resume))
                    }
                Status.FAILED ->
                    IconButton(onClick = { engine.resume(item.id) }) {
                        Icon(Icons.Filled.Refresh, stringResource(R.string.retry))
                    }
                else -> {}
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (item.kind == Kind.TORRENT && item.status != Status.COMPLETED) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.play_now)) },
                            leadingIcon = { Icon(Icons.Filled.OndemandVideo, null) },
                            onClick = {
                                menu = false
                                val f = engine.playableFile(item.id)
                                if (f == null) {
                                    Toast.makeText(context, noVideoMsg, Toast.LENGTH_SHORT).show()
                                } else {
                                    if (!item.sequential) engine.setSequential(item.id, true)
                                    if (com.sdm.plus.App.instance.settings.builtInPlayer) {
                                        PlayerActivity.open(context, Uri.fromFile(f), f.name, growing = true)
                                    } else runCatching {
                                        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", f)
                                        val i = Intent(Intent.ACTION_VIEW)
                                            .setDataAndType(uri, FileUtils.mimeOf(f.name))
                                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        context.startActivity(i)
                                    }.onFailure { Toast.makeText(context, R.string.no_app_to_open, Toast.LENGTH_SHORT).show() }
                                }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.sequential)) },
                            leadingIcon = { Icon(Icons.Filled.FormatListNumbered, null) },
                            trailingIcon = { Checkbox(checked = item.sequential, onCheckedChange = null) },
                            onClick = { menu = false; engine.setSequential(item.id, !item.sequential) },
                        )
                    }
                    if (item.kind != Kind.TORRENT && (item.status == Status.PAUSED || item.status == Status.FAILED)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.change_link)) },
                            leadingIcon = { Icon(Icons.Filled.Edit, null) },
                            onClick = { menu = false; newLink = item.url },
                        )
                    }
                    if (item.status == Status.COMPLETED && item.finalUri != null && PlayerActivity.canPlay(item.fileName, item.category)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.play_in_sdm)) },
                            leadingIcon = { Icon(Icons.Filled.OndemandVideo, null) },
                            onClick = { menu = false; openInPlayer(context, engine, item) },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.open_with)) },
                            leadingIcon = { Icon(Icons.Filled.IosShare, null) },
                            onClick = { menu = false; FileUtils.open(context, item) },
                        )
                    }
                    if (item.status != Status.COMPLETED && item.status != Status.SAVING) {
                        if (item.scheduledAt > 0) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.schedule_cancel)) },
                                leadingIcon = { Icon(Icons.Filled.Schedule, null) },
                                onClick = { menu = false; engine.cancelSchedule(item.id) },
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.schedule)) },
                                leadingIcon = { Icon(Icons.Filled.Schedule, null) },
                                onClick = { menu = false; scheduling = true },
                            )
                        }
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.copy_link)) },
                        leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                        onClick = {
                            menu = false
                            clipboard.setText(AnnotatedString(item.url))
                            Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delete)) },
                        leadingIcon = { Icon(Icons.Filled.Delete, null) },
                        onClick = { menu = false; confirm = true },
                    )
                }
            }
        }
    }

    newLink?.let { current ->
        var text by remember(item.id) { mutableStateOf(current) }
        AlertDialog(
            onDismissRequest = { newLink = null },
            title = { Text(stringResource(R.string.change_link)) },
            text = {
                Column {
                    Text(
                        stringResource(R.string.change_link_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val url = FileUtils.extractUrls(text).firstOrNull()
                    if (url != null) {
                        engine.changeUrl(item.id, url)
                        engine.resume(item.id)
                    }
                    newLink = null
                }) { Text(stringResource(R.string.resume)) }
            },
            dismissButton = { TextButton(onClick = { newLink = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (confirm) {
        val hasFiles = item.status == Status.COMPLETED && (item.fileUris.isNotEmpty() || item.finalUri != null)
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.delete_title)) },
            text = {
                Column {
                    Text(item.fileName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (hasFiles) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.delete_choice_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                Row {
                    if (hasFiles) {
                        TextButton(onClick = {
                            engine.remove(item.id, false)
                            confirm = false
                        }) { Text(stringResource(R.string.delete_list_only)) }
                        TextButton(onClick = {
                            confirm = false
                            val refused = engine.remove(item.id, true)
                            if (refused.isEmpty()) Toast.makeText(context, deletedMsg, Toast.LENGTH_SHORT).show()
                            else requestDelete(refused)
                        }) { Text(stringResource(R.string.delete_forever), color = MaterialTheme.colorScheme.error) }
                    } else {
                        TextButton(onClick = {
                            engine.remove(item.id, false)
                            confirm = false
                        }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

/**
 * Android only lets an app delete files it saved itself. After a reinstall it refuses,
 * so we show the system "Allow SDM+ to delete?" prompt instead of failing silently.
 * Lives on the list screen, so it survives the card disappearing.
 */
@Composable
private fun rememberDeleteRequester(engine: DownloadEngine): (List<Uri>) -> Unit {
    val context = LocalContext.current
    val doneMsg = stringResource(R.string.deleted_from_phone)
    val failMsg = stringResource(R.string.delete_failed)
    var pending by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            // Android 10 only grants permission; delete again now that it is allowed.
            if (Build.VERSION.SDK_INT < 30) engine.deleteFiles(pending)
            Toast.makeText(context, doneMsg, Toast.LENGTH_SHORT).show()
        }
        pending = emptyList()
    }
    return { uris ->
        val sender = deleteSender(context, uris)
        if (sender != null) {
            pending = uris
            launcher.launch(IntentSenderRequest.Builder(sender).build())
        } else {
            Toast.makeText(context, failMsg, Toast.LENGTH_LONG).show()
        }
    }
}

private fun deleteSender(context: Context, uris: List<Uri>): IntentSender? = try {
    if (Build.VERSION.SDK_INT >= 30) {
        MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
    } else {
        try {
            context.contentResolver.delete(uris.first(), null, null)
            null
        } catch (e: RecoverableSecurityException) {
            e.userAction.actionIntent.intentSender
        }
    }
} catch (_: Exception) {
    null
}

@Composable
private fun statusLine(item: DownloadItem): String {
    val ctx = LocalContext.current
    fun size(b: Long) = Formatter.formatShortFileSize(ctx, b)
    val progress = if (item.totalBytes > 0) {
        "${size(item.downloadedBytes)} / ${size(item.totalBytes)} (${(item.progress * 100).toInt()}%)"
    } else size(item.downloadedBytes)
    val badge = when (item.kind) {
        Kind.TORRENT -> "Torrent • "
        Kind.MEDIA -> (item.formatLabel?.let { choiceLabel(it) } ?: "") +
            (if (item.playlist) " • " + stringResource(R.string.playlist) + (item.playlistPos?.let { " $it" } ?: "") else "") + " • "
        Kind.HTTP -> ""
    }

    val noteText = when (item.note) {
        Notes.WIFI -> stringResource(R.string.note_wifi)
        Notes.CHECKING -> stringResource(R.string.note_check)
        Notes.METADATA -> stringResource(R.string.note_meta)
        Notes.ENGINE -> stringResource(R.string.note_engine)
        else -> null
    }
    if (noteText != null && item.status != Status.COMPLETED && item.status != Status.FAILED) return badge + noteText
    if (item.scheduledAt > 0 && (item.status == Status.PAUSED || item.status == Status.FAILED)) {
        val t = android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(item.scheduledAt))
        val day = if (android.text.format.DateUtils.isToday(item.scheduledAt)) "" else " " + stringResource(R.string.tomorrow)
        return badge + "⏰ " + stringResource(R.string.starts_at, t + day) +
            (if (item.downloadedBytes > 0) " • $progress" else "")
    }

    return when (item.status) {
        Status.QUEUED -> badge + stringResource(R.string.status_queued)
        Status.CONNECTING -> badge + stringResource(R.string.status_connecting)
        Status.DOWNLOADING -> buildString {
            append(badge)
            append(progress)
            append(" • ").append(size(item.speedBps)).append("/s")
            if (item.etaSeconds >= 0) append(" • ").append(stringResource(R.string.eta_left, formatEta(item.etaSeconds)))
            if (item.kind == Kind.TORRENT) {
                append(" • ").append(stringResource(R.string.peers_count, item.peers, item.seeds))
            } else if (item.openConnections > 1) {
                append(" • ").append(stringResource(R.string.connections_count, item.openConnections))
            }
        }
        Status.PAUSED -> {
            val warn = if (item.kind == Kind.HTTP && !item.resumable && item.downloadedBytes > 0)
                " • " + stringResource(R.string.not_resumable) else ""
            badge + stringResource(R.string.status_paused) + " • " + progress + warn
        }
        Status.SAVING -> stringResource(R.string.status_saving)
        Status.COMPLETED -> badge + size(item.totalBytes) + " • " + categoryLabel(item.category)
        Status.FAILED -> stringResource(R.string.status_failed, item.error ?: "")
    }
}

private fun formatEta(sec: Long): String = when {
    sec >= 3600 -> "${sec / 3600}h ${(sec % 3600) / 60}m"
    sec >= 60 -> "${sec / 60}m ${sec % 60}s"
    else -> "${sec}s"
}

@Composable
private fun categoryLabel(category: String): String = stringResource(
    when (category) {
        "Video" -> R.string.cat_video
        "Music" -> R.string.cat_music
        "Documents" -> R.string.cat_docs
        "Compressed" -> R.string.cat_archives
        "Programs" -> R.string.cat_apps
        "Images" -> R.string.cat_images
        "Torrents" -> R.string.cat_torrent
        else -> R.string.cat_other
    }
)

@Suppress("DEPRECATION")
private fun itemIcon(item: DownloadItem): ImageVector = when {
    item.kind == Kind.TORRENT -> Icons.Filled.SwapVert
    else -> when (item.category) {
        "Video" -> Icons.Filled.Movie
        "Music" -> Icons.Filled.MusicNote
        "Documents" -> Icons.Filled.Description
        "Compressed" -> Icons.Filled.FolderZip
        "Programs" -> Icons.Filled.Android
        "Images" -> Icons.Filled.Image
        "Torrents" -> Icons.Filled.SwapVert
        else -> Icons.Filled.InsertDriveFile
    }
}

// ============================================================== settings

@Composable
private fun SettingsScreen(settings: Settings, onOpenInSdm: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var connections by remember { mutableIntStateOf(settings.connections) }
    var parallel by remember { mutableIntStateOf(settings.maxParallel) }
    var speed by remember { mutableStateOf(settings.speedLimitKBps.let { if (it == 0) "" else it.toString() }) }
    var sort by remember { mutableStateOf(settings.sortByType) }
    var clip by remember { mutableStateOf(settings.watchClipboard) }
    var wifi by remember { mutableStateOf(settings.wifiOnly) }
    var torrentWifi by remember { mutableStateOf(settings.torrentWifiOnly) }
    var home by remember { mutableStateOf(settings.homePage) }
    var autoResume by remember { mutableStateOf(settings.autoResume) }
    var trackers by remember { mutableStateOf(settings.extraTrackers) }
    var adBlock by remember { mutableStateOf(settings.adBlock) }
    var sdmDefault by remember { mutableStateOf(settings.sdmDefault) }
    var popupBlock by remember { mutableStateOf(settings.popupBlock) }
    var adCount by remember { mutableIntStateOf(com.sdm.plus.engine.AdBlocker.size + com.sdm.plus.engine.FilterEngine.ruleCount) }
    var adUpdating by remember { mutableStateOf(false) }
    val adUpdatedMsg = stringResource(R.string.adblock_updated)
    val adFailedMsg = stringResource(R.string.adblock_failed)
    var engineVersion by remember { mutableStateOf<String?>(null) }
    var updating by remember { mutableStateOf(false) }
    var autoEngine by remember { mutableStateOf(settings.autoUpdateEngine) }
    val updatedMsg = stringResource(R.string.engine_updated)
    val failedMsg = stringResource(R.string.engine_update_failed)

    LaunchedEffect(Unit) {
        engineVersion = withContext(Dispatchers.IO) { MediaSupport.version(context) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                    }
                },
            )
        },
    ) { p ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(p)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.set_connections, connections), style = MaterialTheme.typography.titleSmall)
            Slider(
                value = connections.toFloat(),
                onValueChange = { connections = it.roundToInt(); settings.connections = connections },
                valueRange = 1f..32f,
                steps = 30,
            )
            Text(
                stringResource(R.string.set_connections_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()

            Text(stringResource(R.string.set_parallel, parallel), style = MaterialTheme.typography.titleSmall)
            Slider(
                value = parallel.toFloat(),
                onValueChange = { parallel = it.roundToInt(); settings.maxParallel = parallel },
                valueRange = 1f..5f,
                steps = 3,
            )
            HorizontalDivider()

            OutlinedTextField(
                value = speed,
                onValueChange = { v ->
                    val digits = v.filter(Char::isDigit).take(7)
                    speed = digits
                    settings.speedLimitKBps = digits.toIntOrNull() ?: 0
                },
                label = { Text(stringResource(R.string.set_speed)) },
                placeholder = { Text(stringResource(R.string.unlimited)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            HorizontalDivider()

            SwitchRow(stringResource(R.string.set_wifi_only), wifi) { wifi = it; settings.wifiOnly = it }
            SwitchRow(stringResource(R.string.set_torrent_wifi), torrentWifi) { torrentWifi = it; settings.torrentWifiOnly = it }
            SwitchRow(stringResource(R.string.set_auto_resume), autoResume) { autoResume = it; settings.autoResume = it }
            SwitchRow(stringResource(R.string.set_trackers), trackers) { trackers = it; settings.extraTrackers = it }
            SwitchRow(stringResource(R.string.set_sort), sort) { sort = it; settings.sortByType = it }
            SwitchRow(stringResource(R.string.set_clipboard), clip) { clip = it; settings.watchClipboard = it }
            HorizontalDivider()

            Text(stringResource(R.string.browser_section), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan)
            SwitchRow(stringResource(R.string.sdm_default_engine), sdmDefault) { sdmDefault = it; settings.sdmDefault = it }
            Text(
                stringResource(R.string.sdm_engine_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            CaptureSubSetting(settings)
            // Add-ons of the SDM engine: each with its own switch (uBlock Origin first: the main ad blocker).
            com.sdm.plus.engine.GeckoEngine.ADDONS.forEach { AddonSection(it, onOpenInSdm) }
            var pull by remember { mutableStateOf(settings.pullRefresh) }
            SwitchRow(stringResource(R.string.set_pull_refresh), pull) { pull = it; settings.pullRefresh = it }
            HorizontalDivider()
            Text(
                stringResource(R.string.webview_blockers),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow(stringResource(R.string.set_adblock), adBlock) { adBlock = it; settings.adBlock = it }
            SwitchRow(stringResource(R.string.set_popup), popupBlock) { popupBlock = it; settings.popupBlock = it }
            if (adBlock) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.adblock_count, adCount) + "\n" + stringResource(R.string.adblock_lists),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !adUpdating,
                        onClick = {
                            adUpdating = true
                            scope.launch {
                                val r = withContext(Dispatchers.IO) { runCatching { com.sdm.plus.engine.AdBlocker.refreshAll(force = true) } }
                                adUpdating = false
                                r.onSuccess { n ->
                                    adCount = n
                                    Toast.makeText(context, String.format(adUpdatedMsg, n), Toast.LENGTH_SHORT).show()
                                }.onFailure { Toast.makeText(context, adFailedMsg, Toast.LENGTH_LONG).show() }
                            }
                        },
                    ) { Text(stringResource(R.string.adblock_update)) }
                }
            }
            OutlinedTextField(
                value = home,
                onValueChange = { home = it; if (it.startsWith("http")) settings.homePage = it.trim() },
                label = { Text(stringResource(R.string.set_home)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            HorizontalDivider()

            Text(stringResource(R.string.set_engine), style = MaterialTheme.typography.titleSmall)
            Text(
                "yt-dlp: " + (engineVersion ?: "—"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow(stringResource(R.string.set_engine_auto), autoEngine) { autoEngine = it; settings.autoUpdateEngine = it }
            Button(
                enabled = !updating,
                onClick = {
                    updating = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { MediaSupport.updateIfDue(context, settings, force = true) }
                        }
                        updating = false
                        result.onSuccess { v ->
                            engineVersion = v ?: engineVersion
                            Toast.makeText(context, String.format(updatedMsg, v ?: ""), Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            Toast.makeText(context, failedMsg, Toast.LENGTH_LONG).show()
                        }
                    }
                },
            ) { Text(stringResource(R.string.set_engine_update)) }
            HorizontalDivider()

            ExtraSettings(settings)
            HorizontalDivider()

            Text(
                stringResource(R.string.set_location, "Download/${FileUtils.ROOT_FOLDER}"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()

            // About
            val version = remember {
                runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
            }
            Column(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AnimatedLogo(Modifier.height(96.dp).width(176.dp))
                Text(
                    stringResource(R.string.about_version, version) +
                        (if (com.sdm.plus.engine.Updater.currentBuild > 0) " (${com.sdm.plus.engine.Updater.currentBuild})" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { UpdateCtl.manual++ }) { Text(stringResource(R.string.update_check)) }
                var autoUpd by remember { mutableStateOf(settings.autoUpdateCheck) }
                SwitchRow(stringResource(R.string.update_auto), autoUpd) { autoUpd = it; settings.autoUpdateCheck = it }
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.about_developer),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.developer_name),
                    style = MaterialTheme.typography.titleMedium.copy(brush = Neon.brush, fontWeight = FontWeight.Bold),
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }) {
                    Icon(Icons.Filled.Code, null, tint = Neon.Cyan)
                    Spacer(Modifier.width(8.dp))
                    Text("github.com/tara44x-code", color = Neon.Cyan)
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * One add-on of the SDM engine (real Firefox add-ons from Mozilla Add-ons):
 * install, switch on/off with its own switch, open its settings, remove.
 */
@Composable
private fun AddonSection(addon: com.sdm.plus.engine.GeckoEngine.Addon, onOpenInSdm: (String) -> Unit) {
    val context = LocalContext.current
    val G = com.sdm.plus.engine.GeckoEngine
    var state by remember { mutableStateOf<com.sdm.plus.engine.GeckoEngine.UboState?>(null) }
    var busy by remember { mutableStateOf(false) }
    val failMsg = stringResource(R.string.ubo_failed)
    val doneMsg = stringResource(R.string.addon_installed, addon.name)

    fun refresh() = G.addonState(context, addon) { state = it }
    LaunchedEffect(Unit) { refresh() }

    val hint = stringResource(
        when (addon.key) {
            "ubo" -> R.string.ubo_hint
            "darkreader" -> R.string.addon_hint_darkreader
            "sponsorblock" -> R.string.addon_hint_sponsorblock
            else -> R.string.addon_hint_videospeed
        }
    )
    Column(
        Modifier
            .fillMaxWidth()
            .border(1.dp, Neon.softBrush, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                when (addon.key) {
                    "ubo" -> Icons.Filled.Shield
                    "darkreader" -> Icons.Filled.DarkMode
                    "sponsorblock" -> Icons.Filled.FastForward
                    else -> Icons.Filled.Speed
                },
                null,
                tint = if (addon.key == "ubo") Color(0xFFE53935) else Neon.Cyan,
            )
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(addon.name, style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        state == null -> stringResource(R.string.ubo_checking)
                        state?.installed != true -> stringResource(R.string.ubo_not_installed)
                        else -> stringResource(R.string.ubo_installed_version, state?.version ?: "")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val st = state
            if (st != null && st.installed) {
                Switch(
                    enabled = !busy,
                    checked = st.enabled,
                    onCheckedChange = { on ->
                        busy = true
                        G.setAddonEnabled(context, addon, on) { busy = false; refresh() }
                    },
                )
            }
        }
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val st = state
        Row {
            if (st != null && !st.installed) {
                Button(enabled = !busy, onClick = {
                    busy = true
                    G.installAddon(context, addon) { ok, _ ->
                        busy = false
                        Toast.makeText(context, if (ok) doneMsg else failMsg, Toast.LENGTH_LONG).show()
                        refresh()
                    }
                }) { Text(if (busy) stringResource(R.string.ubo_installing) else stringResource(R.string.addon_install)) }
            }
            if (st != null && st.installed) {
                st.optionsUrl?.let { url ->
                    TextButton(onClick = { onOpenInSdm(url) }) { Text(stringResource(R.string.addon_settings)) }
                }
                TextButton(enabled = !busy, onClick = {
                    busy = true
                    G.uninstallAddon(context, addon) { busy = false; refresh() }
                }) { Text(stringResource(R.string.ubo_remove), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}

/** Player, quick add, fingerprint lock and backup. */
@Composable
private fun ExtraSettings(settings: Settings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var player by remember { mutableStateOf(settings.builtInPlayer) }
    var quick by remember { mutableStateOf(settings.quickNotif) }
    var lockApp by remember { mutableStateOf(settings.lockApp) }
    var lockLib by remember { mutableStateOf(settings.lockLibrary) }
    val noLockMsg = stringResource(R.string.lock_no_screen_lock)
    val lockTitle = stringResource(R.string.lock_confirm)
    val exportedMsg = stringResource(R.string.backup_saved)
    val importedMsg = stringResource(R.string.backup_restored)
    val badMsg = stringResource(R.string.backup_bad)

    /** Turning a lock on/off needs the fingerprint, so nobody else can switch it off. */
    fun toggleLock(on: Boolean, apply: (Boolean) -> Unit) {
        if (!com.sdm.plus.extra.AppLock.deviceSecure(context)) {
            Toast.makeText(context, noLockMsg, Toast.LENGTH_LONG).show()
            return
        }
        com.sdm.plus.extra.AppLock.authenticate(context, lockTitle, onOk = { apply(on) })
    }

    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { com.sdm.plus.data.Backup.export(context, it) }
                }.isSuccess
            }
            Toast.makeText(context, if (ok) exportedMsg else badMsg, Toast.LENGTH_SHORT).show()
        }
    }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)!!.use { com.sdm.plus.data.Backup.import(context, it) }
                }.getOrDefault(false)
            }
            Toast.makeText(context, if (ok) importedMsg else badMsg, Toast.LENGTH_LONG).show()
            if (ok) {
                com.sdm.plus.extra.QuickAdd.updateNotification(context)
                (context as? android.app.Activity)?.recreate()
            }
        }
    }

    Text(stringResource(R.string.section_player), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan)
    SwitchRow(stringResource(R.string.set_builtin_player), player) { player = it; settings.builtInPlayer = it }
    HorizontalDivider()

    Text(stringResource(R.string.section_quick), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan)
    SwitchRow(stringResource(R.string.set_quick_notif), quick) {
        quick = it
        settings.quickNotif = it
        com.sdm.plus.extra.QuickAdd.updateNotification(context)
    }
    Text(
        stringResource(R.string.quick_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    HorizontalDivider()

    Text(stringResource(R.string.section_lock), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan)
    SwitchRow(stringResource(R.string.set_lock_app), lockApp) { on ->
        toggleLock(on) {
            lockApp = it
            settings.lockApp = it
            (context as? MainActivity)?.applyRecentsPrivacy()
        }
    }
    SwitchRow(stringResource(R.string.set_lock_library), lockLib) { on ->
        toggleLock(on) { lockLib = it; settings.lockLibrary = it }
    }
    Text(
        stringResource(R.string.lock_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    HorizontalDivider()

    Text(stringResource(R.string.section_backup), style = MaterialTheme.typography.titleSmall, color = Neon.Cyan)
    Text(
        stringResource(R.string.backup_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            exportLauncher.launch("SDM-plus-backup-$day.json")
        }) { Text(stringResource(R.string.backup_export)) }
        OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
            Text(stringResource(R.string.backup_import))
        }
    }
}

/**
 * Opens a finished video in the SDM player together with the other videos of the same folder
 * (next / previous), each with its own subtitle files.
 */
private fun openInPlayer(context: android.content.Context, engine: DownloadEngine, item: DownloadItem) {
    val done = engine.items.value.filter {
        it.status == Status.COMPLETED && it.finalUri != null && PlayerActivity.canPlay(it.fileName, it.category) &&
            it.fileName.substringAfterLast('.', "").lowercase() !in setOf("srt", "vtt", "ass", "ssa")
    }
    val siblings = done.filter { if (item.folder != null) it.folder == item.folder else it.folder == null && it.category == item.category }
        .sortedBy { it.createdAt }
        .ifEmpty { listOf(item) }
    val list = siblings.map { v ->
        PlayItem(v.finalUri!!, v.fileName, subtitlesFor(engine, v).map { (u, n) -> SubSrc(u, n) })
    }
    PlayerActivity.openList(context, list, siblings.indexOfFirst { it.id == item.id }.coerceAtLeast(0))
}

/**
 * Subtitles of this video only: the ones saved for it in the capture; for older downloads,
 * files in its folder with exactly its name (Film.ar.srt for Film.mp4) — never another episode's.
 */
private fun subtitlesFor(engine: DownloadEngine, item: DownloadItem): List<Pair<String, String>> {
    val done = engine.items.value.filter {
        it.id != item.id && it.status == Status.COMPLETED && it.finalUri != null &&
            it.fileName.substringAfterLast('.', "").lowercase() in setOf("srt", "vtt", "ass", "ssa")
    }
    val linked = done.filter { it.parentId == item.id }
    if (linked.isNotEmpty()) return linked.map { it.finalUri!! to it.fileName }
    val folder = item.folder ?: return emptyList()
    val base = (if (item.fileName.contains('.')) item.fileName.substringBeforeLast('.') else item.fileName).lowercase() + "."
    return done.filter { it.folder == folder && it.parentId == null && it.fileName.lowercase().startsWith(base) }
        .filter {
            // "Film.ar.srt" belongs to "Film", but "Film (2).ar.srt" does not.
            val rest = it.fileName.substring(base.length).substringBeforeLast('.')
            rest.isEmpty() || rest.split('.').all { p -> p.length in 1..3 }
        }
        .map { it.finalUri!! to it.fileName }
}

/** Which subtitle comes with a captured video: Arabic, English or none. */
@Composable
private fun CaptureSubSetting(settings: Settings) {
    var lang by remember { mutableStateOf(settings.captureSubLang) }
    Text(stringResource(R.string.set_capture_sub), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("ar" to R.string.lang_arabic, "en" to R.string.lang_english, "off" to R.string.sub_none).forEach { (k, res) ->
            androidx.compose.material3.FilterChip(
                selected = lang == k,
                onClick = { lang = k; settings.captureSubLang = k },
                label = { Text(stringResource(res)) },
            )
        }
    }
    Text(
        stringResource(R.string.set_capture_sub_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
