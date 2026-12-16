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
            .accept({ ext ->
                ext?.setMessageDelegate(messageDelegate, "sdm")
                captureExt = ext
                pendingPages.toList().forEach { (s, cb) -> runCatching { if (s.isOpen) attachPage(s, cb) } }
                pendingPages.clear()
            }, { _ -> })
    }

    @Volatile private var captureExt: WebExtension? = null
    private val pendingPages = mutableListOf<Pair<org.mozilla.geckoview.GeckoSession, (WebExtension.Port?) -> Unit>>()

    /**
     * A channel from the app to the page shown in [session] (reader view, etc.).
     * [onPort] gets the page's port each time a page connects (and null when it goes away).
     */
    fun attachPage(session: org.mozilla.geckoview.GeckoSession, onPort: (WebExtension.Port?) -> Unit) {
        val ext = captureExt ?: run { pendingPages += session to onPort; return }
        session.webExtensionController.setMessageDelegate(ext, object : WebExtension.MessageDelegate {
            override fun onConnect(port: WebExtension.Port) {
                port.setDelegate(object : WebExtension.PortDelegate {
                    override fun onPortMessage(message: Any, port: WebExtension.Port) {}
                    override fun onDisconnect(port: WebExtension.Port) { onPort(null) }
                })
                onPort(port)
            }
        }, "sdm-page")
    }

    // ------------------------------------------------------------------ add-ons from Mozilla Add-ons

    /** An add-on the user can install, switch on/off and set up (each has its own switch). */
    data class Addon(val key: String, val slug: String, val defaultId: String, val name: String)

    val ADDONS = listOf(
        Addon("ubo", "ublock-origin", "uBlock0@raymondhill.net", "uBlock Origin"),
        Addon("darkreader", "darkreader", "addon@darkreader.org", "Dark Reader"),
        Addon("sponsorblock", "sponsorblock", "sponsorBlocker@ajay.app", "SponsorBlock"),
        Addon("videospeed", "videospeed", "{7be2ba16-0f1e-4d93-9ebc-5164397477a9}", "Video Speed Controller"),
    )

    private fun idOf(ctx: Context, a: Addon): String =
        ctx.getSharedPreferences("addons", Context.MODE_PRIVATE).getString("id_" + a.key, null) ?: a.defaultId

    private fun find(ctx: Context, a: Addon, list: List<WebExtension>?): WebExtension? {
        val id = idOf(ctx, a)
        return list?.firstOrNull { it.id == id }
            ?: list?.firstOrNull { it.metaData.name?.contains(a.name, ignoreCase = true) == true }
    }

    fun addonState(ctx: Context, a: Addon, done: (UboState) -> Unit) {
        runtime(ctx).webExtensionController.list().accept({ list ->
            val ext = find(ctx, a, list)
            done(
                if (ext == null) UboState(false, false, null, null)
                else UboState(true, ext.metaData.enabled, ext.metaData.version, ext.metaData.optionsPageUrl)
            )
        }, { done(UboState(false, false, null, null)) })
    }

    fun installAddon(ctx: Context, a: Addon, done: (Boolean, String?) -> Unit) {
        runtime(ctx).webExtensionController.install("https://addons.mozilla.org/firefox/downloads/latest/${a.slug}/latest.xpi")
            .accept({ ext ->
                // Remember its real id (used to find it later).
                ext?.id?.let { ctx.getSharedPreferences("addons", Context.MODE_PRIVATE).edit().putString("id_" + a.key, it).apply() }
                done(ext != null, null)
            }, { e -> done(false, e?.message) })
    }

    fun setAddonEnabled(ctx: Context, a: Addon, on: Boolean, done: (Boolean) -> Unit) {
        val c = runtime(ctx).webExtensionController
        c.list().accept({ list ->
            val ext = find(ctx, a, list) ?: run { done(false); return@accept }
            val r = if (on) c.enable(ext, WebExtensionController.EnableSource.USER) else c.disable(ext, WebExtensionController.EnableSource.USER)
            r.accept({ done(true) }, { done(false) })
        }, { done(false) })
    }

    fun uninstallAddon(ctx: Context, a: Addon, done: (Boolean) -> Unit) {
        val c = runtime(ctx).webExtensionController
        c.list().accept({ list ->
            val ext = find(ctx, a, list) ?: run { done(true); return@accept }
            c.uninstall(ext).accept({ done(true) }, { done(false) })
        }, { done(false) })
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
                // Pinch-zoom on every site, also those that forbid it.
                .forceUserScalableEnabled(true)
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
