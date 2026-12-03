package com.sdm.plus.ui

import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.widget.ImageView
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import com.sdm.plus.R

/** The moving neon "+SDM" logo (transparent background, plays in a loop). */
@Composable
fun AnimatedLogo(modifier: Modifier = Modifier) {
    val desc = stringResource(R.string.app_name)
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ImageView(ctx).apply {
                contentDescription = desc
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                val d = runCatching { ImageDecoder.decodeDrawable(ImageDecoder.createSource(ctx.resources, R.raw.sdm_logo)) }.getOrNull()
                setImageDrawable(d)
                (d as? AnimatedImageDrawable)?.apply { repeatCount = AnimatedImageDrawable.REPEAT_INFINITE; start() }
            }
        },
    )
}
