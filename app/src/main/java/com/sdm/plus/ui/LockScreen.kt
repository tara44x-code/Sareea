package com.sdm.plus.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sdm.plus.R

/** Covers the whole app until the fingerprint / screen lock is confirmed. */
@Composable
fun LockScreen(onUnlock: () -> Unit) {
    val context = LocalContext.current
    BackHandler { (context as? Activity)?.moveTaskToBack(true) }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            // Swallow taps so nothing underneath can be pressed.
            .clickable(remember { MutableInteractionSource() }, indication = null) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            stringResource(R.string.app_name),
            style = MaterialTheme.typography.headlineMedium.copy(brush = Neon.brush, fontWeight = FontWeight.Black),
        )
        Spacer(Modifier.height(32.dp))
        Icon(
            Icons.Filled.Fingerprint, stringResource(R.string.lock_unlock),
            tint = Neon.Cyan,
            modifier = Modifier.size(88.dp).clickable { onUnlock() },
        )
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.lock_unlock), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
