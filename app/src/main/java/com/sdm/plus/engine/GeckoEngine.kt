package com.sdm.plus.engine

import android.content.Context
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController
import org.mozilla.geckoview.GeckoResult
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

    // ------------------------------------------------------------------ uBlock Origin

    const val UBO_ID = "uBlock0@raymondhill.net"
    /** Official download from Mozilla Add-ons (always the newest version). */
    private const val UBO_XPI = "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"

    data class UboState(val installed: Boolean, val enabled: Boolean, val version: String?, val optionsUrl: String?)

    /** Current uBlock Origin state in the SDM engine. Main thread. */
    fun uboState(ctx: Context, done: (UboState) -> Unit) {
        runtime(ctx).webExtensionController.list().accept({ list ->
            val ext = list?.firstOrNull { it.id == UBO_ID }
            done(
                if (ext == null) UboState(false, false, null, null)
                else UboState(
                    true, ext.metaData.enabled, ext.metaData.version,
                    // Its settings page ("dashboard"), also when the add-on does not report it.
                    ext.metaData.optionsPageUrl ?: (ext.metaData.baseUrl.trimEnd('/') + "/dashboard.html"),
                )
            )
        }, { done(UboState(false, false, null, null)) })
    }

    /** Downloads and installs uBlock Origin from Mozilla Add-ons. Main thread. */
    fun installUbo(ctx: Context, done: (Boolean, String?) -> Unit) {
        runtime(ctx).webExtensionController.install(UBO_XPI)
            .accept({ ext -> done(ext != null, null) }, { e -> done(false, e?.message) })
    }

    /** Turns uBlock Origin on or off without uninstalling it. Main thread. */
    fun setUboEnabled(ctx: Context, on: Boolean, done: (Boolean) -> Unit) {
        val c = runtime(ctx).webExtensionController
        c.list().accept({ list ->
            val ext = list?.firstOrNull { it.id == UBO_ID }
            if (ext == null) { done(false); return@accept }
            val r = if (on) c.enable(ext, WebExtensionController.EnableSource.USER) else c.disable(ext, WebExtensionController.EnableSource.USER)
            r.accept({ done(true) }, { done(false) })
        }, { done(false) })
    }

    fun uninstallUbo(ctx: Context, done: (Boolean) -> Unit) {
        val c = runtime(ctx).webExtensionController
        c.list().accept({ list ->
            val ext = list?.firstOrNull { it.id == UBO_ID }
            if (ext == null) { done(true); return@accept }
            c.uninstall(ext).accept({ done(true) }, { done(false) })
        }, { done(false) })
    }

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
            // Extensions the user installs (uBlock Origin): accept Mozilla's install prompt.
            rt.webExtensionController.setPromptDelegate(object : WebExtensionController.PromptDelegate {
                override fun onInstallPromptRequest(
                    extension: WebExtension,
                    permissions: Array<String>,
                    origins: Array<String>,
                    dataCollectionPermissions: Array<String>,
                ): GeckoResult<WebExtension.PermissionPromptResponse> =
                    GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, false, false))
            })
            return rt
        }
    }
}
