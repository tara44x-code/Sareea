package com.sdm.plus.data

import android.content.Context

class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Connections per file (1..32). */
    var connections: Int
        get() = p.getInt("connections", 16)
        set(v) = p.edit().putInt("connections", v.coerceIn(1, 32)).apply()

    /** How many downloads run at the same time; the rest wait in the queue. */
    var maxParallel: Int
        get() = p.getInt("maxParallel", 3)
        set(v) = p.edit().putInt("maxParallel", v.coerceIn(1, 5)).apply()

    /** Global speed limit in KB/s, 0 = unlimited. */
    var speedLimitKBps: Int
        get() = p.getInt("speedLimit", 0)
        set(v) = p.edit().putInt("speedLimit", v.coerceAtLeast(0)).apply()

    var sortByType: Boolean
        get() = p.getBoolean("sortByType", true)
        set(v) = p.edit().putBoolean("sortByType", v).apply()

    var watchClipboard: Boolean
        get() = p.getBoolean("watchClipboard", true)
        set(v) = p.edit().putBoolean("watchClipboard", v).apply()

    /** Only download over Wi-Fi (or any unmetered network). */
    var wifiOnly: Boolean
        get() = p.getBoolean("wifiOnly", false)
        set(v) = p.edit().putBoolean("wifiOnly", v).apply()

    /** Torrents only over Wi-Fi, even when [wifiOnly] is off. */
    var torrentWifiOnly: Boolean
        get() = p.getBoolean("torrentWifiOnly", true)
        set(v) = p.edit().putBoolean("torrentWifiOnly", v).apply()

    var lastEngineUpdate: Long
        get() = p.getLong("lastEngineUpdate", 0)
        set(v) = p.edit().putLong("lastEngineUpdate", v).apply()

    var homePage: String
        get() = p.getString("homePage", "https://www.google.com") ?: "https://www.google.com"
        set(v) = p.edit().putString("homePage", v).apply()

    /** Download Arabic/English subtitles with videos (embedded in the file). */
    var subtitles: Boolean
        get() = p.getBoolean("subtitles", false)
        set(v) = p.edit().putBoolean("subtitles", v).apply()

    /** Resume failed downloads automatically when the internet comes back. */
    var autoResume: Boolean
        get() = p.getBoolean("autoResume", true)
        set(v) = p.edit().putBoolean("autoResume", v).apply()

    /** Add public trackers to every torrent to find more peers. */
    var extraTrackers: Boolean
        get() = p.getBoolean("extraTrackers", true)
        set(v) = p.edit().putBoolean("extraTrackers", v).apply()

    /** Built-in browser: block ads and trackers. */
    var adBlock: Boolean
        get() = p.getBoolean("adBlock", true)
        set(v) = p.edit().putBoolean("adBlock", v).apply()

    /** Built-in browser: stop pop-ups and pop-unders. */
    var popupBlock: Boolean
        get() = p.getBoolean("popupBlock", true)
        set(v) = p.edit().putBoolean("popupBlock", v).apply()

    /** Sites where the ad blocker is turned off. */
    var adAllowList: Set<String>
        get() = p.getStringSet("adAllowList", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("adAllowList", v).apply()

    /** Update yt-dlp automatically once a day. */
    var autoUpdateEngine: Boolean
        get() = p.getBoolean("autoUpdateEngine", true)
        set(v) = p.edit().putBoolean("autoUpdateEngine", v).apply()

    /** Built-in browser shows the desktop version of sites. */
    var desktopMode: Boolean
        get() = p.getBoolean("desktopMode", false)
        set(v) = p.edit().putBoolean("desktopMode", v).apply()

    /** Built-in browser darkens sites that have no dark theme. */
    var webDark: Boolean
        get() = p.getBoolean("webDark", false)
        set(v) = p.edit().putBoolean("webDark", v).apply()

    /** Built-in browser text size in percent. */
    var textZoom: Int
        get() = p.getInt("textZoom", 100)
        set(v) = p.edit().putInt("textZoom", v.coerceIn(50, 200)).apply()

    /** Built-in browser starts on the SDM engine (Gecko) instead of Android WebView. */
    var sdmDefault: Boolean
        get() = p.getBoolean("sdmDefault", false)
        set(v) = p.edit().putBoolean("sdmDefault", v).apply()

    /** Sites that always open on the SDM engine. */
    var sdmSites: Set<String>
        get() = p.getStringSet("sdmSites", emptySet())?.toSet() ?: emptySet()
        set(v) = p.edit().putStringSet("sdmSites", v).apply()

    /** Videos and music open in SDM's own player. */
    var builtInPlayer: Boolean
        get() = p.getBoolean("builtInPlayer", true)
        set(v) = p.edit().putBoolean("builtInPlayer", v).apply()

    /** Ask for fingerprint (or screen lock) when opening the app. */
    var lockApp: Boolean
        get() = p.getBoolean("lockApp", false)
        set(v) = p.edit().putBoolean("lockApp", v).apply()

    /** Ask for fingerprint before opening the browser library (favourites and history). */
    var lockLibrary: Boolean
        get() = p.getBoolean("lockLibrary", false)
        set(v) = p.edit().putBoolean("lockLibrary", v).apply()

    /** Always-there notification: "download the copied link". */
    var quickNotif: Boolean
        get() = p.getBoolean("quickNotif", false)
        set(v) = p.edit().putBoolean("quickNotif", v).apply()

    /** Look for a new SDM+ version on GitHub when the app opens (twice a day at most). */
    var autoUpdateCheck: Boolean
        get() = p.getBoolean("autoUpdateCheck", true)
        set(v) = p.edit().putBoolean("autoUpdateCheck", v).apply()

    var lastUpdateCheck: Long
        get() = p.getLong("lastUpdateCheck", 0)
        set(v) = p.edit().putLong("lastUpdateCheck", v).apply()

    /** A version the user chose to ignore (no notification or window for it). */
    var ignoredUpdate: Int
        get() = p.getInt("ignoredUpdate", 0)
        set(v) = p.edit().putInt("ignoredUpdate", v).apply()

    /** Last version a notification was shown for (once per version). */
    var notifiedUpdate: Int
        get() = p.getInt("notifiedUpdate", 0)
        set(v) = p.edit().putInt("notifiedUpdate", v).apply()

    /** Subtitle saved with a captured video: "ar", "en" or "off". */
    var captureSubLang: String
        get() = p.getString("captureSubLang", "ar").orEmpty()
        set(v) = p.edit().putString("captureSubLang", v).apply()

    /** SDM browser: pull down at the top of a page to reload it. */
    var pullRefresh: Boolean
        get() = p.getBoolean("pullRefresh", true)
        set(v) = p.edit().putBoolean("pullRefresh", v).apply()
}
