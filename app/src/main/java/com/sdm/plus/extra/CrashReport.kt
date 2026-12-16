package com.sdm.plus.extra

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sdm.plus.BuildConfig
import com.sdm.plus.R
import java.io.File

/**
 * When the app stops by an error, the error is kept; the next start shows it with Copy / Share,
 * so it can be sent to the developer and fixed exactly.
 */
object CrashReport {
    private fun file(ctx: Context) = File(ctx.filesDir, "last-crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                val text = buildString {
                    append("SDM+ ").append(BuildConfig.VERSION_NAME).append(" (").append(BuildConfig.BUILD_NUMBER).append(")\n")
                    append("Android ").append(Build.VERSION.RELEASE).append(" • ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
                    append("Thread: ").append(thread.name).append("\n\n")
                    append(e.stackTraceToString().take(12_000))
                }
                file(app).writeText(text)
            }
            previous?.uncaughtException(thread, e)
        }
    }

    fun take(ctx: Context): String? = file(ctx).takeIf { it.exists() }?.let { f -> runCatching { f.readText() }.getOrNull().also { f.delete() } }
}

@Composable
fun CrashReportDialog() {
    val ctx = LocalContext.current
    var text by remember { mutableStateOf(CrashReport.take(ctx)) }
    val t = text ?: return
    AlertDialog(
        onDismissRequest = { text = null },
        title = { Text(stringResource(R.string.crash_title)) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(stringResource(R.string.crash_hint), style = MaterialTheme.typography.bodySmall)
                SelectionContainer {
                    Text(
                        t, fontSize = 11.sp,
                        modifier = Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("SDM+ crash", t))
                runCatching {
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, t), null)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                text = null
            }) { Text(stringResource(R.string.crash_share)) }
        },
        dismissButton = { TextButton(onClick = { text = null }) { Text(stringResource(R.string.cancel)) } },
    )
}
