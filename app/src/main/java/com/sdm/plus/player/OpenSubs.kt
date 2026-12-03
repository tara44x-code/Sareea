package com.sdm.plus.player

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Subtitles from OpenSubtitles.com (official API).
 * Needs the user's own free API key; without logging in it allows 5 downloads a day, with an account more.
 */
class OpenSubs(private val prefs: PlayerPrefs) {
    data class Hit(val fileId: Long, val name: String, val lang: String, val downloads: Int, val hearingImpaired: Boolean)

    class NeedKey : Exception()

    private val api = "https://api.opensubtitles.com/api/v1"
    private val ua = "SDMPlus v4"
    private val json = "application/json".toMediaType()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(40, TimeUnit.SECONDS)
        .build()

    private fun base(url: String) = Request.Builder().url(url)
        .header("Api-Key", prefs.osApiKey)
        .header("User-Agent", ua)
        .header("Accept", "application/json")

    private fun call(r: Request): JSONObject = client.newCall(r).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            val msg = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
            throw IllegalStateException("${resp.code} $msg".trim())
        }
        JSONObject(body)
    }

    /** Logs in once when a user name is saved (raises the daily limit). */
    private fun token(): String? {
        if (prefs.osUser.isBlank() || prefs.osPass.isBlank()) return null
        if (prefs.osToken.isNotBlank()) return prefs.osToken
        val body = JSONObject().put("username", prefs.osUser).put("password", prefs.osPass).toString()
        val o = call(base("$api/login").post(body.toRequestBody(json)).build())
        return o.optString("token").takeIf { it.isNotBlank() }?.also { prefs.osToken = it }
    }

    /** Search by film name (and episode words like "S01E02" if present). */
    fun search(query: String): List<Hit> {
        if (prefs.osApiKey.isBlank()) throw NeedKey()
        val q = URLEncoder.encode(query.trim().lowercase(), "UTF-8")
        // Parameters in alphabetical order (as the API asks).
        val langs = URLEncoder.encode(prefs.subLangs.ifBlank { "ar,en" }.lowercase().replace(" ", ""), "UTF-8")
        val o = call(base("$api/subtitles?languages=$langs&order_by=download_count&query=$q").get().build())
        val data = o.optJSONArray("data") ?: return emptyList()
        val out = mutableListOf<Hit>()
        for (i in 0 until data.length()) {
            val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val files = a.optJSONArray("files") ?: continue
            val f = files.optJSONObject(0) ?: continue
            out += Hit(
                fileId = f.optLong("file_id"),
                name = f.optString("file_name").ifBlank { a.optString("release") },
                lang = a.optString("language"),
                downloads = a.optInt("download_count"),
                hearingImpaired = a.optBoolean("hearing_impaired"),
            )
        }
        return out
    }

    /** Downloads one subtitle into [dir]; returns the saved .srt file. */
    fun download(hit: Hit, dir: File): File {
        if (prefs.osApiKey.isBlank()) throw NeedKey()
        val req = base("$api/download")
            .post(JSONObject().put("file_id", hit.fileId).put("sub_format", "srt").toString().toRequestBody(json))
        runCatching { token() }.getOrNull()?.let { req.header("Authorization", "Bearer $it") }
        val o = try {
            call(req.build())
        } catch (e: IllegalStateException) {
            // Old login: forget it and try once more without.
            if (e.message?.startsWith("401") == true && prefs.osToken.isNotBlank()) {
                prefs.osToken = ""
                call(base("$api/download").post(JSONObject().put("file_id", hit.fileId).put("sub_format", "srt").toString().toRequestBody(json)).build())
            } else throw e
        }
        val link = o.optString("link").takeIf { it.startsWith("http") } ?: throw IllegalStateException(o.optString("message"))
        dir.mkdirs()
        val out = File(dir, "online-${hit.fileId}.${hit.lang.ifBlank { "sub" }}.srt")
        client.newCall(Request.Builder().url(link).header("User-Agent", ua).build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("HTTP ${r.code}")
            out.outputStream().use { r.body!!.byteStream().copyTo(it) }
        }
        return out
    }
}
