package com.sdm.plus.engine

import android.content.Context
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.json.JSONObject

/**
 * The "SDM engine": Mozilla's Gecko (the engine inside Firefox), as a second browser engine
 * next to Android WebView. Only one runtime may exist per app, so it is created once.
 */
object GeckoEngine {

    /**
     * Built-in extension that finds video/subtitle files and the sign-in each page used
     * (assets/sdm-ext). It talks to the app over a native port named "sdm".
     */
    private fun installCapture(rt: GeckoRuntime) {
        val portDelegate = object : WebExtension.PortDelegate {
            override fun onPortMessage(message: Any, port: WebExtension.Port) {
                if (message is JSONObject) runCatching { GeckoCapture.onMessage(message) }
            }
        }
        val messageDelegate = object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                port.setDelegate(portDelegate)
            }
        }
        rt.webExtensionController
            .ensureBuiltIn("resource://android/assets/sdm-ext/", "capture@sdm.plus")
            .accept({ ext -> ext?.setMessageDelegate(messageDelegate, "sdm") }, { _ -> })
    }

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
            val rt = GeckoRuntime.create(ctx.applicationContext, settings)
            runtime = rt
            installCapture(rt)
            return rt
        }
    }
}
