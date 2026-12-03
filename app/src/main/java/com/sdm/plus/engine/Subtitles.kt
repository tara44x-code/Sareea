package com.sdm.plus.engine

import java.io.File

/** WebVTT (what websites use) → SRT (what every phone/TV player loads automatically next to a film). */
object Subtitles {

    /**
     * If [file] named [name] is a WebVTT subtitle, returns an SRT copy and its new name ("Film.ar.srt").
     * Returns null when nothing needs changing.
     */
    fun toSrtIfVtt(file: File, name: String): Pair<File, String>? {
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext != "vtt" && ext != "srt") return null
        if (file.length() !in 1..8_000_000) return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        val clean = text.trimStart('﻿', ' ', '\r', '\n', '\t')
        val srtName = name.substringBeforeLast('.') + ".srt"
        if (!clean.startsWith("WEBVTT")) {
            // Already SRT inside (only the name said .vtt): keep the content, fix the name.
            return if (ext == "vtt" && clean.contains("-->")) file to srtName else null
        }
        val out = File(file.path + ".srt")
        out.writeText(convert(clean), Charsets.UTF_8)
        return out to srtName
    }

    private val time = Regex("""(?:(\d+):)?(\d{1,2}):(\d{2})[.,](\d{1,3})""")
    private val tags = Regex("""</?(?:c|v|lang|ruby|rt)(?:[.\s][^>]*)?>|<\d{1,2}:\d{2}(?::\d{2})?[.,]\d{3}>""")

    private fun srtTime(m: MatchResult): String {
        val h = m.groupValues[1].ifEmpty { "0" }.toInt()
        val min = m.groupValues[2].toInt()
        val s = m.groupValues[3].toInt()
        val ms = m.groupValues[4].padEnd(3, '0').take(3).toInt()
        return "%02d:%02d:%02d,%03d".format(h, min, s, ms)
    }

    private val srtTimeRe = Regex("""(\d{1,2}):(\d{2}):(\d{2}),(\d{3})""")

    /** Moves every time in an SRT text by [ms] (negative = earlier). */
    fun shift(srt: String, ms: Long): String = srt.replace(srtTimeRe) { m ->
        val t = (m.groupValues[1].toLong() * 3600_000 + m.groupValues[2].toLong() * 60_000 +
            m.groupValues[3].toLong() * 1000 + m.groupValues[4].toLong() + ms).coerceAtLeast(0)
        "%02d:%02d:%02d,%03d".format(t / 3600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    fun convert(vtt: String): String {
        val blocks = vtt.replace("\r\n", "\n").replace('\r', '\n').split(Regex("\n{2,}"))
        val sb = StringBuilder()
        var n = 0
        for (block in blocks) {
            val lines = block.lines().filter { it.isNotBlank() }
            val ti = lines.indexOfFirst { it.contains("-->") }
            if (ti < 0) continue // header, NOTE, STYLE, REGION
            val parts = lines[ti].split("-->")
            val start = time.find(parts[0]) ?: continue
            val end = time.find(parts.getOrNull(1) ?: "") ?: continue
            val body = lines.drop(ti + 1).joinToString("\n") { it.replace(tags, "").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ") }
            if (body.isBlank()) continue
            n++
            sb.append(n).append('\n')
                .append(srtTime(start)).append(" --> ").append(srtTime(end)).append('\n')
                .append(body.trim()).append("\n\n")
        }
        return sb.toString()
    }
}
