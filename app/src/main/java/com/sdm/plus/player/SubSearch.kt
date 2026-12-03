package com.sdm.plus.player

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/**
 * Online subtitles from several sites at once (each needs the user's own free key):
 *  - SubSource (subsource.net): the old Subscene library, very good for Arabic — 7,200 a day free
 *  - SubDL (subdl.com): big library, many Arabic subtitles
 *  - OpenSubtitles (opensubtitles.com): 5 a day (20 with an account)
 */
class SubSearch(private val prefs: PlayerPrefs) {

    data class Hit(
        val source: String, // "SubSource", "SubDL", "OpenSubtitles"
        val id: String,
        val name: String,
        val lang: String, // ar, en …
        val info: String = "",
        val downloadUrl: String? = null,
    )

    class NoKeys : Exception()

    /** Search result plus, for each site that failed, why. */
    data class Result(val hits: List<Hit>, val errors: Map<String, String>)

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .dns(SafeDns)
        .build()
    private val ua = "SDMPlus v4"
    private val json = "application/json".toMediaType()

    private fun langs(): List<String> =
        prefs.subLangs.split(',', ' ', ';').map { it.trim().lowercase() }.filter { it.length in 2..3 }.ifEmpty { listOf("ar", "en") }

    /** Errors as short codes the screen turns into plain words. */
    private fun explain(e: Throwable): String = when {
        e is java.net.UnknownHostException -> "BLOCKED"
        e.message == "MASKED" -> "MASKED"
        e.message?.startsWith("401") == true || e.message?.startsWith("403") == true -> "KEY"
        e.message?.startsWith("429") == true -> "LIMIT"
        e is java.net.SocketTimeoutException -> "TIMEOUT"
        else -> e.message ?: e.javaClass.simpleName
    }

    fun hasAnyKey() = prefs.ssKey.isNotBlank() || prefs.sdlKey.isNotBlank() || prefs.osApiKey.isNotBlank()

    /** All sites with a key, in parallel. */
    fun search(query: String): Result {
        if (!hasAnyKey()) throw NoKeys()
        val jobs = buildList<Pair<String, () -> List<Hit>>> {
            if (prefs.ssKey.isNotBlank()) add("SubSource" to { subSource(query) })
            if (prefs.sdlKey.isNotBlank()) add("SubDL" to { subDl(query) })
            if (prefs.osApiKey.isNotBlank()) add("OpenSubtitles" to { openSubs(query) })
        }
        val results = jobs.map { (name, fn) ->
            name to java.util.concurrent.FutureTask { runCatching(fn) }.also { Thread(it).start() }
        }
        val hits = mutableListOf<Hit>()
        val errors = LinkedHashMap<String, String>()
        for ((name, task) in results) {
            task.get().onSuccess { hits += it }.onFailure { errors[name] = explain(it) }
        }
        // Your languages first (in the order you wrote them), then by site.
        val order = langs()
        hits.sortWith(compareBy({ order.indexOf(it.lang).let { i -> if (i < 0) 99 else i } }, { it.source }))
        return Result(hits, errors)
    }

    /** Downloads the subtitle, unzips it if needed, fixes the text encoding; returns a UTF-8 file. */
    fun download(hit: Hit, dir: File): File {
        val bytes = when (hit.source) {
            "SubSource" -> get("https://api.subsource.net/api/v1/subtitles/${hit.id}/download", mapOf("X-API-Key" to prefs.ssKey))
            "SubDL" -> get(hit.downloadUrl ?: error("no link"), emptyMap())
            else -> openSubsDownload(hit)
        }
        val (name, raw) = pickFromArchive(bytes)
        val ext = name.substringAfterLast('.', "srt").lowercase().takeIf { it in setOf("srt", "vtt", "ass", "ssa") } ?: "srt"
        dir.mkdirs()
        val out = File(dir, "online-${hit.source.lowercase()}-${hit.id.filter { it.isLetterOrDigit() }.take(20)}.${hit.lang.ifBlank { "sub" }}.$ext")
        out.writeText(SubText.decode(raw, hit.lang), Charsets.UTF_8)
        return out
    }

    // ------------------------------------------------------------------ helpers

    private fun get(url: String, headers: Map<String, String>): ByteArray {
        val b = Request.Builder().url(url).header("User-Agent", ua)
        headers.forEach { (k, v) -> b.header(k, v) }
        return client.newCall(b.build()).execute().use { r ->
            if (!r.isSuccessful) {
                val body = r.body?.string().orEmpty()
                val msg = runCatching { JSONObject(body).let { it.optString("message").ifBlank { it.optString("error") } } }.getOrNull().orEmpty()
                throw IllegalStateException(("${r.code} " + msg.take(120)).trim())
            }
            r.body?.bytes() ?: ByteArray(0)
        }
    }

    private fun getJson(url: String, headers: Map<String, String>) = JSONObject(String(get(url, headers), Charsets.UTF_8))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** A zip from the site → the best subtitle inside (SRT first). Not a zip → the bytes as they are. */
    private fun pickFromArchive(bytes: ByteArray): Pair<String, ByteArray> {
        if (bytes.size < 4 || bytes[0] != 'P'.code.toByte() || bytes[1] != 'K'.code.toByte()) return "sub.srt" to bytes
        val found = mutableListOf<Pair<String, ByteArray>>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val ext = e.name.substringAfterLast('.', "").lowercase()
                if (!e.isDirectory && ext in setOf("srt", "ass", "ssa", "vtt")) found += e.name to z.readBytes()
            }
        }
        val best = found.sortedWith(compareBy({ if (it.first.endsWith(".srt", true)) 0 else 1 }, { -it.second.size })).firstOrNull()
        return best ?: throw IllegalStateException("no subtitle in archive")
    }

    // ------------------------------------------------------------------ SubSource

    private val ssLangName = mapOf(
        "ar" to "arabic", "en" to "english", "fr" to "french", "tr" to "turkish", "fa" to "farsi_persian",
        "ku" to "kurdish", "es" to "spanish", "de" to "german", "it" to "italian", "ru" to "russian",
        "ur" to "urdu", "hi" to "hindi", "id" to "indonesian", "ms" to "malay", "pt" to "portuguese",
    )

    private fun ssLangCode(name: String): String =
        ssLangName.entries.firstOrNull { it.value.equals(name, true) }?.key ?: name.take(2).lowercase()

    private fun subSource(query: String): List<Hit> {
        // The site shows keys shortened with "…": that form does not work.
        if (prefs.ssKey.contains("...") || prefs.ssKey.contains('\u2026')) throw IllegalStateException("MASKED")
        val h = mapOf("X-API-Key" to prefs.ssKey)
        val base = "https://api.subsource.net/api/v1"
        val found = getJson("$base/movies/search?searchType=text&q=${enc(query)}", h)
        val movies = found.optJSONArray("data") ?: JSONArray()
        val hits = mutableListOf<Hit>()
        // The closest titles (a name can match a film and its series).
        for (i in 0 until minOf(movies.length(), 3)) {
            val m = movies.optJSONObject(i) ?: continue
            val movieId = m.opt("movieId")?.toString() ?: m.opt("id")?.toString() ?: continue
            val title = m.optString("title").ifBlank { m.optString("name") }
            val year = m.opt("releaseYear") ?: m.opt("year")
            val season = m.opt("season")?.takeIf { it.toString() != "null" && it.toString() != "0" }
            for (lang in langs()) {
                val lname = ssLangName[lang] ?: continue
                val list = runCatching { getJson("$base/subtitles?movieId=${enc(movieId)}&language=$lname&sort=rating&limit=40", h) }.getOrNull() ?: continue
                val arr = list.optJSONArray("data") ?: continue
                for (k in 0 until arr.length()) {
                    val s = arr.optJSONObject(k) ?: continue
                    val sid = s.opt("subtitleId")?.toString() ?: s.opt("id")?.toString() ?: continue
                    val rel = when (val r = s.opt("releaseInfo") ?: s.opt("releaseNames")) {
                        is JSONArray -> (0 until r.length()).joinToString(" / ") { r.optString(it) }
                        null -> ""
                        else -> r.toString()
                    }.ifBlank { title }
                    val hi = s.optBoolean("hearingImpaired", false)
                    hits += Hit(
                        "SubSource", sid, rel,
                        s.optString("language").takeIf { it.isNotBlank() }?.let(::ssLangCode) ?: lang,
                        listOfNotNull(
                            title.takeIf { it.isNotBlank() }?.let { t -> if (year != null && year.toString() != "null") "$t ($year)" else t },
                            season?.let { "S$it" },
                            if (hi) "HI" else null,
                        ).joinToString(" • "),
                    )
                }
            }
        }
        return hits
    }

    // ------------------------------------------------------------------ SubDL

    private fun subDl(query: String): List<Hit> {
        val langs = langs().joinToString(",") { it.uppercase() }
        val o = getJson(
            "https://api.subdl.com/api/v1/subtitles?api_key=${enc(prefs.sdlKey)}&film_name=${enc(query)}&languages=${enc(langs)}&subs_per_page=30",
            emptyMap(),
        )
        if (!o.optBoolean("status", true)) throw IllegalStateException(o.optString("error").ifBlank { "SubDL" })
        val title = o.optJSONArray("results")?.optJSONObject(0)?.let { r ->
            r.optString("name") + (r.opt("year")?.takeIf { it.toString() != "null" }?.let { " ($it)" } ?: "")
        }.orEmpty()
        val arr = o.optJSONArray("subtitles") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = s.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val full = if (url.startsWith("http")) url else "https://dl.subdl.com" + (if (url.startsWith("/")) url else "/$url")
            Hit(
                "SubDL", url.substringAfterLast('/').substringBefore('.'),
                s.optString("release_name").ifBlank { s.optString("name") },
                s.optString("lang").ifBlank { s.optString("language") }.lowercase().let { l ->
                    when {
                        l.startsWith("arab") -> "ar"; l.startsWith("engl") -> "en"; l.length in 2..3 -> l; else -> l.take(2)
                    }
                },
                listOfNotNull(title.takeIf { it.isNotBlank() }, s.optString("author").takeIf { it.isNotBlank() && it != "null" }?.let { "✍ $it" }, if (s.optBoolean("hi")) "HI" else null).joinToString(" • "),
                full,
            )
        }
    }

    // ------------------------------------------------------------------ OpenSubtitles

    private val osApi = "https://api.opensubtitles.com/api/v1"

    private fun osReq(url: String) = Request.Builder().url(url)
        .header("Api-Key", prefs.osApiKey).header("User-Agent", ua).header("Accept", "application/json")

    private fun osCall(r: Request): JSONObject = client.newCall(r).execute().use { resp ->
        val body = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
            val msg = runCatching { JSONObject(body).optString("message") }.getOrNull().orEmpty()
            throw IllegalStateException("${resp.code} $msg".trim())
        }
        JSONObject(body)
    }

    private fun osToken(): String? {
        if (prefs.osUser.isBlank() || prefs.osPass.isBlank()) return null
        if (prefs.osToken.isNotBlank()) return prefs.osToken
        val body = JSONObject().put("username", prefs.osUser).put("password", prefs.osPass).toString()
        return osCall(osReq("$osApi/login").post(body.toRequestBody(json)).build())
            .optString("token").takeIf { it.isNotBlank() }?.also { prefs.osToken = it }
    }

    private fun openSubs(query: String): List<Hit> {
        val q = enc(query.trim().lowercase())
        val langs = enc(langs().joinToString(","))
        val o = osCall(osReq("$osApi/subtitles?languages=$langs&order_by=download_count&query=$q").get().build())
        val data = o.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: return@mapNotNull null
            val f = a.optJSONArray("files")?.optJSONObject(0) ?: return@mapNotNull null
            Hit(
                "OpenSubtitles", f.optLong("file_id").toString(),
                f.optString("file_name").ifBlank { a.optString("release") },
                a.optString("language").lowercase().take(2),
                "⬇ ${a.optInt("download_count")}" + if (a.optBoolean("hearing_impaired")) " • HI" else "",
            )
        }
    }

    private fun openSubsDownload(hit: Hit): ByteArray {
        val body = JSONObject().put("file_id", hit.id.toLong()).put("sub_format", "srt").toString()
        fun once(withToken: Boolean): JSONObject {
            val r = osReq("$osApi/download").post(body.toRequestBody(json))
            if (withToken) runCatching { osToken() }.getOrNull()?.let { r.header("Authorization", "Bearer $it") }
            return osCall(r.build())
        }
        val o = try {
            once(true)
        } catch (e: IllegalStateException) {
            if (e.message?.startsWith("401") == true && prefs.osToken.isNotBlank()) { prefs.osToken = ""; once(false) } else throw e
        }
        val link = o.optString("link").takeIf { it.startsWith("http") } ?: throw IllegalStateException(o.optString("message"))
        return get(link, emptyMap())
    }
}

/** Subtitle text in any encoding → proper text (old Arabic files are Windows-1256 and show as ÇáÚ… otherwise). */
object SubText {
    private fun strictUtf8(b: ByteArray): String? = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b)).toString()
    }.getOrNull()

    fun decode(bytes: ByteArray, langHint: String? = null): String {
        // Byte-order marks
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        if (bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        strictUtf8(bytes)?.let { return it }
        val cp1256 = Charset.forName("windows-1256")
        val asArabic = String(bytes, cp1256)
        if (langHint in setOf("ar", "fa", "ur", "ku")) return asArabic
        // No hint: Arabic if most letters come out Arabic.
        val letters = asArabic.count { it.isLetter() }
        val arabic = asArabic.count { it in '؀'..'ۿ' }
        return if (letters > 0 && arabic * 3 > letters) asArabic else String(bytes, Charset.forName("windows-1252"))
    }
}

/**
 * Name lookup that still works when the internet provider blocks a site's name:
 * the phone's normal lookup first, then Cloudflare and Google over HTTPS.
 */
object SafeDns : okhttp3.Dns {
    private val bootstrap = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    private val doh: List<okhttp3.dnsoverhttps.DnsOverHttps> by lazy {
        listOf(
            okhttp3.dnsoverhttps.DnsOverHttps.Builder().client(bootstrap)
                .url(okhttp3.HttpUrl.Builder().scheme("https").host("cloudflare-dns.com").addPathSegment("dns-query").build())
                .bootstrapDnsHosts(java.net.InetAddress.getByName("1.1.1.1"), java.net.InetAddress.getByName("1.0.0.1"))
                .build(),
            okhttp3.dnsoverhttps.DnsOverHttps.Builder().client(bootstrap)
                .url(okhttp3.HttpUrl.Builder().scheme("https").host("dns.google").addPathSegment("dns-query").build())
                .bootstrapDnsHosts(java.net.InetAddress.getByName("8.8.8.8"), java.net.InetAddress.getByName("8.8.4.4"))
                .build(),
        )
    }

    override fun lookup(hostname: String): List<java.net.InetAddress> {
        val system = runCatching { okhttp3.Dns.SYSTEM.lookup(hostname) }
        system.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        for (d in doh) {
            runCatching { d.lookup(hostname) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        throw system.exceptionOrNull() ?: java.net.UnknownHostException(hostname)
    }
}
