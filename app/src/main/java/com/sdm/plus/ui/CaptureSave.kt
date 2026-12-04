package com.sdm.plus.ui

import com.sdm.plus.App
import com.sdm.plus.engine.DownloadEngine
import com.sdm.plus.engine.FileUtils
import com.sdm.plus.engine.MediaSupport
import com.sdm.plus.engine.VideoCapture

/**
 * Saves what the capture found the way players expect it:
 *   Download/SDM/Video/<Film>/<Film>.mp4
 *   Download/SDM/Video/<Film>/<Film>.ar.srt
 *   Download/SDM/Video/<Film>/<Film>.en.srt
 * Same name for the film and its subtitles, so players show the subtitles by themselves.
 */
internal object CaptureSave {

    /** Words around film names on streaming sites ("Watch … online HD – Site"). */
    private val noise = listOf(
        "مشاهدة وتحميل", "مشاهده وتحميل", "مشاهدة", "مشاهده", "تحميل", "فيلم", "فلم", "مسلسل", "انمي",
        "اون لاين", "أون لاين", "اونلاين", "مترجم", "مترجمة", "مدبلج", "مدبلجة", "كامل", "كاملة", "بجودة عالية",
        "بجوده عاليه", "بجودة", "حصريا", "حصرياً", "على", "watch online", "watch", "online", "full movie",
        "free", "download", "hd", "1080p", "720p", "480p",
    ).sortedByDescending { it.length }

    private fun brandOf(pageUrl: String): String =
        runCatching { android.net.Uri.parse(pageUrl).host.orEmpty() }.getOrDefault("")
            .removePrefix("www.").removePrefix("m.").substringBefore('.').lowercase()

    /** "مشاهدة فيلم Drishyam 3 مترجم - توب سينما" → "Drishyam 3"; null if only the site name is left. */
    fun cleanTitle(raw: String?, pageUrl: String): String? {
        if (raw.isNullOrBlank()) return null
        val brand = brandOf(pageUrl)
        val parts = raw.split(Regex("""\s+[-|–—•»«]\s+|\s*\|\s*"""))
            .map { it.trim() }
            .filter { p ->
                val l = p.lowercase().replace(" ", "")
                p.isNotEmpty() &&
                    !(brand.length >= 3 && l.contains(brand)) &&
                    !l.contains("سينما") && !l.contains("موقع") && !l.contains("شبكتي")
            }
        var t = parts.maxByOrNull { it.length } ?: return null
        repeat(3) {
            for (w in noise) {
                t = t.replace(Regex("(?i)(^|\\s)" + Regex.escape(w) + "(?=\\s|$)"), " ")
            }
        }
        t = t.replace(Regex("""\s{2,}"""), " ").trim(' ', '-', '|', ':', '–', '—', '_', '.')
        return FileUtils.safe(t).take(90).trim().takeIf { it.length >= 2 }
    }

    /** First good title: the tab title, then the page's own film title (og:title, heading). */
    fun pickTitle(pageUrl: String, vararg candidates: String?): String? =
        candidates.firstNotNullOfOrNull { cleanTitle(it, pageUrl) }

    /** Language code from a label/name, or null when they say nothing. */
    fun knownLang(label: String, url: String): String? =
        langCode(label, url).takeIf { it.length in 2..3 && it.all { c -> c in 'a'..'z' } }

    fun langName(code: String): String = when (code) {
        "ar" -> "العربية"; "en" -> "English"; "fr" -> "Français"; "tr" -> "Türkçe"; "fa" -> "فارسی"
        "ku" -> "کوردی"; "es" -> "Español"; "de" -> "Deutsch"; "it" -> "Italiano"; "pt" -> "Português"
        "ru" -> "Русский"; "hi" -> "हिन्दी"; "ur" -> "اردو"; "id" -> "Indonesia"
        else -> code.uppercase()
    }

    private val sniffClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    /** Reads the start of a subtitle file (a few KB) and tells its language from the text. */
    suspend fun sniffLang(url: String, cookie: String?, referer: String?, userAgent: String?): String? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val b = okhttp3.Request.Builder().url(url)
                    .header("Range", "bytes=0-12287")
                    .header("User-Agent", userAgent ?: DownloadEngine.UA)
                cookie?.takeIf { it.isNotBlank() }?.let { b.header("Cookie", it) }
                referer?.let { b.header("Referer", it) }
                sniffClient.newCall(b.build()).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val bytes = r.body?.source()?.let { s -> s.request(12288); s.buffer.readByteArray(minOf(s.buffer.size, 12288)) } ?: return@use null
                    detectLang(com.sdm.plus.player.SubText.decode(bytes))
                }
            }.getOrNull()
        }

    /** Language of subtitle text: by alphabet, then by common words. */
    fun detectLang(raw: String): String? {
        // Only the spoken lines: no times, numbers or tags.
        val text = raw.lineSequence()
            .filterNot { it.contains("-->") || it.isBlank() || it.trim().all { c -> c.isDigit() } || it.startsWith("WEBVTT") }
            .joinToString(" ").replace(Regex("<[^>]+>|\\{[^}]*\\}"), " ")
        val letters = text.count { it.isLetter() }
        if (letters < 20) return null
        val arabicScript = text.count { it in '\u0600'..'\u06FF' }
        if (arabicScript * 2 > letters) {
            val kurdish = text.count { it in "ڕڵۆێ" }
            val persian = text.count { it in "پچژگی" + "\u06A9" }
            return when {
                kurdish * 50 > arabicScript -> "ku"
                persian * 25 > arabicScript -> "fa"
                else -> "ar"
            }
        }
        if (text.count { it in '\u0400'..'\u04FF' } * 2 > letters) return "ru"
        if (text.count { it in '\u0900'..'\u097F' } * 2 > letters) return "hi"
        if (text.count { it in "ğışĞİŞ" } * 100 > letters) return "tr"
        val words = text.lowercase().split(Regex("[^\\p{L}']+")).filter { it.isNotEmpty() }
        val sets = mapOf(
            "en" to setOf("the", "you", "and", "is", "to", "what", "it", "that", "i'm", "don't", "of", "this"),
            "fr" to setOf("le", "les", "vous", "est", "pas", "je", "que", "et", "une", "c'est", "nous"),
            "es" to setOf("el", "que", "los", "es", "por", "una", "qué", "está", "para", "no", "se"),
            "de" to setOf("der", "die", "und", "ist", "nicht", "ich", "das", "sie", "du", "ein"),
            "it" to setOf("il", "che", "non", "è", "di", "per", "sono", "una", "lo", "ma"),
            "pt" to setOf("que", "não", "você", "uma", "é", "com", "para", "os", "do", "está"),
            "id" to setOf("yang", "tidak", "ini", "itu", "aku", "kau", "dan", "apa", "kita"),
        )
        val best = sets.mapValues { (_, w) -> words.count { it in w } }.maxByOrNull { it.value } ?: return null
        return best.key.takeIf { best.value >= 4 }
    }

    private fun langCode(label: String, url: String): String {
        val l = label.lowercase()
        // Already a language code (from the language check).
        if (l.length in 2..3 && l.all { it in 'a'..'z' } && l in setOf("ar", "en", "fr", "tr", "fa", "ku", "es", "de", "it", "pt", "ru", "hi", "ur", "id")) return l
        return when {
            "arab" in l || "عرب" in l || l == "ar" -> "ar"
            "engl" in l || "انكل" in l || "انجل" in l || "إنجل" in l || "انگل" in l || l == "en" -> "en"
            "fran" in l || "فرن" in l || l == "fr" -> "fr"
            "turk" in l || "ترك" in l || l == "tr" -> "tr"
            "kurd" in l || "كرد" in l || "کورد" in l -> "ku"
            "pers" in l || "farsi" in l || "فارس" in l -> "fa"
            else -> Regex("""(?i)[._\-/](ar|en|fr|tr|fa|ku|es|de|it|ru|hi)[._\-]""")
                .find(url.substringBefore('?'))?.groupValues?.get(1)?.lowercase()
                ?: label.take(12).replace(Regex("[^\\p{L}\\p{N}]"), "")
        }
    }

    private fun subExt(url: String): String =
        VideoCapture.extOf(url).takeIf { it in setOf("srt", "ass", "ssa") } ?: "srt" // .vtt is turned into .srt

    /** Folder for the film: Video/<Film> (or just <Film> when files are not sorted by type). */
    private fun folderFor(title: String): String =
        listOfNotNull(if (App.instance.settings.sortByType) "Video" else null, title).joinToString("/")

    private val idRe = Regex("""[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}|[0-9a-z]{8,}|\d{5,}""")

    /** IDs inside a link (GUIDs, long numbers/codes with digits): a site names a video and its subtitles with the same ID. */
    private fun idsOf(url: String): Set<String> =
        idRe.findAll(url.lowercase()).map { it.value }.filter { it.any(Char::isDigit) && it.any { c -> c != '0' } }.toSet()

    /** True when the subtitle's link carries an ID of the video's link (same episode / same film). */
    fun matchesVideo(subUrl: String, video: VideoCapture.Found?): Boolean {
        if (video == null) return false
        val ids = idsOf(subUrl)
        if (ids.isEmpty()) return false
        return listOfNotNull(video.url, video.referer).any { u -> idsOf(u).any { it in ids } }
    }

    private val episodeRe = Regex("""(?i)(?:الحلقة|حلقة|episode|ep\.?|e)\s*0*(\d{1,4})(?!\d)""")

    /** Episode number from the page (title or address), if it shows one. */
    private fun episodeOf(texts: List<String?>): String? =
        texts.filterNotNull().firstNotNullOfOrNull { episodeRe.find(it)?.groupValues?.get(1) }

    private fun isSub(name: String) = name.substringAfterLast('.', "").lowercase() in setOf("srt", "vtt", "ass", "ssa")

    /** Starts the film (if [f] is given) and its subtitles. Returns the name shown in the toast. */
    fun save(
        engine: DownloadEngine,
        c: Capture.Result,
        f: VideoCapture.Found?,
        subs: List<Pair<String, String>>,
        titleCandidates: List<String?> = emptyList(),
        cookieFor: (String) -> String?,
        userAgent: String?,
    ): String {
        var title = pickTitle(c.pageUrl, c.title, *titleCandidates.toTypedArray())
            ?: f?.let { FileUtils.nameFrom(null, it.url, null).substringBeforeLast('.') }?.let { FileUtils.safe(it) }
            ?: "video"
        val folder = folderFor(title)
        // Episodes: "Series - الحلقة 2", so each episode and its subtitles have their own name.
        val ep = episodeOf(listOf(c.title) + titleCandidates + c.pageUrl)
        if (ep != null && episodeRe.find(title) == null) title = "$title - الحلقة $ep"
        // A name already used in this folder gets a number, so files (and their subtitles) never mix.
        val taken = engine.items.value
            .filter { it.folder == folder && !isSub(it.fileName) }
            .map { (if (it.fileName.contains('.')) it.fileName.substringBeforeLast('.') else it.fileName).lowercase() }
            .toSet()
        if (title.lowercase() in taken) {
            var n = 2
            while ("$title ($n)".lowercase() in taken) n++
            title = "$title ($n)"
        }

        var videoId: String? = null
        if (f != null) {
            val ref = f.referer ?: c.referers[f.url] ?: c.pageUrl
            val ck = cookieFor(f.url)
            videoId = when (f.source) {
                VideoCapture.Source.PAGE -> engine.addHttp(
                    f.url, title + "." + f.ext.lowercase().ifEmpty { "mp4" }, ck, ref, userAgent, keepName = true, folder = folder,
                )
                VideoCapture.Source.STREAM -> engine.addMedia(
                    f.url, MediaSupport.BEST, qualityText(f.quality, f.label), title,
                    cookie = ck, referer = ref, userAgent = userAgent, keepName = true, folder = folder,
                )
                VideoCapture.Source.SITE -> engine.addMedia(
                    f.url, f.ytFormat ?: MediaSupport.BEST, f.label ?: "BEST", title,
                    cookie = ck, referer = c.pageUrl, userAgent = userAgent, keepName = true, folder = folder,
                )
            }
        }

        val used = HashSet<String>()
        for ((url, label) in subs) {
            val lang = langCode(label, url)
            val base = if (lang.isEmpty()) title else "$title.$lang"
            var name = base + "." + subExt(url)
            var i = 2
            while (!used.add(name.lowercase())) name = "$base.$i.${subExt(url)}".also { i++ }
            engine.addHttp(
                url, name, cookieFor(url), c.referers[url] ?: c.pageUrl, userAgent,
                keepName = true, folder = folder, parentId = videoId,
            )
        }
        return title
    }
}
