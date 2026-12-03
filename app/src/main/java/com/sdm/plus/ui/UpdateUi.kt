package com.sdm.plus.ui

import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.sdm.plus.App
import com.sdm.plus.R
import com.sdm.plus.engine.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/** What the update window shows. One shared state so Settings and the app start can both trigger it. */
object UpdateCtl {
    sealed interface S
    data object Checking : S
    data object UpToDate : S
    data class Available(val r: Updater.Release) : S
    data class Downloading(val r: Updater.Release, val done: Long, val total: Long) : S
    data class Ready(val r: Updater.Release, val file: File) : S
    data class WrongKey(val r: Updater.Release) : S
    data class Error(val msg: String) : S

    var state by mutableStateOf<S?>(null)

    /** Set when the user taps "Check for updates" (so "up to date" and errors are shown too). */
    var manual by mutableStateOf(0)

    /** Set by the notification's "Update" button: check, download and install without asking again. */
    var installNow by mutableStateOf(0)
}

private const val CHECK_EVERY_MS = 12 * 60 * 60 * 1000L

/** Lives in AppRoot: checks at start (twice a day at most) and on request, and shows the window. */
@Composable
fun UpdateHost() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    val settings = App.instance.settings

    var autoInstall by remember { mutableStateOf(false) }

    suspend fun check(manual: Boolean) {
        if (manual) UpdateCtl.state = UpdateCtl.Checking
        val r = withContext(Dispatchers.IO) { runCatching { Updater.check() } }
        settings.lastUpdateCheck = System.currentTimeMillis()
        r.onSuccess { rel ->
            UpdateCtl.state = when {
                rel != null && (manual || rel.build != settings.ignoredUpdate) -> UpdateCtl.Available(rel)
                manual -> UpdateCtl.UpToDate
                else -> null
            }
        }.onFailure { if (manual) UpdateCtl.state = UpdateCtl.Error(it.message ?: "") }
    }

    LaunchedEffect(Unit) {
        if (settings.autoUpdateCheck && System.currentTimeMillis() - settings.lastUpdateCheck > CHECK_EVERY_MS) check(false)
    }
    val manual = UpdateCtl.manual
    LaunchedEffect(manual) { if (manual > 0) check(true) }
    val installNow = UpdateCtl.installNow
    LaunchedEffect(installNow) {
        if (installNow > 0) { autoInstall = true; check(true) }
    }

    fun startDownload(r: Updater.Release) {
        job?.cancel()
        UpdateCtl.state = UpdateCtl.Downloading(r, 0, r.size)
        job = scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    runInterruptible {
                        Updater.download(context, r) { d, t ->
                            scope.launch(Dispatchers.Main) {
                                if (UpdateCtl.state is UpdateCtl.Downloading) UpdateCtl.state = UpdateCtl.Downloading(r, d, t)
                            }
                        }
                    }
                }
            }
            if (UpdateCtl.state !is UpdateCtl.Downloading) return@launch
            res.onSuccess { f ->
                UpdateCtl.state = if (Updater.sameKey(context, f)) UpdateCtl.Ready(r, f) else UpdateCtl.WrongKey(r)
                if (UpdateCtl.state is UpdateCtl.Ready) install(context, f)
            }.onFailure { UpdateCtl.state = UpdateCtl.Error(it.message ?: "") }
        }
    }

    val close = { job?.cancel(); UpdateCtl.state = null }
    when (val s = UpdateCtl.state) {
        null -> {}
        UpdateCtl.Checking -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.update_checking)) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {},
        )
        UpdateCtl.UpToDate -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.update_none)) },
            text = { Text(stringResource(R.string.update_current, Updater.currentBuild)) },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.ok)) } },
        )
        is UpdateCtl.Available -> if (autoInstall) {
            LaunchedEffect(s.r.build) { autoInstall = false; startDownload(s.r) }
        } else AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.update_available)) },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(s.r.name, style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.update_size, Formatter.formatShortFileSize(context, s.r.size)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (s.r.notes.isNotBlank()) Text(s.r.notes.trim(), style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { startDownload(s.r) }) { Text(stringResource(R.string.update_now)) } },
            dismissButton = {
                androidx.compose.foundation.layout.Row {
                    TextButton(onClick = {
                        settings.ignoredUpdate = s.r.build
                        com.sdm.plus.service.UpdateCheck.cancelNotification(context)
                        close()
                    }) { Text(stringResource(R.string.update_ignore)) }
                    TextButton(onClick = close) { Text(stringResource(R.string.update_later)) }
                }
            },
        )
        is UpdateCtl.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.update_downloading)) },
            text = {
                Column {
                    if (s.total > 0) LinearProgressIndicator(progress = { (s.done.toFloat() / s.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    else LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        Formatter.formatShortFileSize(context, s.done) +
                            (if (s.total > 0) " / " + Formatter.formatShortFileSize(context, s.total) else ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        is UpdateCtl.Ready -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.update_ready)) },
            text = { Text(stringResource(R.string.update_ready_hint)) },
            confirmButton = { TextButton(onClick = { install(context, s.file) }) { Text(stringResource(R.string.update_install)) } },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        is UpdateCtl.WrongKey -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.update_wrong_key_title)) },
            text = { Text(stringResource(R.string.update_wrong_key)) },
            confirmButton = {
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(s.r.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    close()
                }) { Text(stringResource(R.string.update_open_page)) }
            },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.cancel)) } },
        )
        is UpdateCtl.Error -> AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.update_failed)) },
            text = { Text(s.msg) },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/** Asks for "install apps" permission the first time, otherwise opens the installer. */
private fun install(context: android.content.Context, f: File) {
    if (!Updater.canInstall(context)) {
        Toast.makeText(context, R.string.update_allow_install, Toast.LENGTH_LONG).show()
        runCatching { context.startActivity(Updater.permissionIntent(context)) }
        return
    }
    runCatching { Updater.install(context, f) }
        .onFailure { Toast.makeText(context, it.message ?: "", Toast.LENGTH_LONG).show() }
}
