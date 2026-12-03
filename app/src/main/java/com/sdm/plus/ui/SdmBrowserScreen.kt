@file:OptIn(ExperimentalMaterial3Api::class, androidx.compose.ui.text.ExperimentalTextApi::class)

package com.sdm.plus.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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

/**
 * Browser on the SDM engine (Gecko, the engine inside Firefox).
 * For sites that refuse Android WebView. Downloads still go to SDM+'s own download engine.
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

    var address by remember { mutableStateOf(startUrl) }
    var pageUrl by remember { mutableStateOf(startUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var desktop by remember { mutableStateOf(appSettings.desktopMode) }
    var showLibrary by remember { mutableStateOf(false) }
    var editingBookmark by remember { mutableStateOf<Bookmark?>(null) }
    val caughtMsg = stringResource(R.string.catch_started)
    val copiedMsg = stringResource(R.string.link_copied)
    val generalName = stringResource(R.string.folder_general)
    val scope = rememberCoroutineScope()
    var found by remember { mutableIntStateOf(0) }
    var capture by remember { mutableStateOf<Capture?>(null) }
    var cookiesForPick by remember { mutableStateOf<Map<String, String>>(emptyMap()) }

    fun hostOf(url: String?) = runCatching { Uri.parse(url).host?.lowercase()?.removePrefix("www.") }.getOrNull()

    val session = remember {
        GeckoSession(
            GeckoSessionSettings.Builder()
                .userAgentMode(if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .viewportMode(if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE)
                .build()
        ).apply { open(GeckoEngine.runtime(context)) }
    }

    DisposableEffect(Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        GeckoCapture.reset()
        GeckoCapture.onChange = { main.post { found = GeckoCapture.mediaCount() } }
        onDispose { GeckoCapture.onChange = null }
    }

    DisposableEffect(session) {
        session.navigationDelegate = object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession, url: String?,
                perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>, hasUserGesture: Boolean,
            ) {
                if (url != null && url.startsWith("http")) {
                    // New site: forget the files found on the previous one.
                    if (hostOf(url) != hostOf(pageUrl)) GeckoCapture.reset()
                    address = url
                    pageUrl = url
                }
            }

            override fun onCanGoBack(session: GeckoSession, value: Boolean) { canGoBack = value }
            override fun onCanGoForward(session: GeckoSession, value: Boolean) { canGoForward = value }

            override fun onLoadRequest(session: GeckoSession, request: GeckoSession.NavigationDelegate.LoadRequest): GeckoResult<AllowOrDeny>? {
                val u = request.uri
                return when {
                    u.startsWith("magnet:", true) || (u.startsWith("http") && TorrentSupport.isTorrentLink(u)) -> {
                        currentFlow.submit(listOf(u))
                        GeckoResult.deny()
                    }
                    u.startsWith("intent:", true) -> {
                        val intent = runCatching { Intent.parseUri(u, Intent.URI_INTENT_SCHEME) }.getOrNull()
                        val fallback = intent?.getStringExtra("browser_fallback_url")
                        if (fallback != null && fallback.startsWith("http")) session.loadUri(fallback)
                        else if (request.hasUserGesture && intent != null) runCatching {
                            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        GeckoResult.deny()
                    }
                    !u.startsWith("http") && !u.startsWith("about:") && !u.startsWith("data:") && !u.startsWith("blob:") -> {
                        if (request.hasUserGesture) runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                        GeckoResult.deny()
                    }
                    else -> GeckoResult.allow()
                }
            }

            // Pop-ups / new tabs: ad pop-ups are dropped, others open in this tab.
            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession>? {
                if (appSettings.adBlock && AdBlocker.isAd(Uri.parse(uri).host)) return null
                session.loadUri(uri)
                return null
            }
        }
        session.progressDelegate = object : GeckoSession.ProgressDelegate {
            override fun onProgressChange(session: GeckoSession, value: Int) { progress = value }
            override fun onPageStop(session: GeckoSession, success: Boolean) {
                if (success) BrowserStore.addHistory(pageUrl, pageTitle)
            }
        }
        session.contentDelegate = object : GeckoSession.ContentDelegate {
            override fun onTitleChange(session: GeckoSession, title: String?) { pageTitle = title.orEmpty() }

            // Any download on any page goes to SDM+'s download engine.
            override fun onExternalResponse(session: GeckoSession, response: WebResponse) {
                val url = response.uri
                val headers = response.headers.mapKeys { it.key.lowercase() }
                runCatching { response.body?.close() }
                if (!url.startsWith("http")) return
                val name = FileUtils.nameFrom(headers["content-disposition"], url, headers["content-type"])
                if (name.endsWith(".torrent", true)) {
                    currentFlow.submit(listOf(url))
                    return
                }
                // The sign-in and referer the engine used for this download (from the capture extension).
                val h = GeckoCapture.headersFor(url)
                engine.addHttp(url, name, h?.cookie?.ifBlank { null }, h?.referer?.ifBlank { null } ?: pageUrl, null)
                Toast.makeText(context, String.format(caughtMsg, name), Toast.LENGTH_SHORT).show()
            }
        }
        if (address.isNotBlank()) session.loadUri(address) // also moz-extension:// (uBlock settings)
        onDispose { session.close() }
    }

    fun load(input: String) {
        val t = input.trim()
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains('.') && !t.contains(' ') -> "https://$t"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(t, "UTF-8")
        }
        session.loadUri(url)
        focus.clearFocus()
    }

    BackHandler {
        if (canGoBack) session.goBack() else onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (canGoBack) session.goBack() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null)
                    }
                },
                title = {
                    TextField(
                        value = address,
                        onValueChange = { address = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.address_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { load(address) }),
                        // "SDM" badge so you always know which engine you are on.
                        leadingIcon = {
                            Text(
                                "SDM",
                                style = MaterialTheme.typography.labelSmall.copy(brush = Neon.brush),
                            )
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
                },
                actions = {
                    val saved = bookmarks.firstOrNull { BrowserStore.bookmarkFor(pageUrl)?.id == it.id }
                    IconButton(onClick = {
                        if (pageUrl.startsWith("http")) editingBookmark = saved ?: BrowserStore.addBookmark(pageTitle.ifBlank { pageUrl }, pageUrl)
                    }) {
                        Icon(
                            if (saved != null) Icons.Filled.Star else Icons.Filled.StarBorder, stringResource(R.string.add_favorite),
                            tint = if (saved != null) Neon.Pink else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            Row(Modifier.padding(horizontal = 8.dp)) {
                                IconButton(enabled = canGoForward, onClick = { menu = false; session.goForward() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowForward, stringResource(R.string.forward))
                                }
                                IconButton(onClick = { menu = false; session.reload() }) { Icon(Icons.Filled.Refresh, stringResource(R.string.reload)) }
                                IconButton(onClick = { menu = false; session.loadUri(appSettings.homePage) }) { Icon(Icons.Filled.Home, stringResource(R.string.home)) }
                                IconButton(onClick = { menu = false; com.sdm.plus.extra.AppLock.guardLibrary(context) { showLibrary = true } }) { Icon(Icons.Filled.CollectionsBookmark, stringResource(R.string.library)) }
                            }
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
                                    // Leaving SDM for this page also un-pins the site.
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
                                    session.settings.setUserAgentMode(
                                        if (desktop) GeckoSessionSettings.USER_AGENT_MODE_DESKTOP else GeckoSessionSettings.USER_AGENT_MODE_MOBILE
                                    )
                                    session.settings.setViewportMode(
                                        if (desktop) GeckoSessionSettings.VIEWPORT_MODE_DESKTOP else GeckoSessionSettings.VIEWPORT_MODE_MOBILE
                                    )
                                    session.reload()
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
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
            Column(Modifier.fillMaxSize()) {
                if (progress in 1..99) NeonProgress(progress / 100f)
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx -> GeckoView(ctx).apply { setSession(session) } },
                )
            }
            // Capture: on video sites, the same full quality list as sharing a link.
            BadgedBox(
                badge = { if (found > 0) Badge(containerColor = Neon.Cyan, contentColor = Neon.Night) { Text("$found") } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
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
                                                snap.cookies[pu], null, snap.frames, snap.referers, snap.cookies, snap.sizes,
                                            )
                                        }.getOrDefault(emptyList())
                                    }
                                    if (capture == Capture.Loading) {
                                        capture = Capture.Result(pu, title, null, list, snap.referers, snap.subs)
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
            // Back to the downloads list.
            val active = allItems.count { it.status == Status.DOWNLOADING || it.status == Status.QUEUED || it.status == Status.CONNECTING }
            BadgedBox(
                badge = { if (active > 0) Badge(containerColor = Neon.Magenta) { Text("$active") } },
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp),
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

    if (showLibrary) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            LibraryScreen(
                onOpen = { url -> showLibrary = false; session.loadUri(url) },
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
            onPickSub = { (url, label) ->
                capture = null
                val base = safeName(c.title.ifBlank { "subtitle" })
                engine.addHttp(url, subName(base, url, label), cookiesForPick[url], c.referers[url] ?: c.pageUrl, null)
                Toast.makeText(context, String.format(caughtMsg, subName(base, url, label)), Toast.LENGTH_SHORT).show()
            },
        ) { f, withSubs ->
            capture = null
            val title = c.title.ifBlank { null }
            if (withSubs) {
                val base = safeName(title ?: FileUtils.nameFrom(null, f.url, null).substringBeforeLast('.'))
                c.subs.forEach { (url, label) ->
                    engine.addHttp(url, subName(base, url, label), cookiesForPick[url], c.referers[url] ?: c.pageUrl, null)
                }
            }
            val ref = f.referer ?: c.referers[f.url] ?: c.pageUrl
            val ck = cookiesForPick[f.url]
            when (f.source) {
                VideoCapture.Source.PAGE -> {
                    val name = title?.let { t -> safeName(t) + "." + f.ext.lowercase() }
                    engine.addHttp(f.url, name, ck, ref, null)
                }
                VideoCapture.Source.STREAM -> engine.addMedia(
                    f.url, MediaSupport.BEST, qualityText(f.quality, f.label), title,
                    cookie = ck, referer = ref,
                )
                VideoCapture.Source.SITE -> engine.addMedia(
                    f.url, f.ytFormat ?: MediaSupport.BEST, f.label ?: "BEST", title,
                    cookie = ck, referer = c.pageUrl,
                )
            }
            Toast.makeText(context, String.format(caughtMsg, title ?: FileUtils.nameFrom(null, f.url, null)), Toast.LENGTH_SHORT).show()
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
