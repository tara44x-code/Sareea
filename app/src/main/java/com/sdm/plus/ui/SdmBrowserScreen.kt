@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.text.ExperimentalTextApi::class)

package com.sdm.plus.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.abs
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sdm.plus.R
import com.sdm.plus.data.Bookmark
import com.sdm.plus.data.BrowserStore
import com.sdm.plus.data.Settings
import com.sdm.plus.engine.AdBlocker
import com.sdm.plus.engine.DownloadEngine
import com.sdm.plus.engine.FileUtils
import com.sdm.plus.engine.GeckoEngine
import com.sdm.plus.engine.GeckoCapture
import com.sdm.plus.engine.VideoCapture
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.sdm.plus.engine.MediaSupport
import com.sdm.plus.engine.TorrentSupport
import com.sdm.plus.model.Status
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebResponse
import java.net.URLEncoder

/** One open page (tab) of the SDM browser. */
class BrowserTab(val session: GeckoSession, val private: Boolean) {
    /** Opened by a page (new window): Gecko itself opens this session; until then nobody else may. */
    var geckoOpens by mutableStateOf(false)
    var url by mutableStateOf("")
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
    var scrollY = 0
    /** Channel to the page (reader view); null until the page connects. */
    var port: org.mozilla.geckoview.WebExtension.Port? = null
}

/** Picture-in-picture for a full-screen web video (asked by the browser, done by MainActivity). */
object BrowserPip {
    var wanted by mutableStateOf(false)
    var active by mutableStateOf(false)
}

/**
 * Browser on the SDM engine (Gecko, the engine inside Firefox): tabs and private tabs, pull to refresh,
 * pinch-zoom everywhere, bars that hide while scrolling, find in page, reader view, translate, save as PDF,
 * full-screen video in a small window. Downloads still go to SDM+'s own download engine.
 */
@Composable
fun SdmBrowserScreen(
    engine: DownloadEngine,
    appSettings: Settings,
    flow: AddFlow,
    startUrl: String,
    onBack: () -> Unit,
    onUseWebView: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val focus = LocalFocusManager.current
    val currentFlow by rememberUpdatedState(flow)
    val allItems by engine.items.collectAsStateWithLifecycle()
    val bookmarks by BrowserStore.bookmarks.collectAsStateWithLifecycle()
    val folders by BrowserStore.folders.collectAsStateWithLifecycle()

    val tabs = remember { mutableStateListOf<BrowserTab>() }
    var currentIndex by remember { mutableIntStateOf(0) }
    val cur: BrowserTab? = tabs.getOrNull(currentIndex)
    val curState = rememberUpdatedState(cur)
    val pageUrl = cur?.url.orEmpty()
    val pageTitle = cur?.title.orEmpty()

    var address by remember { mutableStateOf(startUrl) }
    var menu by remember { mutableStateOf(false) }
    var desktop by remember { mutableStateOf(appSettings.desktopMode) }
    var showLibrary by remember { mutableStateOf(false) }
    var showTabs by remember { mutableStateOf(false) }
    var barsVisible by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var finding by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findCount by remember { mutableStateOf("") }
    var editingBookmark by remember { mutableStateOf<Bookmark?>(null) }
    val caughtMsg = stringResource(R.string.catch_started)
    val copiedMsg = stringResource(R.string.link_copied)
    val generalName = stringResource(R.string.folder_general)
    val readerWait = stringResource(R.string.b_reader_wait)
    val pdfSaved = stringResource(R.string.b_pdf_saved)
    val pdfFailed = stringResource(R.string.b_pdf_failed)
    val scope = rememberCoroutineScope()
    var found by remember { mutableIntStateOf(0) }
    var capture by remember { mutableStateOf<Capture?>(null) }
    var cookiesForPick by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun hostOf(url: String?) = runCatching { Uri.parse(url).host?.lowercase()?.removePrefix("www.") }.getOrNull()
    fun isCurrent(t: BrowserTab) = curState.value === t

    fun select(i: Int) {
        if (i !in tabs.indices || i == currentIndex) return
        currentIndex = i
        // The capture belongs to the page on screen.
        GeckoCapture.reset()
        address = tabs[i].url
        barsVisible = true
    }

    /** A page wants to open another app: asked first. */
    var leaveAsk by remember { mutableStateOf<Pair<Intent, String>?>(null) }
    leaveAsk?.let { (intent, label) ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { leaveAsk = null },
            title = { Text(stringResource(R.string.ext_title)) },
            text = { Text(stringResource(R.string.ext_text, label)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { android.widget.Toast.makeText(context, R.string.no_app_to_open, android.widget.Toast.LENGTH_SHORT).show() }
                    leaveAsk = null
                }) { Text(stringResource(R.string.ext_allow)) }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { leaveAsk = null }) { Text(stringResource(R.string.ext_deny)) } },
        )
    }

    fun makeTab(url: String?, private: Boolean, open: Boolean = true): BrowserTab {
        val session = GeckoSession(
            GeckoSessionSettings.Builder()
                .userAgentMode(if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .usePrivateMode(private)
                .build()
        )
        val tab = BrowserTab(session, private)
        setupTab(
            tab, context, engine, appSettings, { currentFlow },
            isCurrent = ::isCurrent,
            onNewTab = { uri ->
                // Links that open a new window: a new tab of the same kind (ad pop-ups are dropped).
                if (appSettings.adBlock && AdBlocker.isAd(Uri.parse(uri).host)) null
                else makeTab(null, tab.private, open = false).also { t ->
                    // Gecko opens the new session after this returns; opening it ourselves first makes
                    // Gecko close the app ("Must use an unopened GeckoSession"). Switch to it once open.
                    t.geckoOpens = true
                    tabs.add(t)
                    val h = android.os.Handler(android.os.Looper.getMainLooper())
                    var tries = 0
                    h.post(object : Runnable {
                        override fun run() {
                            if (t !in tabs) return
                            if (t.session.isOpen) {
                                t.geckoOpens = false
                                attachPageSafe(t)
                                currentIndex = tabs.indexOf(t); GeckoCapture.reset()
                            } else if (++tries < 60) h.postDelayed(this, 50)
                            else { tabs.remove(t) } // never opened by Gecko: drop it
                        }
                    })
                }.session
            },
            onClose = { t ->
                val i = tabs.indexOf(t)
                if (i >= 0) {
                    tabs.removeAt(i); t.session.close()
                    if (tabs.isEmpty()) onBack() else currentIndex = currentIndex.coerceAtMost(tabs.lastIndex)
                }
            },
            onScroll = { dy, y -> if (dy > 14 && y > 150) barsVisible = false else if (dy < -14 || y < 40) barsVisible = true },
            onPageDone = { refreshing = false },
            onLocation = { url -> if (isCurrent(tab)) address = url },
            caughtMsg = caughtMsg,
            askExternal = { intent, label -> leaveAsk = intent to label },
        )
        if (open) {
            session.open(GeckoEngine.runtime(context))
            attachPageSafe(tab)
        }
        if (!url.isNullOrBlank()) session.loadUri(url)
        return tab
    }

    DisposableEffect(Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        GeckoCapture.reset()
        GeckoCapture.onChange = { main.post { found = GeckoCapture.mediaCount() } }
        if (tabs.isEmpty()) tabs.add(makeTab(startUrl.ifBlank { appSettings.homePage }, private = false))
        onDispose {
            GeckoCapture.onChange = null
            BrowserPip.wanted = false
            tabs.forEach { runCatching { it.session.close() } }
            tabs.clear()
        }
    }

    // Full-screen video: no bars, whole screen; leaving the app then shows it in a small window.
    val fullscreen = cur?.fullscreen == true
    LaunchedEffect(fullscreen) {
        BrowserPip.wanted = fullscreen
        val act = context as? android.app.Activity ?: return@LaunchedEffect
        val ctl = androidx.core.view.WindowInsetsControllerCompat(act.window, act.window.decorView)
        if (fullscreen) {
            ctl.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            ctl.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            ctl.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            act.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun load(input: String) {
        val t = input.trim()
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains('.') && !t.contains(' ') -> "https://$t"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
        }
        cur?.session?.loadUri(url)
        focus.clearFocus()
    }

    fun find(q: String?, backwards: Boolean = false) {
        val f = cur?.session?.finder ?: return
        f.displayFlags = GeckoSession.FINDER_DISPLAY_HIGHLIGHT_ALL or GeckoSession.FINDER_DISPLAY_DIM_PAGE
        if (q != null && q.isEmpty()) { f.clear(); findCount = ""; return }
        f.find(q, if (backwards) GeckoSession.FINDER_FIND_BACKWARDS else 0).accept({ r ->
            findCount = r?.let { if (it.total > 0) "${it.current}/${it.total}" else "0" }.orEmpty()
        }, { _ -> })
    }

    fun savePdf() {
        val t = cur ?: return
        t.session.saveAsPdf().accept({ input ->
            if (input == null) { Toast.makeText(context, pdfFailed, Toast.LENGTH_SHORT).show(); return@accept }
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = java.io.File(context.cacheDir, "page-${System.currentTimeMillis()}.pdf")
                        input.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        val name = FileUtils.safe(t.title.ifBlank { hostOf(t.url) ?: "page" }).take(80) + ".pdf"
                        FileUtils.publish(context, tmp, name, "Documents")
                        tmp.delete()
                    }.isSuccess
                }
                Toast.makeText(context, if (ok) pdfSaved else pdfFailed, Toast.LENGTH_LONG).show()
            }
        }, { _ -> Toast.makeText(context, pdfFailed, Toast.LENGTH_SHORT).show() })
    }

    BackHandler {
        when {
            fullscreen -> cur?.session?.exitFullScreen()
            showTabs -> showTabs = false
            finding -> { finding = false; find("") }
            cur?.canBack == true -> cur.session.goBack()
            tabs.size > 1 -> { val t = cur; if (t != null) { tabs.remove(t); t.session.close(); currentIndex = currentIndex.coerceAtMost(tabs.lastIndex); address = tabs[currentIndex].url } }
            else -> onBack()
        }
    }

    Scaffold(
        topBar = {
            androidx.compose.animation.AnimatedVisibility(
                visible = barsVisible && !fullscreen && !BrowserPip.active,
                enter = androidx.compose.animation.expandVertically(),
                exit = androidx.compose.animation.shrinkVertically(),
            ) {
            Column {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (cur?.canBack == true) cur.session.goBack() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                },
                title = {
                    // Swipe sideways on the address bar: next / previous tab.
                    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                    Box(
                        Modifier.pointerInput(tabs.size) {
                            val need = 56.dp.toPx()
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                var done = false
                                while (true) {
                                    val ev = awaitPointerEvent(PointerEventPass.Initial)
                                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!ch.pressed) break
                                    val d = ch.position - down.position
                                    if (!done && abs(d.x) > need && abs(d.x) > abs(d.y) * 2 && tabs.size > 1) {
                                        done = true
                                        val next = (d.x < 0) != rtl
                                        select(((currentIndex + if (next) 1 else -1) + tabs.size) % tabs.size)
                                    }
                                    if (done) ev.changes.forEach { it.consume() }
                                }
                            }
                        },
                    ) {
                    TextField(
                        value = address,
                        onValueChange = { address = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.address_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { load(address) }),
                        // "SDM" badge so you always know which engine you are on (a mask on private tabs).
                        leadingIcon = {
                            if (cur?.private == true) Icon(Icons.Filled.VisibilityOff, stringResource(R.string.b_private), tint = Neon.Magenta)
                            else Text("SDM", style = MaterialTheme.typography.labelSmall.copy(brush = Neon.brush))
                        },
                        trailingIcon = {
                            if (address.isNotEmpty()) IconButton(onClick = { address = "" }) { Icon(Icons.Filled.Close, null) }
                        },
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        textStyle = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    }
                },
                actions = {
                    // Open tabs: tap for the list, swipe the address bar to switch.
                    Box(
                        Modifier
                            .padding(horizontal = 4.dp)
                            .size(30.dp)
                            .border(2.dp, if (cur?.private == true) Neon.Magenta else MaterialTheme.colorScheme.onSurfaceVariant, RoundedCornerShape(8.dp))
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showTabs = true },
                        contentAlignment = Alignment.Center,
                    ) { Text("${tabs.size}", style = MaterialTheme.typography.labelLarge) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            Row(Modifier.padding(horizontal = 8.dp)) {
                                IconButton(enabled = cur?.canForward == true, onClick = { menu = false; cur?.session?.goForward() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.forward))
                                }
                                IconButton(onClick = { menu = false; cur?.session?.reload() }) { Icon(Icons.Filled.Refresh, stringResource(R.string.reload)) }
                                val saved = bookmarks.firstOrNull { BrowserStore.bookmarkFor(pageUrl)?.id == it.id }
                                IconButton(onClick = {
                                    menu = false
                                    if (pageUrl.startsWith("http")) editingBookmark = saved ?: BrowserStore.addBookmark(pageTitle.ifBlank { pageUrl }, pageUrl)
                                }) {
                                    Icon(
                                        if (saved != null) Icons.Filled.Star else Icons.Filled.StarBorder, stringResource(R.string.add_favorite),
                                        tint = if (saved != null) Neon.Pink else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { menu = false; com.sdm.plus.extra.AppLock.guardLibrary(context) { showLibrary = true } }) { Icon(Icons.Filled.CollectionsBookmark, stringResource(R.string.library)) }
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.b_new_tab)) },
                                leadingIcon = { Icon(Icons.Filled.Add, null) },
                                onClick = { menu = false; tabs.add(makeTab(appSettings.homePage, false)); select(tabs.lastIndex) },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.b_new_private)) },
                                leadingIcon = { Icon(Icons.Filled.VisibilityOff, null, tint = Neon.Magenta) },
                                onClick = { menu = false; tabs.add(makeTab(appSettings.homePage, true)); select(tabs.lastIndex) },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.b_find)) },
                                leadingIcon = { Icon(Icons.Filled.Search, null) },
                                onClick = { menu = false; finding = true; barsVisible = true },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.b_reader)) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.MenuBook, null) },
                                onClick = {
                                    menu = false
                                    val port = cur?.port
                                    if (port == null) Toast.makeText(context, readerWait, Toast.LENGTH_SHORT).show()
                                    else runCatching { port.postMessage(org.json.JSONObject().put("kind", "reader")) }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.b_translate)) },
                                leadingIcon = { Icon(Icons.Filled.Translate, null) },
                                onClick = {
                                    menu = false
                                    if (pageUrl.startsWith("http")) cur?.session?.loadUri(
                                        "https://translate.google.com/translate?sl=auto&tl=ar&hl=ar&u=" + URLEncoder.encode(pageUrl, "UTF-8")
                                    )
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.b_pdf)) },
                                leadingIcon = { Icon(Icons.Filled.PictureAsPdf, null) },
                                onClick = { menu = false; savePdf() },
                            )
                            HorizontalDivider()
                            val host = hostOf(pageUrl)
                            val pinned = host != null && host in appSettings.sdmSites
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.sdm_always_site)) },
                                leadingIcon = { Icon(Icons.Filled.PushPin, null) },
                                trailingIcon = { Checkbox(checked = pinned, onCheckedChange = null) },
                                onClick = {
                                    menu = false
                                    if (host != null) {
                                        val set = appSettings.sdmSites.toMutableSet()
                                        if (pinned) set.remove(host) else set.add(host)
                                        appSettings.sdmSites = set
                                    }
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.use_webview)) },
                                leadingIcon = { Icon(Icons.Filled.Public, null) },
                                onClick = {
                                    menu = false
                                    hostOf(pageUrl)?.let { h -> appSettings.sdmSites = appSettings.sdmSites - h }
                                    onUseWebView(pageUrl)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.desktop_mode)) },
                                leadingIcon = { Icon(Icons.Filled.DesktopWindows, null) },
                                trailingIcon = { Checkbox(checked = desktop, onCheckedChange = null) },
                                onClick = {
                                    menu = false
                                    desktop = !desktop
                                    appSettings.desktopMode = desktop
                                    cur?.session?.let { sess ->
                                        sess.settings.setUserAgentMode(
                                            if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                                        )
                                        sess.settings.setViewportMode(
                                            if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                                        )
                                        sess.reload()
                                    }
                                },
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.share_link)) },
                                leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = {
                                    menu = false
                                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, pageUrl)
                                    context.startActivity(Intent.createChooser(send, null))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.copy_link)) },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
                                onClick = {
                                    menu = false
                                    clipboard.setText(AnnotatedString(pageUrl))
                                    Toast.makeText(context, copiedMsg, Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }
                },
            )
            // Find in page
            if (finding) Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextField(
                    value = findQuery,
                    onValueChange = { findQuery = it; find(it) },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.b_find)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { find(null) }),
                    colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent),
                    modifier = Modifier.weight(1f),
                )
                Text(findCount, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 6.dp))
                IconButton(onClick = { find(null, backwards = true) }) { Icon(Icons.Filled.KeyboardArrowUp, null) }
                IconButton(onClick = { find(null) }) { Icon(Icons.Filled.KeyboardArrowDown, null) }
                IconButton(onClick = { finding = false; findQuery = ""; find("") }) { Icon(Icons.Filled.Close, null) }
            }
            }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Column(Modifier.fillMaxSize()) {
                val prog = cur?.progress ?: 0
                if (prog in 1..99 && !fullscreen) NeonProgress(prog / 100f)
                // Pull down at the top of a page to reload it.
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        androidx.swiperefreshlayout.widget.SwipeRefreshLayout(ctx).apply {
                            setColorSchemeColors(0xFF00E5FF.toInt(), 0xFF9B5CFF.toInt(), 0xFFFF3BD5.toInt())
                            setProgressBackgroundColorSchemeColor(0xFF1E1638.toInt())
                            addView(GeckoView(ctx))
                            setOnRefreshListener { curState.value?.session?.reload() ?: run { isRefreshing = false } }
                            setOnChildScrollUpCallback { _, _ ->
                                val t = curState.value
                                !appSettings.pullRefresh || t == null || t.scrollY > 0 || t.fullscreen
                            }
                        }
                    },
                    update = { layout ->
                        // Find the page view among the layout's children (the pull-to-refresh circle is one of them too).
                        val gv = (0 until layout.childCount).map { layout.getChildAt(it) }.filterIsInstance<GeckoView>().firstOrNull()
                            ?: return@AndroidView
                        val t = cur
                        val s = t?.session
                        if (s != null && gv.session !== s && !t.geckoOpens) {
                            runCatching {
                                if (gv.session != null) gv.releaseSession()
                                // A tab opened by a page link may not be open yet.
                                if (!s.isOpen) { s.open(GeckoEngine.runtime(layout.context)); attachPageSafe(t) }
                                gv.setSession(s)
                            }
                        }
                        layout.isRefreshing = refreshing
                        layout.isEnabled = appSettings.pullRefresh && !fullscreen
                    },
                )
            }
            if (!fullscreen && !BrowserPip.active) androidx.compose.animation.AnimatedVisibility(
                visible = barsVisible,
                enter = androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.fadeOut(),
                modifier = Modifier.align(Alignment.BottomEnd),
            ) {
            // Capture: on video sites, the same full quality list as sharing a link.
            BadgedBox(
                badge = { if (found > 0) Badge(containerColor = Neon.Cyan, contentColor = Neon.Night) { Text("$found") } },
                modifier = Modifier.padding(16.dp),
            ) {
                Box(
                    Modifier
                        .size(54.dp)
                        .shadow(14.dp, CircleShape, ambientColor = Neon.Magenta, spotColor = Neon.Magenta)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Neon.Magenta, Neon.Violet)))
                        .clickable {
                            if (MediaSupport.isMediaSite(pageUrl)) {
                                currentFlow.submit(listOf(pageUrl), forceMedia = true)
                            } else {
                                // Files the player loaded (any frame), with real sizes, referer and sign-in.
                                capture = Capture.Loading
                                val snap = GeckoCapture.snapshot()
                                val pu = pageUrl
                                val title = pageTitle
                                scope.launch {
                                    val list = withContext(Dispatchers.IO) {
                                        runCatching {
                                            VideoCapture.analyze(
                                                context, pu, snap.media.map { it.url }, snap.dom,
                                                snap.cookies[pu], null, if (snap.current != null) emptyList() else snap.frames,
                                                snap.referers, snap.cookies, snap.sizes,
                                                // The playing file is known: no need to ask the site (it may give another episode).
                                                siteExtract = snap.current == null,
                                            )
                                        }.getOrDefault(emptyList())
                                    }
                                    if (capture == Capture.Loading) {
                                        capture = Capture.Result(pu, title, null, list, snap.referers, snap.subs, snap.titles)
                                        cookiesForPick = snap.cookies
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Download, stringResource(R.string.capture_video), tint = Color.White)
                }
            }
            }
            // Back to the downloads list.
            if (!fullscreen && !BrowserPip.active) androidx.compose.animation.AnimatedVisibility(
                visible = barsVisible,
                enter = androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.fadeOut(),
                modifier = Modifier.align(Alignment.BottomStart),
            ) {
            val active = allItems.count { it.status == Status.DOWNLOADING || it.status == Status.QUEUED || it.status == Status.CONNECTING }
            BadgedBox(
                badge = { if (active > 0) Badge(containerColor = Neon.Magenta) { Text("$active") } },
                modifier = Modifier.padding(16.dp),
            ) {
                Box(
                    Modifier
                        .size(54.dp)
                        .shadow(14.dp, CircleShape, ambientColor = Neon.Cyan, spotColor = Neon.Violet)
                        .clip(CircleShape)
                        .background(Neon.brush)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.CloudDownload, stringResource(R.string.back_to_app), tint = Color.White)
                }
            }
            }
        }
    }

    if (showTabs) {
        TabsOverlay(
            tabs = tabs, current = currentIndex,
            onPick = { select(it); showTabs = false },
            onClose = { i ->
                val t = tabs.getOrNull(i) ?: return@TabsOverlay
                tabs.removeAt(i); t.session.close()
                if (tabs.isEmpty()) { showTabs = false; onBack() }
                else {
                    currentIndex = if (i < currentIndex) currentIndex - 1 else currentIndex.coerceAtMost(tabs.lastIndex)
                    address = tabs[currentIndex].url
                }
            },
            onNew = { private -> tabs.add(makeTab(appSettings.homePage, private)); select(tabs.lastIndex); showTabs = false },
            onCloseAll = { tabs.forEach { it.session.close() }; tabs.clear(); showTabs = false; onBack() },
            onDismiss = { showTabs = false },
        )
    }

    if (showLibrary) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            LibraryScreen(
                onOpen = { url -> showLibrary = false; cur?.session?.loadUri(url) },
                onClose = { showLibrary = false },
            )
        }
    }

    when (val c = capture) {
        null, is Capture.Message -> {}
        Capture.Loading -> androidx.compose.material3.AlertDialog(
            onDismissRequest = { capture = null },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.CircularProgressIndicator(Modifier.size(28.dp), color = Neon.Cyan)
                    androidx.compose.foundation.layout.Spacer(Modifier.size(16.dp))
                    Text(stringResource(R.string.capture_searching))
                }
            },
            confirmButton = {},
            dismissButton = { androidx.compose.material3.TextButton(onClick = { capture = null }) { Text(stringResource(R.string.cancel)) } },
        )
        is Capture.Result -> CaptureDialog(
            c.found, c.subs,
            onDismiss = { capture = null },
            sniff = { u -> CaptureSave.sniffLang(u, cookiesForPick[u], c.referers[u] ?: c.pageUrl, null) },
            onPickSubs = { chosen ->
                capture = null
                val name = CaptureSave.save(engine, c, null, chosen, c.titles, { cookiesForPick[it] }, null)
                Toast.makeText(context, String.format(caughtMsg, name), Toast.LENGTH_SHORT).show()
            },
        ) { f, chosen ->
            capture = null
            val name = CaptureSave.save(engine, c, f, chosen, c.titles, { cookiesForPick[it] }, null)
            Toast.makeText(context, String.format(caughtMsg, name), Toast.LENGTH_SHORT).show()
        }
    }

    editingBookmark?.let { b ->
        BookmarkDialog(
            b, folders, { f -> if (f.id == BrowserStore.GENERAL) generalName else f.name },
            onDismiss = { editingBookmark = null },
            onDelete = { BrowserStore.deleteBookmark(b.id); editingBookmark = null },
        ) { BrowserStore.updateBookmark(it); editingBookmark = null }
    }
}

/** Delegates of one tab: navigation, progress, downloads, full screen, scrolling, the page channel. */
private fun setupTab(
    tab: BrowserTab,
    context: android.content.Context,
    engine: DownloadEngine,
    appSettings: Settings,
    flow: () -> AddFlow,
    isCurrent: (BrowserTab) -> Boolean,
    onNewTab: (String) -> GeckoSession?,
    onClose: (BrowserTab) -> Unit,
    onScroll: (Int, Int) -> Unit,
    onPageDone: () -> Unit,
    onLocation: (String) -> Unit,
    caughtMsg: String,
    askExternal: (Intent, String) -> Unit = { _, _ -> },
) {
    fun hostOf(url: String?) = runCatching { Uri.parse(url).host?.lowercase()?.removePrefix("www.") }.getOrNull()
    val session = tab.session
    session.navigationDelegate = object : GeckoSession.NavigationDelegate {
        override fun onLocationChange(
            session: GeckoSession, url: String?,
            perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean,
        ) {
            if (url == null || url.startsWith("about:blank")) return
            if (url.startsWith("http") && isCurrent(tab)) {
                // New site: forget the files found on the previous one.
                if (hostOf(url) != hostOf(tab.url)) GeckoCapture.reset()
                // Same site, another video (next episode without a page load): its own subtitles from now on.
                else if (url.substringBefore('#') != tab.url.substringBefore('#')) GeckoCapture.newVideoPage()
            }
            tab.url = url
            onLocation(url)
        }

        override fun onCanGoBack(session: GeckoSession, value: Boolean) { tab.canBack = value }
        override fun onCanGoForward(session: GeckoSession, value: Boolean) { tab.canForward = value }

        override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
            val u = request.uri
            return when {
                u.startsWith("magnet:", true) || (u.startsWith("http") && TorrentSupport.isTorrentLink(u)) -> {
                    flow().submit(listOf(u))
                    GeckoResult.deny()
                }
                u.startsWith("intent:", true) -> {
                    val intent = runCatching { Intent.parseUri(u, Intent.URI_INTENT_SCHEME) }.getOrNull()
                    val fallback = intent?.getStringExtra("browser_fallback_url")
                    if (fallback != null && fallback.startsWith("http")) session.loadUri(fallback)
                    else if (intent != null) ExternalLinks.handle(context, intent, request.hasUserGesture, session, askExternal)
                    GeckoResult.deny()
                }
                // Add-on pages (uBlock Origin settings) are part of the engine: open them here.
                u.startsWith("moz-extension:") || u.startsWith("resource:") -> GeckoResult.allow()
                !u.startsWith("http") && !u.startsWith("about:") && !u.startsWith("data:") && !u.startsWith("blob:") -> {
                    ExternalLinks.handle(context, Intent(Intent.ACTION_VIEW, Uri.parse(u)), request.hasUserGesture, session, askExternal)
                    GeckoResult.deny()
                }
                else -> GeckoResult.allow()
            }
        }

        // Links that open a new window → a new tab.
        override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? =
            onNewTab(uri)?.let { GeckoResult.fromValue(it) }
    }
    session.progressDelegate = object : GeckoSession.ProgressDelegate {
        override fun onProgressChange(session: GeckoSession, value: Int) { tab.progress = value }
        override fun onPageStop(session: GeckoSession, success: Boolean) {
            onPageDone()
            if (success && !tab.private && tab.url.startsWith("http")) BrowserStore.addHistory(tab.url, tab.title)
        }
    }
    session.scrollDelegate = object : GeckoSession.ScrollDelegate {
        override fun onScrollChanged(session: GeckoSession, scrollX: Int, scrollY: Int) {
            val dy = scrollY - tab.scrollY
            tab.scrollY = scrollY
            if (isCurrent(tab)) onScroll(dy, scrollY)
        }
    }
    session.contentDelegate = object : GeckoSession.ContentDelegate {
        override fun onTitleChange(session: GeckoSession, title: String?) { tab.title = title.orEmpty() }
        override fun onFullScreen(session: GeckoSession, fullScreen: Boolean) { tab.fullscreen = fullScreen }
        override fun onCloseRequest(session: GeckoSession) { onClose(tab) }

        // Any download on any page goes to SDM+'s download engine.
        override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
            val url = response.uri
            val headers = response.headers.mapKeys { it.key.lowercase() }
            runCatching { response.body?.close() }
            if (!url.startsWith("http")) return
            val name = FileUtils.nameFrom(headers["content-disposition"], url, headers["content-type"])
            if (name.endsWith(".torrent", true)) {
                flow().submit(listOf(url))
                return
            }
            val h = GeckoCapture.headersFor(url)
            engine.addHttp(url, name, h?.cookie?.ifBlank { null }, h?.referer?.ifBlank { null } ?: tab.url, null)
            Toast.makeText(context, String.format(caughtMsg, name), Toast.LENGTH_SHORT).show()
        }
    }
}

/** The reader-view channel: set once the tab's session is open. */
private fun attachPageSafe(tab: BrowserTab) {
    runCatching { GeckoEngine.attachPage(tab.session) { port -> tab.port = port } }
}

/** All open tabs as cards: tap to open, × to close, new normal / private tab. */
@Composable
private fun TabsOverlay(
    tabs: List<BrowserTab>,
    current: Int,
    onPick: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onNew: (Boolean) -> Unit,
    onCloseAll: () -> Unit,
    onDismiss: () -> Unit,
) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
            Text(stringResource(R.string.b_tabs, tabs.size), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { onNew(true) }) { Icon(Icons.Filled.VisibilityOff, stringResource(R.string.b_new_private), tint = Neon.Magenta) }
            IconButton(onClick = { onNew(false) }) { Icon(Icons.Filled.Add, stringResource(R.string.b_new_tab)) }
            androidx.compose.material3.TextButton(onClick = onCloseAll) { Text(stringResource(R.string.b_close_all)) }
        }
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(2),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
        ) {
            items(tabs.size) { i ->
                val t = tabs[i]
                val host = runCatching { Uri.parse(t.url).host?.removePrefix("www.") }.getOrNull().orEmpty()
                Column(
                    Modifier
                        .fillMaxWidth()
                        .height(130.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (t.private) Color(0xFF2A1240) else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(
                            if (i == current) 2.dp else 1.dp,
                            if (i == current) Neon.brush else androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.outlineVariant),
                            RoundedCornerShape(16.dp),
                        )
                        .clickable { onPick(i) }
                        .padding(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (t.private) Icon(Icons.Filled.VisibilityOff, null, tint = Neon.Magenta, modifier = Modifier.size(16.dp))
                        Text(host.ifBlank { "—" }, style = MaterialTheme.typography.labelMedium, color = Neon.Cyan, maxLines = 1, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
                        Icon(Icons.Filled.Close, stringResource(R.string.b_close_tab), modifier = Modifier.size(22.dp).clickable { onClose(i) })
                    }
                    Text(
                        t.title.ifBlank { t.url }, style = MaterialTheme.typography.bodyMedium, maxLines = 4,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}


/**
 * Links that would leave the SDM browser for another app (intent:, market:, app schemes):
 * never without a tap; another browser → the page opens here instead; store links from pages are
 * dropped (they are ads); phone / mail / SMS open directly; anything else is asked first.
 */
object ExternalLinks {
    fun handle(context: android.content.Context, raw: Intent, gesture: Boolean, session: GeckoSession, ask: (Intent, String) -> Unit) =
        handle(context, raw, gesture, { session.loadUri(it) }, ask)

    fun handle(context: android.content.Context, raw: Intent, gesture: Boolean, openHere: (String) -> Unit, ask: (Intent, String) -> Unit) {
        if (!gesture) return // a page may not open apps by itself
        // A page must not reach parts of SDM+ or other apps that are not meant for links.
        val intent = Intent(raw).apply {
            component = null; selector = null
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (action == null) action = Intent.ACTION_VIEW
        }
        val data = intent.data
        val scheme = data?.scheme?.lowercase().orEmpty()
        val pm = context.packageManager
        if (scheme == "market" || intent.`package` == "com.android.vending") {
            android.widget.Toast.makeText(context, R.string.ext_store_blocked, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (scheme in setOf("tel", "mailto", "sms", "smsto", "geo")) {
            runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            return
        }
        val target = intent.`package` ?: runCatching { pm.resolveActivity(intent, 0)?.activityInfo?.packageName }.getOrNull()
        // Another browser (e.g. an ad that opens Opera): open its page here.
        if (target != null && isBrowser(context, target)) {
            if (scheme == "http" || scheme == "https") openHere(data.toString())
            else android.widget.Toast.makeText(context, R.string.ext_browser_blocked, android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val label = target?.let { p -> runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrNull() ?: p }
            ?: scheme.ifBlank { "?" }
        ask(intent, label)
    }

    private fun isBrowser(context: android.content.Context, pkg: String): Boolean = runCatching {
        if (pkg == context.packageName) return false
        context.packageManager.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE), 0)
            .any { it.activityInfo.packageName == pkg }
    }.getOrDefault(false) || pkg.contains("browser") || pkg.contains("opera") || pkg.contains("chrome")
}
