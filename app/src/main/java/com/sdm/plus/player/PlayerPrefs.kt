package com.sdm.plus.player

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import androidx.media3.ui.CaptionStyleCompat
import java.io.File

/** Saved player choices: subtitle look, display mode, where each video stopped, OpenSubtitles account. */
class PlayerPrefs(private val ctx: Context) {
    private val p = ctx.getSharedPreferences("player", Context.MODE_PRIVATE)

    /** Keys pasted on a phone can carry spaces, line breaks or invisible direction marks: keep only the key. */
    private fun cleanKey(v: String) = v.filterNot { it.isWhitespace() || it in '\u200B'..'\u200F' || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' || it == '\uFEFF' }

    // ---------------------------------------------------------------- subtitle look
    var subSize: Float
        get() = p.getFloat("subSize", 20f)
        set(v) = p.edit().putFloat("subSize", v).apply()

    var subColor: Int
        get() = p.getInt("subColor", Color.WHITE)
        set(v) = p.edit().putInt("subColor", v).apply()

    /** Background box behind the text (0 = none). */
    var subBgColor: Int
        get() = p.getInt("subBgColor", Color.TRANSPARENT)
        set(v) = p.edit().putInt("subBgColor", v).apply()

    /** CaptionStyleCompat.EDGE_TYPE_* */
    var subEdge: Int
        get() = p.getInt("subEdge", CaptionStyleCompat.EDGE_TYPE_OUTLINE)
        set(v) = p.edit().putInt("subEdge", v).apply()

    var subEdgeColor: Int
        get() = p.getInt("subEdgeColor", Color.BLACK)
        set(v) = p.edit().putInt("subEdgeColor", v).apply()

    /** 0 = default, 1 = sans bold, 2 = serif, 3 = mono, 4 = condensed, 9 = font file chosen by the user */
    var subFont: Int
        get() = p.getInt("subFont", 1)
        set(v) = p.edit().putInt("subFont", v).apply()

    /** Distance from the bottom, 0..0.4 of the screen height. */
    var subBottom: Float
        get() = p.getFloat("subBottom", 0.08f)
        set(v) = p.edit().putFloat("subBottom", v).apply()

    val customFontFile: File get() = File(ctx.filesDir, "fonts/subtitle-font")

    fun typeface(): Typeface = when (subFont) {
        1 -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        2 -> Typeface.SERIF
        3 -> Typeface.MONOSPACE
        4 -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
        9 -> runCatching { Typeface.createFromFile(customFontFile) }.getOrDefault(Typeface.DEFAULT)
        else -> Typeface.DEFAULT
    }

    fun captionStyle() = CaptionStyleCompat(
        subColor, subBgColor, Color.TRANSPARENT, subEdge, subEdgeColor, typeface(),
    )

    // ---------------------------------------------------------------- music / background
    /** VizMode.ordinal of the music visualizer. */
    var vizMode: Int
        get() = p.getInt("vizMode", 0)
        set(v) = p.edit().putInt("vizMode", v).apply()

    /** Videos: keep the sound playing when leaving the player (instead of the small window). */
    var bgVideo: Boolean
        get() = p.getBoolean("bgVideo", false)
        set(v) = p.edit().putBoolean("bgVideo", v).apply()

    /** Equalizer: on/off, band levels (millibels, comma separated), bass boost 0..1000. */
    var eqOn: Boolean
        get() = p.getBoolean("eqOn", false)
        set(v) = p.edit().putBoolean("eqOn", v).apply()
    var eqLevels: String
        get() = p.getString("eqLevels", "").orEmpty()
        set(v) = p.edit().putString("eqLevels", v).apply()
    var eqPreset: Int
        get() = p.getInt("eqPreset", -1)
        set(v) = p.edit().putInt("eqPreset", v).apply()
    var bass: Int
        get() = p.getInt("bass", 0)
        set(v) = p.edit().putInt("bass", v).apply()

    /** Lyrics shown over the visualizer; songs fade into each other. */
    var showLyrics: Boolean
        get() = p.getBoolean("showLyrics", true)
        set(v) = p.edit().putBoolean("showLyrics", v).apply()
    var fade: Boolean
        get() = p.getBoolean("fade", true)
        set(v) = p.edit().putBoolean("fade", v).apply()

    /** Speed for music and podcasts (videos start at 1×). */
    var audioSpeed: Float
        get() = p.getFloat("audioSpeed", 1f)
        set(v) = p.edit().putFloat("audioSpeed", v).apply()

    // ---------------------------------------------------------------- display
    /** ResizeChoice.ordinal */
    var resize: Int
        get() = p.getInt("resize", 0)
        set(v) = p.edit().putInt("resize", v).apply()

    // ---------------------------------------------------------------- resume
    fun position(key: String): Long = p.getLong("pos:$key", 0)
    /** When it was last watched (for "continue watching"). */
    fun positionAt(key: String): Long = p.getLong("posAt:$key", 0)
    fun savePosition(key: String, pos: Long, duration: Long) {
        val e = p.edit()
        // Near the start or the end: start from the beginning next time.
        if (pos < 10_000 || (duration > 0 && pos > duration - 20_000)) e.remove("pos:$key").remove("posAt:$key")
        else e.putLong("pos:$key", pos).putLong("posAt:$key", System.currentTimeMillis())
        e.apply()
    }

    // ---------------------------------------------------------------- OpenSubtitles
    var osApiKey: String
        get() = p.getString("osKey", "").orEmpty()
        set(v) = p.edit().putString("osKey", cleanKey(v)).apply()

    var osUser: String
        get() = p.getString("osUser", "").orEmpty()
        set(v) = p.edit().putString("osUser", v.trim()).apply()

    var osPass: String
        get() = p.getString("osPass", "").orEmpty()
        set(v) = p.edit().putString("osPass", v).apply()

    var osToken: String
        get() = p.getString("osToken", "").orEmpty()
        set(v) = p.edit().putString("osToken", v).apply()

    /** SubSource.net key (Profile → API). */
    var ssKey: String
        get() = p.getString("ssKey", "").orEmpty()
        set(v) = p.edit().putString("ssKey", cleanKey(v)).apply()

    /** SubDL.com key (Account → API). */
    var sdlKey: String
        get() = p.getString("sdlKey", "").orEmpty()
        set(v) = p.edit().putString("sdlKey", cleanKey(v)).apply()

    var subLangs: String
        get() = p.getString("subLangs", "ar,en").orEmpty()
        set(v) = p.edit().putString("subLangs", v.trim()).apply()
}
