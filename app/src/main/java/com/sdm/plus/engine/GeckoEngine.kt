package com.sdm.plus.engine

import android.content.Context
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * The "SDM engine": Mozilla's Gecko (the engine inside Firefox), as a second browser engine
 * next to Android WebView. Only one runtime may exist per app, so it is created once.
 */
object GeckoEngine {

    @Volatile
    private var runtime: GeckoRuntime? = null

    /** Must be called on the main thread. */
    fun runtime(ctx: Context): GeckoRuntime {
        runtime?.let { return it }
        synchronized(this) {
            runtime?.let { return it }
            val blocking = ContentBlocking.Settings.Builder()
                // Firefox's own tracker/ad protection (strict) until uBlock Origin is added.
                .antiTracking(ContentBlocking.AntiTracking.STRICT)
                .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
                .build()
            val settings = GeckoRuntimeSettings.Builder()
                .contentBlocking(blocking)
                .consoleOutput(false)
                .build()
            return GeckoRuntime.create(ctx.applicationContext, settings).also { runtime = it }
        }
    }
}
