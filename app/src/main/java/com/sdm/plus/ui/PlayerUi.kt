package com.sdm.plus.ui

import android.content.Intent
import android.graphics.Color as AColor
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.ui.CaptionStyleCompat
import com.sdm.plus.R
import com.sdm.plus.player.SubSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Drag { NONE, SEEK, BRIGHT, VOLUME, PINCH, CHANNEL }
private enum class Panel { NONE, AUDIO, SUBS, SPEED, STYLE, SLEEP, ONLINE, INFO, EQ, CHANNELS }

fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@Composable
fun PlayerScreen(a: PlayerActivity) {
    val scope = rememberCoroutineScope()
    val pickLyrics = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) a.addLyricsFromUri(uri) }
    var controls by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var panel by remember { mutableStateOf(Panel.NONE) }
    // On-screen indicator (brightness, volume, seek target, zoom, 2×, ±10 s)
    var osdIcon by remember { mutableStateOf<ImageVector?>(null) }
    var osdText by remember { mutableStateOf("") }
    var osdLevel by remember { mutableFloatStateOf(-1f) }
    var osdJob by remember { mutableStateOf<Job?>(null) }
    var boosting by remember { mutableStateOf(false) }

    fun showOsd(icon: ImageVector?, text: String, level: Float = -1f, hideAfter: Long = 700) {
        osdIcon = icon; osdText = text; osdLevel = level
        osdJob?.cancel()
        osdJob = scope.launch { delay(hideAfter); osdText = ""; osdIcon = null; osdLevel = -1f }
    }

    fun poke() { lastTouch = System.currentTimeMillis() }

    // Hide the buttons after 4 s while playing.
    LaunchedEffect(controls, lastTouch, a.isPlaying, panel) {
        if (controls && a.isPlaying && panel == Panel.NONE) {
            delay(4000)
            controls = false
        }
    }
    BackHandler(enabled = a.locked) { showOsd(Icons.Filled.Lock, "") }
    BackHandler(enabled = !a.locked && panel == Panel.NONE) { a.leave() }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { a.view.post { a.applyResize() } },
    ) {
        AndroidView(factory = { a.view }, modifier = Modifier.fillMaxSize())
        // Music: coloured layers that move with the sound, and the song's name.
        if (a.audioOnly && !a.inPip) {
            MusicVisualizer(a.tap, a.vizMode, a.isPlaying, a.artwork, Modifier.fillMaxSize())
            val lines = a.lyrics
            if (a.showLyrics && lines != null) LyricsView(lines, a.position, Modifier.align(Alignment.Center).padding(horizontal = 28.dp))
            Column(
                Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 120.dp, start = 24.dp, end = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(a.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (a.artist.isNotBlank()) Text(a.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (a.inPip) return@Box

        // ------------------------------------------------------------ gestures
        val slop = LocalViewConfiguration.current.touchSlop
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(a.locked) {
                    detectTapGestures(
                        onTap = { if (a.locked) { controls = !controls; poke() } else { controls = !controls; poke() } },
                        onDoubleTap = { o ->
                            if (a.locked) return@detectTapGestures
                            val third = size.width / 3f
                            when {
                                o.x < third -> { a.seekBy(-10_000); showOsd(Icons.Filled.Replay10, "−10s") }
                                o.x > 2 * third -> { a.seekBy(10_000); showOsd(Icons.Filled.Forward10, "+10s") }
                                else -> a.togglePlay()
                            }
                        },
                        onLongPress = {},
                        onPress = {
                            if (a.locked) return@detectTapGestures
                            // Hold → 2× while the finger stays down.
                            val before = a.speed
                            val job = scope.launch {
                                delay(550)
                                if (a.isPlaying) {
                                    boosting = true
                                    a.player.setPlaybackSpeed(2f)
                                }
                            }
                            tryAwaitRelease()
                            job.cancel()
                            if (boosting) {
                                boosting = false
                                a.player.setPlaybackSpeed(before)
                            }
                        },
                    )
                }
                .pointerInput(a.locked) {
                    if (a.locked) return@pointerInput
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var mode = Drag.NONE
                        val start = down.position
                        var startValue = 0f
                        var seekTarget = 0L
                        var pinchStart = 0f
                        var zoomStart = 1f
                        var chanStep = 0
                        while (true) {
                            val ev = awaitPointerEvent()
                            val pressed = ev.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            if (pressed.size >= 2) {
                                // Two fingers: zoom the picture.
                                val d = (pressed[0].position - pressed[1].position).getDistance()
                                if (mode != Drag.PINCH) { mode = Drag.PINCH; pinchStart = d; zoomStart = a.zoom }
                                if (pinchStart > 0) {
                                    a.setZoomTo(zoomStart * d / pinchStart)
                                    showOsd(Icons.Filled.ZoomIn, "${(a.zoom * 100).roundToInt()}%")
                                }
                                ev.changes.forEach { it.consume() }
                                continue
                            }
                            if (mode == Drag.PINCH) continue
                            val p = pressed[0].position
                            val dx = p.x - start.x
                            val dy = p.y - start.y
                            if (mode == Drag.NONE) {
                                if (Offset(dx, dy).getDistance() < slop * 1.5f) continue
                                // Ignore swipes from the very top/bottom (system bars).
                                if (start.y < size.height * 0.06f || start.y > size.height * 0.94f) break
                                mode = when {
                                    // Live TV: sideways changes the channel (nothing to seek in a live stream).
                                    abs(dx) > abs(dy) -> if (a.iptvMode && a.channelNames.size > 1) Drag.CHANNEL else Drag.SEEK
                                    start.x < size.width / 2f -> Drag.BRIGHT
                                    else -> Drag.VOLUME
                                }
                                startValue = when (mode) {
                                    Drag.BRIGHT -> a.brightness()
                                    Drag.VOLUME -> a.volume()
                                    else -> 0f
                                }
                            }
                            when (mode) {
                                Drag.SEEK -> {
                                    // Whole screen width = 2 minutes (less for short videos).
                                    val span = minOf(120_000L, a.duration.takeIf { it > 0 } ?: 120_000L)
                                    val delta = (dx / size.width * span).toLong()
                                    seekTarget = (a.position + delta).coerceIn(0, a.duration.takeIf { it > 0 } ?: Long.MAX_VALUE)
                                    val sign = if (delta >= 0) "+" else "−"
                                    showOsd(null, "$sign${fmtTime(abs(delta))}\n${fmtTime(seekTarget)} / ${fmtTime(a.duration)}", hideAfter = 900)
                                }
                                Drag.CHANNEL -> {
                                    // Past a quarter of the screen: left → next channel, right → previous.
                                    chanStep = if (abs(dx) < size.width * 0.22f) 0 else if (dx < 0) 1 else -1
                                    val names = a.channelNames
                                    val target = Math.floorMod(a.channelIdx + chanStep, names.size)
                                    showOsd(
                                        Icons.Filled.LiveTv,
                                        if (chanStep == 0) (if (dx < 0) "⟵ " else "") + names.getOrElse(a.channelIdx) { "" } + (if (dx > 0) " ⟶" else "")
                                        else "${target + 1}. ${names[target]}",
                                        hideAfter = 900,
                                    )
                                }
                                Drag.BRIGHT -> {
                                    val v = (startValue - dy / (size.height * 0.8f)).coerceIn(0f, 1f)
                                    a.setBrightness(v)
                                    showOsd(Icons.Filled.BrightnessMedium, "${(v * 100).roundToInt()}%", v)
                                }
                                Drag.VOLUME -> {
                                    val v = (startValue - dy / (size.height * 0.8f)).coerceIn(0f, 1f)
                                    a.setVolume(v)
                                    showOsd(Icons.Filled.VolumeUp, "${(v * 100).roundToInt()}%", v)
                                }
                                else -> {}
                            }
                            ev.changes.forEach { it.consume() }
                        }
                        if (mode == Drag.SEEK) a.player.seekTo(seekTarget)
                        if (mode == Drag.CHANNEL && chanStep != 0) a.channelBy(chanStep)
                    }
                },
        )

        // ------------------------------------------------------------ centre indicator
        if (osdText.isNotEmpty() || osdIcon != null || boosting) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (boosting) {
                    Text("2× ⏩", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                } else {
                    osdIcon?.let { Icon(it, null, tint = Color.White, modifier = Modifier.size(34.dp)) }
                    if (osdText.isNotEmpty()) Text(osdText, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    if (osdLevel >= 0) {
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.width(120.dp).height(5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.25f))) {
                            Box(Modifier.fillMaxWidth(osdLevel).height(5.dp).background(Neon.brush))
                        }
                    }
                }
            }
        }

        // ------------------------------------------------------------ "continued from 12:30"
        if (a.resumedAt > 0) {
            LaunchedEffect(a.resumedAt) { delay(7000); a.resumedAt = 0 }
            Row(
                Modifier
                    .align(Alignment.BottomStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = 16.dp, bottom = 96.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.75f))
                    .padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.p_resumed, fmtTime(a.resumedAt)), color = Color.White, fontSize = 13.sp)
                TextButton(onClick = { a.player.seekTo(0); a.resumedAt = 0 }) { Text(stringResource(R.string.p_start_over), color = Neon.Cyan) }
            }
        }

        // ------------------------------------------------------------ locked: only the unlock button
        if (a.locked) {
            AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.CenterStart)) {
                IconButton(
                    onClick = { a.locked = false; poke() },
                    modifier = Modifier.padding(24.dp).size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)),
                ) { Icon(Icons.Filled.Lock, stringResource(R.string.p_unlock), tint = Color.White) }
            }
            LaunchedEffect(controls) { if (controls) { delay(2500); controls = false } }
            return@Box
        }

        // ------------------------------------------------------------ buttons
        AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).windowInsetsPadding(WindowInsets.safeDrawing)) {
                // Top: back, title, tracks, more
                Row(Modifier.fillMaxWidth().align(Alignment.TopStart).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { a.leave() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }
                    Column(Modifier.weight(1f)) {
                        Text(a.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                        // Live TV: what is on now (program guide)
                        if (a.iptvMode) EpgLine(a)
                    }
                    if (a.iptvMode) {
                        IconButton(onClick = { panel = Panel.CHANNELS; poke() }) { Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.iptv_channels), tint = Color.White) }
                        if (a.hasLastChannel()) IconButton(onClick = { a.backChannel(); poke() }) { Icon(Icons.Filled.SwapHoriz, stringResource(R.string.iptv_last), tint = Color.White) }
                    }
                    if (a.isLive || a.iptvMode) {
                        @Suppress("UNUSED_VARIABLE") val v = com.sdm.plus.service.RecordService.version.intValue
                        val rec = com.sdm.plus.service.RecordService.active.values.any { it.url == a.currentUrl() }
                        IconButton(onClick = { a.toggleRecord(); poke() }) {
                            Icon(if (rec) Icons.Filled.Stop else Icons.Filled.FiberManualRecord, stringResource(R.string.rec_title), tint = if (rec) Color.Red else Color(0xFFFF5A6E))
                        }
                    }
                    if (a.audioOnly) {
                        val vctx = androidx.compose.ui.platform.LocalContext.current
                        IconButton(onClick = {
                            a.cycleViz(); poke()
                            showOsd(Icons.Filled.GraphicEq, vctx.getString(a.vizMode.label), hideAfter = 1200)
                        }) { Icon(Icons.Filled.GraphicEq, stringResource(R.string.viz_change), tint = Neon.Cyan) }
                    }
                    IconButton(onClick = { panel = Panel.AUDIO; poke() }) { Icon(Icons.Filled.Audiotrack, stringResource(R.string.p_audio), tint = Color.White) }
                    IconButton(onClick = { panel = Panel.SUBS; poke() }) { Icon(Icons.Filled.ClosedCaption, stringResource(R.string.p_subs), tint = Color.White) }
                    Box {
                        var more by remember { mutableStateOf(false) }
                        IconButton(onClick = { more = true; poke() }) { Icon(Icons.Filled.MoreVert, null, tint = Color.White) }
                        DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.p_speed)) }, leadingIcon = { Icon(Icons.Filled.Speed, null) }, onClick = { more = false; panel = Panel.SPEED })
                            DropdownMenuItem(text = { Text(stringResource(R.string.p_sub_style)) }, leadingIcon = { Icon(Icons.Filled.ClosedCaption, null) }, onClick = { more = false; panel = Panel.STYLE })
                            DropdownMenuItem(text = { Text(stringResource(R.string.p_sleep)) }, leadingIcon = { Icon(Icons.Filled.Bedtime, null) }, onClick = { more = false; panel = Panel.SLEEP })
                            DropdownMenuItem(text = { Text(stringResource(R.string.p_info)) }, leadingIcon = { Icon(Icons.Filled.Info, null) }, onClick = { more = false; panel = Panel.INFO })
                            DropdownMenuItem(text = { Text(stringResource(R.string.eq_title)) }, leadingIcon = { Icon(Icons.Filled.Tune, null) }, onClick = { more = false; panel = Panel.EQ })
                            if (a.audioOnly) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.lyr_file)) }, leadingIcon = { Icon(Icons.Filled.Lyrics, null) }, onClick = { more = false; pickLyrics.launch(arrayOf("*/*")) })
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.m_fade)) },
                                    leadingIcon = { Icon(Icons.Filled.BlurOn, null) },
                                    trailingIcon = { androidx.compose.material3.Checkbox(checked = a.fade, onCheckedChange = null) },
                                    onClick = { more = false; a.toggleFade() },
                                )
                            }
                            if (!a.audioOnly) DropdownMenuItem(
                                text = { Text(stringResource(R.string.p_bg_video)) },
                                leadingIcon = { Icon(Icons.Filled.Headphones, null) },
                                trailingIcon = { androidx.compose.material3.Checkbox(checked = a.bgVideo, onCheckedChange = null) },
                                onClick = { more = false; a.toggleBgVideo() },
                            )
                        }
                    }
                }

                // Centre: previous, −10, play, +10, next
                Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    CtrlButton(Icons.Filled.SkipPrevious, a.hasPrev) { a.previous(); poke() }
                    CtrlButton(Icons.Filled.Replay10) { a.seekBy(-10_000); poke() }
                    IconButton(
                        onClick = { a.togglePlay(); poke() },
                        modifier = Modifier.size(72.dp).clip(CircleShape).background(Neon.brush),
                    ) { Icon(if (a.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(42.dp)) }
                    CtrlButton(Icons.Filled.Forward10) { a.seekBy(10_000); poke() }
                    CtrlButton(Icons.Filled.SkipNext, a.hasNext) { a.next(); poke() }
                }

                // Bottom: time bar and quick buttons
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    var dragging by remember { mutableStateOf<Float?>(null) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(fmtTime(dragging?.toLong() ?: a.position), color = Color.White, fontSize = 12.sp)
                        Slider(
                            value = (dragging ?: a.position.toFloat()).coerceIn(0f, a.duration.toFloat().coerceAtLeast(1f)),
                            onValueChange = { dragging = it; poke() },
                            onValueChangeFinished = { dragging?.let { a.player.seekTo(it.toLong()) }; dragging = null },
                            valueRange = 0f..a.duration.toFloat().coerceAtLeast(1f),
                            colors = SliderDefaults.colors(thumbColor = Neon.Cyan, activeTrackColor = Neon.Violet, inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        )
                        Text(fmtTime(a.duration), color = Color.White, fontSize = 12.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { a.locked = true; controls = false; showOsd(Icons.Filled.Lock, "") }) { Icon(Icons.Filled.LockOpen, stringResource(R.string.p_lock), tint = Color.White) }
                        TextButton(onClick = { a.cycleResize(); poke(); }) {
                            Icon(Icons.Filled.AspectRatio, null, tint = Color.White)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(a.resize.label), color = Color.White)
                        }
                        if (a.audioOnly) {
                            IconButton(onClick = { a.toggleShuffle(); poke() }) { Icon(Icons.Filled.Shuffle, stringResource(R.string.m_shuffle), tint = if (a.shuffle) Neon.Cyan else Color.White) }
                            IconButton(onClick = { a.cycleRepeat(); poke() }) {
                                Icon(
                                    if (a.repeat == androidx.media3.common.Player.REPEAT_MODE_ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                                    stringResource(R.string.m_repeat),
                                    tint = if (a.repeat != androidx.media3.common.Player.REPEAT_MODE_OFF) Neon.Cyan else Color.White,
                                )
                            }
                            IconButton(onClick = { a.toggleLyrics(); poke() }) { Icon(Icons.Filled.Lyrics, stringResource(R.string.lyr_title), tint = if (a.showLyrics) Neon.Cyan else Color.White) }
                        } else IconButton(onClick = { a.cycleOrientation(); poke() }) { Icon(Icons.Filled.ScreenRotation, null, tint = if (a.orientationLock == 0) Color.White else Neon.Cyan) }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { panel = Panel.SPEED; poke() }) { Text("${fmtSpeed(a.speed)}×", color = if (a.speed != 1f) Neon.Cyan else Color.White) }
                        if (a.sleepAt != 0L) Icon(Icons.Filled.Bedtime, null, tint = Neon.Cyan, modifier = Modifier.padding(horizontal = 6.dp))
                        IconButton(onClick = { a.enterPip() }) { Icon(Icons.Filled.PictureInPictureAlt, stringResource(R.string.p_pip), tint = Color.White) }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------ panels
    val close = { panel = Panel.NONE; poke() }
    when (panel) {
        Panel.NONE -> {}
        Panel.EQ -> EqualizerDialog(a, close)
        Panel.CHANNELS -> ChannelsDialog(a, close)
        Panel.AUDIO -> TrackDialog(a, C.TRACK_TYPE_AUDIO, close)
        Panel.SUBS -> SubtitleDialog(a, close, onStyle = { panel = Panel.STYLE }, onOnline = { panel = Panel.ONLINE })
        Panel.SPEED -> SpeedDialog(a, close)
        Panel.STYLE -> SubtitleStyleDialog(a, close)
        Panel.SLEEP -> SleepDialog(a, close)
        Panel.ONLINE -> OnlineSubsDialog(a, close)
        Panel.INFO -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.p_info)) },
            text = {
                Column {
                    Text(stringResource(R.string.p_info_video, a.videoFormat.ifBlank { "—" }))
                    Text(stringResource(R.string.p_info_decoder, a.decoderInfo.ifBlank { "—" }), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.p_info_audio, a.audioFormat.ifBlank { "—" }))
                    Text(stringResource(R.string.p_info_decoder, a.audioDecoder.ifBlank { "—" }), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/** Now / next on the current channel, refreshed every half minute. */
@Composable
private fun EpgLine(a: PlayerActivity) {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); tick++ } }
    val (now, next) = remember(a.channelIdx, tick) { com.sdm.plus.player.Epg.nowNext(a.currentUrl()) }
    val hm = remember { java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()) }
    if (now == null && next == null) return
    Text(
        listOfNotNull(
            now?.let { "▶ ${it.title} (${hm.format(java.util.Date(it.start))}–${hm.format(java.util.Date(it.stop))})" },
            next?.let { "⏭ ${hm.format(java.util.Date(it.start))} ${it.title}" },
        ).joinToString("   "),
        color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** The channels of the list, the current one marked; tap to switch without leaving the player. */
@Composable
private fun ChannelsDialog(a: PlayerActivity, close: () -> Unit) {
    val names = a.channelNames
    val state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = (a.channelIdx - 3).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.iptv_channels)) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(state = state, modifier = Modifier.heightIn(max = 420.dp)) {
                items(names.size) { i ->
                    val cur = i == a.channelIdx
                    val (now, _) = remember(i) { com.sdm.plus.player.Epg.nowNext(a.itemUrl(i)) }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(if (cur) Neon.Violet.copy(alpha = 0.25f) else Color.Transparent)
                            .clickable { a.playChannel(i); close() }.padding(horizontal = 10.dp, vertical = 8.dp),
                    ) {
                        Text("${i + 1}. ${names[i]}", color = if (cur) Neon.Cyan else Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        now?.let { Text(it.title, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.ok)) } },
    )
}

private fun fmtSpeed(s: Float) = if (s % 1f == 0f) s.toInt().toString() else "%.2f".format(s).trimEnd('0')

@Composable
private fun CtrlButton(icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(52.dp)) {
        Icon(icon, null, tint = if (enabled) Color.White else Color.White.copy(alpha = 0.3f), modifier = Modifier.size(34.dp))
    }
}

// ================================================================ tracks

private fun trackName(f: androidx.media3.common.Format, n: Int): String {
    val lang = f.language?.let { java.util.Locale.forLanguageTag(it).displayLanguage.takeIf { d -> d.isNotBlank() } ?: it }
    val parts = listOfNotNull(
        f.label ?: lang,
        if (f.label != null && lang != null && !f.label!!.contains(lang)) lang else null,
        f.sampleMimeType?.substringAfter('/')?.uppercase()?.takeIf { f.channelCount > 0 },
        if (f.channelCount > 0) "${f.channelCount}ch" else null,
    )
    return parts.joinToString(" • ").ifBlank { "#$n" }
}

@Composable
private fun TrackDialog(a: PlayerActivity, type: Int, onClose: () -> Unit) {
    val groups = a.tracks.groups.filter { it.type == type }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.p_audio)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                if (groups.isEmpty()) item { Text(stringResource(R.string.p_none_found)) }
                var n = 0
                groups.forEach { g ->
                    for (k in 0 until g.length) {
                        n++
                        val num = n
                        item {
                            TrackRow(trackName(g.getTrackFormat(k), num), g.isTrackSelected(k), g.isTrackSupported(k)) {
                                a.selectAudio(g, k); onClose()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun TrackRow(name: String, selected: Boolean, supported: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected = selected, onClick = onClick)
        Column {
            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (!supported) Text(stringResource(R.string.p_track_unsupported), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun SubtitleDialog(a: PlayerActivity, onClose: () -> Unit, onStyle: () -> Unit, onOnline: () -> Unit) {
    val groups = a.tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }
    val off = groups.none { g -> (0 until g.length).any { g.isTrackSelected(it) } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { a.addSubtitleFromUri(uri); onClose() }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.p_subs)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                TrackRow(stringResource(R.string.p_sub_off), off, true) { a.selectText(null, 0); onClose() }
                var n = 0
                groups.forEach { g: Tracks.Group ->
                    for (k in 0 until g.length) {
                        n++
                        TrackRow(trackName(g.getTrackFormat(k), n), g.isTrackSelected(k), g.isTrackSupported(k)) { a.selectText(g, k); onClose() }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.p_sub_file)) }
                    Button(onClick = onOnline) { Text(stringResource(R.string.p_sub_online)) }
                }
                Spacer(Modifier.height(10.dp))
                // Delay: move the subtitles earlier/later (for subtitle files, not ones inside the video).
                Text(stringResource(R.string.p_sub_delay), style = MaterialTheme.typography.titleSmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { a.changeDelay(-500) }) { Text("−0.5s") }
                    TextButton(onClick = { a.changeDelay(-100) }) { Text("−0.1") }
                    Text("%+.1fs".format(a.subDelayMs / 1000f), color = if (a.subDelayMs != 0L) Neon.Cyan else MaterialTheme.colorScheme.onSurface)
                    TextButton(onClick = { a.changeDelay(100) }) { Text("+0.1") }
                    TextButton(onClick = { a.changeDelay(500) }) { Text("+0.5s") }
                }
                if (a.subDelayMs != 0L) TextButton(onClick = { a.resetDelay() }) { Text(stringResource(R.string.p_reset)) }
                Text(stringResource(R.string.p_sub_delay_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onStyle) { Text(stringResource(R.string.p_sub_style)) } },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}

// ================================================================ speed, sleep

@Composable
private fun SpeedDialog(a: PlayerActivity, onClose: () -> Unit) {
    val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.p_speed) + " • ${fmtSpeed(a.speed)}×") },
        text = {
            Column {
                Slider(
                    value = a.speed, onValueChange = { a.setSpeedTo((it * 20).roundToInt() / 20f) },
                    valueRange = 0.25f..3f,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    speeds.forEach { s ->
                        FilterChip(selected = a.speed == s, onClick = { a.setSpeedTo(s) }, label = { Text("${fmtSpeed(s)}×") })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun SleepDialog(a: PlayerActivity, onClose: () -> Unit) {
    val opts = listOf(0 to R.string.p_sleep_off, 15 to 0, 30 to 0, 45 to 0, 60 to 0, 90 to 0, -1 to R.string.p_sleep_end)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.p_sleep)) },
        text = {
            Column {
                if (a.sleepAt > 0) {
                    Text(
                        stringResource(R.string.p_sleep_left, fmtTime(a.sleepAt - System.currentTimeMillis())),
                        color = Neon.Cyan,
                    )
                }
                opts.forEach { (m, res) ->
                    Text(
                        if (res != 0) stringResource(res) else stringResource(R.string.schedule_in_min, m),
                        modifier = Modifier.fillMaxWidth().clickable { a.setSleep(m); onClose() }.padding(vertical = 10.dp),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

// ================================================================ subtitle look

private val textColors = listOf(AColor.WHITE, 0xFFFFEB3B.toInt(), 0xFF00E5FF.toInt(), 0xFF76FF03.toInt(), 0xFFFF80AB.toInt(), 0xFFFF9800.toInt(), AColor.BLACK)
private val bgColors = listOf(AColor.TRANSPARENT, 0x66000000, 0x99000000.toInt(), 0xDD000000.toInt(), 0x99FFFFFF.toInt(), 0x991A237E.toInt())
private val edgeColors = listOf(AColor.BLACK, AColor.WHITE, 0xFF1A237E.toInt(), 0xFFB71C1C.toInt(), 0xFF9B5CFF.toInt())

@Composable
private fun SubtitleStyleDialog(a: PlayerActivity, onClose: () -> Unit) {
    val p = a.prefs
    var size by remember { mutableFloatStateOf(p.subSize) }
    var color by remember { mutableIntStateOf(p.subColor) }
    var bg by remember { mutableIntStateOf(p.subBgColor) }
    var edge by remember { mutableIntStateOf(p.subEdge) }
    var edgeColor by remember { mutableIntStateOf(p.subEdgeColor) }
    var font by remember { mutableIntStateOf(p.subFont) }
    var bottom by remember { mutableFloatStateOf(p.subBottom) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val fontFailed = stringResource(R.string.p_font_failed)

    fun apply() {
        p.subSize = size; p.subColor = color; p.subBgColor = bg; p.subEdge = edge
        p.subEdgeColor = edgeColor; p.subFont = font; p.subBottom = bottom
        a.applySubtitleStyle()
    }
    val pickFont = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            p.customFontFile.parentFile?.mkdirs()
            ctx.contentResolver.openInputStream(uri)!!.use { i -> p.customFontFile.outputStream().use { i.copyTo(it) } }
            android.graphics.Typeface.createFromFile(p.customFontFile)
        }.isSuccess
        if (ok) { font = 9; apply() } else Toast.makeText(ctx, fontFailed, Toast.LENGTH_LONG).show()
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.p_sub_style)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // Live preview on the picture behind, and a sample here.
                Box(
                    Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF3A4A5A)),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        factory = { c -> android.widget.TextView(c).apply { gravity = android.view.Gravity.CENTER } },
                        update = { tv ->
                            tv.text = "مرحباً — Hello"
                            tv.textSize = size * 0.9f
                            tv.setTextColor(color)
                            tv.typeface = p.typeface()
                            tv.setBackgroundColor(bg)
                            tv.setPadding(16, 4, 16, 4)
                            when (edge) {
                                CaptionStyleCompat.EDGE_TYPE_OUTLINE -> tv.setShadowLayer(6f, 0f, 0f, edgeColor)
                                CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW -> tv.setShadowLayer(4f, 4f, 4f, edgeColor)
                                CaptionStyleCompat.EDGE_TYPE_RAISED -> tv.setShadowLayer(2f, -2f, -2f, edgeColor)
                                CaptionStyleCompat.EDGE_TYPE_DEPRESSED -> tv.setShadowLayer(2f, 2f, 2f, edgeColor)
                                else -> tv.setShadowLayer(0f, 0f, 0f, 0)
                            }
                        },
                    )
                }
                Label(stringResource(R.string.p_size, size.roundToInt()))
                Slider(value = size, onValueChange = { size = it; apply() }, valueRange = 12f..44f)

                Label(stringResource(R.string.p_font))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to R.string.p_font_default, 1 to R.string.p_font_bold, 4 to R.string.p_font_condensed, 2 to R.string.p_font_serif, 3 to R.string.p_font_mono)
                        .forEach { (k, res) -> FilterChip(selected = font == k, onClick = { font = k; apply() }, label = { Text(stringResource(res)) }) }
                    FilterChip(
                        selected = font == 9,
                        onClick = { if (p.customFontFile.exists() && font != 9) { font = 9; apply() } else pickFont.launch(arrayOf("*/*")) },
                        label = { Text(stringResource(R.string.p_font_file)) },
                    )
                }

                Label(stringResource(R.string.p_text_color))
                Swatches(textColors, color) { color = it; apply() }

                Label(stringResource(R.string.p_bg_color))
                Swatches(bgColors, bg) { bg = it; apply() }

                Label(stringResource(R.string.p_edge))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        CaptionStyleCompat.EDGE_TYPE_NONE to R.string.p_edge_none,
                        CaptionStyleCompat.EDGE_TYPE_OUTLINE to R.string.p_edge_outline,
                        CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW to R.string.p_edge_shadow,
                        CaptionStyleCompat.EDGE_TYPE_RAISED to R.string.p_edge_raised,
                        CaptionStyleCompat.EDGE_TYPE_DEPRESSED to R.string.p_edge_depressed,
                    ).forEach { (k, res) -> FilterChip(selected = edge == k, onClick = { edge = k; apply() }, label = { Text(stringResource(res)) }) }
                }
                if (edge != CaptionStyleCompat.EDGE_TYPE_NONE) Swatches(edgeColors, edgeColor) { edgeColor = it; apply() }

                Label(stringResource(R.string.p_position))
                Slider(value = bottom, onValueChange = { bottom = it; apply() }, valueRange = 0f..0.35f)

                TextButton(onClick = {
                    size = 20f; color = AColor.WHITE; bg = AColor.TRANSPARENT; edge = CaptionStyleCompat.EDGE_TYPE_OUTLINE
                    edgeColor = AColor.BLACK; font = 1; bottom = 0.08f; apply()
                }) { Text(stringResource(R.string.p_reset)) }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun Label(t: String) {
    Text(t, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
private fun Swatches(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        colors.forEach { c ->
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (c == AColor.TRANSPARENT) Color.DarkGray else Color(c))
                    .border(if (c == selected) 3.dp else 1.dp, if (c == selected) Neon.Cyan else Color.Gray, CircleShape)
                    .clickable { onPick(c) },
                contentAlignment = Alignment.Center,
            ) { if (c == AColor.TRANSPARENT) Text("⊘", color = Color.White) }
        }
    }
}

// ================================================================ online subtitles

@Composable
private fun OnlineSubsDialog(a: PlayerActivity, onClose: () -> Unit) {
    val p = a.prefs
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val search = remember { SubSearch(p) }
    var query by remember { mutableStateOf(a.searchName()) }
    var busy by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<SubSearch.Hit>?>(null) }
    var errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var error by remember { mutableStateOf<String?>(null) }
    var setup by remember { mutableStateOf(!search.hasAnyKey()) }
    var ssKey by remember { mutableStateOf(p.ssKey) }
    var sdlKey by remember { mutableStateOf(p.sdlKey) }
    var osKey by remember { mutableStateOf(p.osApiKey) }
    var user by remember { mutableStateOf(p.osUser) }
    var pass by remember { mutableStateOf(p.osPass) }
    var langs by remember { mutableStateOf(p.subLangs) }
    var filter by remember { mutableStateOf<String?>(null) } // site shown, null = all
    val needKeyMsg = stringResource(R.string.p_os_need_key)

    fun open(url: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun run() {
        busy = true; error = null; errors = emptyMap()
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { search.search(query) } }
            busy = false
            r.onSuccess { results = it.hits; errors = it.errors; filter = null }
                .onFailure { if (it is SubSearch.NoKeys) { setup = true; error = needKeyMsg } else error = it.message }
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.p_sub_online)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (setup) {
                    Text(stringResource(R.string.p_keys_hint), style = MaterialTheme.typography.bodySmall)

                    KeySection("SubSource", stringResource(R.string.p_ss_hint), "https://subsource.net", ::open)
                    OutlinedTextField(ssKey, { ssKey = it }, label = { Text("SubSource API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    KeyPreview(ssKey)

                    KeySection("SubDL", stringResource(R.string.p_sdl_hint), "https://subdl.com", ::open)
                    OutlinedTextField(sdlKey, { sdlKey = it }, label = { Text("SubDL API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    KeyPreview(sdlKey)

                    KeySection("OpenSubtitles", stringResource(R.string.p_os_setup), "https://www.opensubtitles.com/en/consumers", ::open)
                    OutlinedTextField(osKey, { osKey = it }, label = { Text("OpenSubtitles API key") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    KeyPreview(osKey)
                    OutlinedTextField(user, { user = it }, label = { Text(stringResource(R.string.p_os_user)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        pass, { pass = it }, label = { Text(stringResource(R.string.p_os_pass)) }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    OutlinedTextField(langs, { langs = it }, label = { Text(stringResource(R.string.p_os_langs)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Button(enabled = ssKey.isNotBlank() || sdlKey.isNotBlank() || osKey.isNotBlank(), onClick = {
                        if (user != p.osUser || pass != p.osPass || osKey != p.osApiKey) p.osToken = ""
                        p.ssKey = ssKey; p.sdlKey = sdlKey; p.osApiKey = osKey
                        p.osUser = user; p.osPass = pass; p.subLangs = langs
                        setup = false; run()
                    }) { Text(stringResource(R.string.p_os_save)) }
                } else {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.p_os_search)) },
                        keyboardOptions = KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { run() }),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(enabled = !busy && query.isNotBlank(), onClick = { run() }) { Text(stringResource(R.string.p_os_search)) }
                        TextButton(onClick = { setup = true }) { Text(stringResource(R.string.p_os_account)) }
                    }
                    if (busy) CircularProgressIndicator(Modifier.padding(12.dp))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    val eKey = stringResource(R.string.p_err_key)
                    val eBlocked = stringResource(R.string.p_err_blocked)
                    val eLimit = stringResource(R.string.p_err_limit)
                    val eTimeout = stringResource(R.string.p_err_timeout)
                    val eMasked = stringResource(R.string.p_err_masked)
                    errors.forEach { (site, msg) ->
                        val text = when (msg) {
                            "KEY" -> eKey
                            "BLOCKED" -> eBlocked
                            "LIMIT" -> eLimit
                            "TIMEOUT" -> eTimeout
                            "MASKED" -> eMasked
                            else -> msg
                        }
                        Text("$site: $text", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    results?.let { all ->
                        val sites = all.map { it.source }.distinct()
                        if (sites.size > 1) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text(stringResource(R.string.p_all) + " (${all.size})") })
                                sites.forEach { s ->
                                    FilterChip(selected = filter == s, onClick = { filter = s }, label = { Text("$s (${all.count { it.source == s }})") })
                                }
                            }
                        }
                        val list = all.filter { filter == null || it.source == filter }
                        if (list.isEmpty() && !busy) Text(stringResource(R.string.p_none_found), modifier = Modifier.padding(top = 8.dp))
                        list.take(120).forEach { h ->
                            Column(
                                Modifier.fillMaxWidth().clickable(enabled = !busy) {
                                    busy = true; error = null
                                    scope.launch {
                                        val f = withContext(Dispatchers.IO) { runCatching { search.download(h, File(ctx.filesDir, "subs")) } }
                                        busy = false
                                        f.onSuccess { file -> a.addSubtitle(SubSrc(Uri.fromFile(file).toString(), file.name)); onClose() }
                                            .onFailure { error = h.source + ": " + (it.message ?: "") }
                                    }
                                }.padding(vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        h.lang.uppercase(),
                                        color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier.clip(RoundedCornerShape(6.dp))
                                            .background(if (h.lang == "ar") Neon.Violet else Color.Gray).padding(horizontal = 6.dp, vertical = 1.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(h.source, style = MaterialTheme.typography.labelSmall, color = Neon.Cyan)
                                }
                                Text(h.name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                                if (h.info.isNotBlank()) Text(h.info, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Start and end of the saved key and its length, to compare with the key shown on the site. */
@Composable
private fun KeyPreview(raw: String) {
    val k = raw.filterNot { it.isWhitespace() || it in '\u200B'..'\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' || it == '\uFEFF' }
    if (k.isEmpty()) return
    val shown = if (k.length > 16) k.take(8) + "\u2026" + k.takeLast(8) else k
    val bad = k.contains("...") || k.contains('\u2026')
    Text(
        (if (bad) stringResource(R.string.p_err_masked) + "  " else "") + "\u2066" + shown + "\u2069 \u2022 " + k.length,
        style = MaterialTheme.typography.labelSmall,
        color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun KeySection(site: String, hint: String, url: String, open: (String) -> Unit) {
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(site, style = MaterialTheme.typography.titleSmall, color = Neon.Cyan, modifier = Modifier.weight(1f))
        TextButton(onClick = { open(url) }) { Text(stringResource(R.string.p_get_key)) }
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ================================================================ lyrics

/** The current line big and bright, the lines around it dim; moves with the song. */
@Composable
private fun LyricsView(lines: List<com.sdm.plus.player.Lyrics.Line>, positionMs: Long, modifier: Modifier = Modifier) {
    val idx = lines.indexOfLast { it.timeMs <= positionMs + 250 }.coerceAtLeast(0)
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color.Black.copy(alpha = 0.35f))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        for (k in idx - 2..idx + 2) {
            val l = lines.getOrNull(k) ?: continue
            if (l.text.isBlank() && k != idx) continue
            val now = k == idx
            Text(
                l.text.ifBlank { "♪" },
                color = if (now) Color.White else Color.White.copy(alpha = 0.45f),
                fontSize = if (now) 21.sp else 15.sp,
                fontWeight = if (now) FontWeight.Bold else FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.padding(vertical = 3.dp),
            )
        }
    }
}

// ================================================================ equalizer

@Composable
private fun EqualizerDialog(a: PlayerActivity, onClose: () -> Unit) {
    LaunchedEffect(Unit) { a.ensureEq() }
    val e = a.eq
    var levels by remember { mutableStateOf(e?.let { eq -> (0 until eq.numberOfBands).map { eq.getBandLevel(it.toShort()).toFloat() } }.orEmpty()) }
    var preset by remember { mutableIntStateOf(a.prefs.eqPreset) }
    var bass by remember { mutableFloatStateOf(a.prefs.bass.toFloat()) }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.eq_title), modifier = Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = a.eqOn, onCheckedChange = { a.setEqEnabled(it) })
            }
        },
        text = {
            if (e == null) Text(stringResource(R.string.eq_unsupported))
            else Column(Modifier.verticalScroll(rememberScrollState())) {
                // Ready-made sounds from the phone (Normal, Pop, Rock, Jazz …)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (i in 0 until e.numberOfPresets) {
                        FilterChip(selected = preset == i, onClick = {
                            runCatching { e.usePreset(i.toShort()) }
                            preset = i; a.prefs.eqPreset = i
                            levels = (0 until e.numberOfBands).map { e.getBandLevel(it.toShort()).toFloat() }
                            if (!a.eqOn) a.setEqEnabled(true)
                        }, label = { Text(e.getPresetName(i.toShort())) })
                    }
                }
                val range = e.bandLevelRange
                val lo = range[0].toFloat(); val hi = range[1].toFloat()
                levels.forEachIndexed { i, v ->
                    val hz = e.getCenterFreq(i.toShort()) / 1000
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (hz >= 1000) "${hz / 1000}k" else "$hz", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(44.dp))
                        Slider(
                            value = v, valueRange = lo..hi, modifier = Modifier.weight(1f),
                            onValueChange = { nv ->
                                levels = levels.toMutableList().also { it[i] = nv }
                                runCatching { e.setBandLevel(i.toShort(), nv.toInt().toShort()) }
                                preset = -1
                                if (!a.eqOn) a.setEqEnabled(true)
                            },
                            onValueChangeFinished = { a.saveEqLevels() },
                        )
                        Text("%+d".format((v / 100).roundToInt()), style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(30.dp))
                    }
                }
                val b = a.bassBoost
                if (b != null && b.strengthSupported) {
                    Text(stringResource(R.string.eq_bass), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Slider(value = bass, valueRange = 0f..1000f, onValueChange = { nv ->
                        bass = nv
                        runCatching { b.setStrength(nv.toInt().toShort()); b.enabled = a.eqOn && nv > 0 }
                    }, onValueChangeFinished = { a.prefs.bass = bass.toInt() })
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}
