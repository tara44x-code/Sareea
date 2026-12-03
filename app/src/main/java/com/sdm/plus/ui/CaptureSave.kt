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

    private fun langCode(label: String, url: String): String {
        val l = label.lowercase()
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

    /** Starts the film (if [f] is given) and the subtitles. Returns the name shown in the toast. */
    fun save(
        engine: DownloadEngine,
        c: Capture.Result,
        f: VideoCapture.Found?,
        subs: List<Pair<String, String>>,
        titleCandidates: List<String?> = emptyList(),
        cookieFor: (String) -> String?,
        userAgent: String?,
    ): String {
        val title = pickTitle(c.pageUrl, c.title, *titleCandidates.toTypedArray())
            ?: f?.let { FileUtils.nameFrom(null, it.url, null).substringBeforeLast('.') }?.let { FileUtils.safe(it) }
            ?: "video"
        val folder = folderFor(title)

        val used = HashSet<String>()
        for ((url, label) in subs) {
            val lang = langCode(label, url)
            val base = if (lang.isEmpty()) title else "$title.$lang"
            var name = base + "." + subExt(url)
            var i = 2
            while (!used.add(name.lowercase())) name = "$base.$i.${subExt(url)}".also { i++ }
            engine.addHttp(url, name, cookieFor(url), c.referers[url] ?: c.pageUrl, userAgent, keepName = true, folder = folder)
        }

        if (f != null) {
            val ref = f.referer ?: c.referers[f.url] ?: c.pageUrl
            val ck = cookieFor(f.url)
            when (f.source) {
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
        return title
    }
}
