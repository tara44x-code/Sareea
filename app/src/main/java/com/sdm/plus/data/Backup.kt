package com.sdm.plus.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * One file with your settings, browser favourites (with folders) and history,
 * to move to a new phone or keep safe. Downloads themselves are not inside it.
 */
object Backup {
    private const val MAGIC = "SDM+ backup"

    fun export(ctx: Context, out: OutputStream) {
        BrowserStore.flush()
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).all
        val settings = JSONObject()
        for ((k, v) in prefs) {
            val e = when (v) {
                is Boolean -> JSONObject().put("t", "b").put("v", v)
                is Int -> JSONObject().put("t", "i").put("v", v)
                is Long -> JSONObject().put("t", "l").put("v", v)
                is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                is String -> JSONObject().put("t", "s").put("v", v)
                is Set<*> -> JSONObject().put("t", "set").put("v", JSONArray(v.map { it.toString() }))
                else -> null
            } ?: continue
            settings.put(k, e)
        }
        val root = JSONObject()
            .put("app", MAGIC)
            .put("version", 1)
            .put("created", System.currentTimeMillis())
            .put("settings", settings)
        // Player: subtitle look and the subtitle sites' keys
        val player = JSONObject()
        for ((k, v) in ctx.getSharedPreferences("player", Context.MODE_PRIVATE).all) {
            if (k.startsWith("pos:") || k == "osToken") continue
            when (v) {
                is Boolean -> player.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> player.put(k, JSONObject().put("t", "i").put("v", v))
                is Long -> player.put(k, JSONObject().put("t", "l").put("v", v))
                is Float -> player.put(k, JSONObject().put("t", "f").put("v", v.toDouble()))
                is String -> player.put(k, JSONObject().put("t", "s").put("v", v))
            }
        }
        root.put("player", player)
        File(ctx.filesDir, "bookmarks.json").takeIf { it.exists() }?.let { root.put("bookmarks", JSONObject(it.readText())) }
        File(ctx.filesDir, "history.json").takeIf { it.exists() }?.let { root.put("history", JSONArray(it.readText())) }
        out.bufferedWriter().use { it.write(root.toString(1)) }
    }

    /** Returns false when the file is not an SDM+ backup. */
    fun import(ctx: Context, input: InputStream): Boolean {
        val root = runCatching { JSONObject(input.bufferedReader().use { it.readText() }) }.getOrNull() ?: return false
        if (root.optString("app") != MAGIC) return false
        val settings = root.optJSONObject("settings") ?: JSONObject()
        val ed = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
        for (k in settings.keys()) {
            val e = settings.optJSONObject(k) ?: continue
            when (e.optString("t")) {
                "b" -> ed.putBoolean(k, e.optBoolean("v"))
                "i" -> ed.putInt(k, e.optInt("v"))
                "l" -> ed.putLong(k, e.optLong("v"))
                "f" -> ed.putFloat(k, e.optDouble("v").toFloat())
                "s" -> ed.putString(k, e.optString("v"))
                "set" -> e.optJSONArray("v")?.let { a -> ed.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet()) }
            }
        }
        // Security locks are not restored: the new phone may have no fingerprint yet.
        ed.remove("lockApp").remove("lockLibrary")
        ed.commit()
        root.optJSONObject("player")?.let { pl ->
            val pe = ctx.getSharedPreferences("player", Context.MODE_PRIVATE).edit()
            for (k in pl.keys()) {
                val e = pl.optJSONObject(k) ?: continue
                when (e.optString("t")) {
                    "b" -> pe.putBoolean(k, e.optBoolean("v"))
                    "i" -> pe.putInt(k, e.optInt("v"))
                    "l" -> pe.putLong(k, e.optLong("v"))
                    "f" -> pe.putFloat(k, e.optDouble("v").toFloat())
                    "s" -> pe.putString(k, e.optString("v"))
                }
            }
            pe.commit()
        }
        BrowserStore.replaceAll(root.optJSONObject("bookmarks"), root.optJSONArray("history"))
        return true
    }
}
