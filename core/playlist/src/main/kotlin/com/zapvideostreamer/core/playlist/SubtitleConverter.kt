package com.zapvideostreamer.core.playlist

enum class SubtitleFormat {
    WEBVTT,
    SRT,
}

object SubtitleConverter {
    fun detectFormat(urlOrMime: String?): SubtitleFormat? {
        val value = urlOrMime?.substringBefore('?')?.substringBefore('#')?.lowercase().orEmpty()
        return when {
            value.endsWith(".vtt") || value.contains("webvtt") || value.contains("text/vtt") -> SubtitleFormat.WEBVTT
            value.endsWith(".srt") || value.contains("subrip") || value.contains("x-subrip") -> SubtitleFormat.SRT
            else -> null
        }
    }

    fun convert(
        content: String,
        from: SubtitleFormat,
        to: SubtitleFormat,
    ): String =
        when {
            from == to && to == SubtitleFormat.WEBVTT -> normalizeWebVtt(content)
            from == to -> content
            from == SubtitleFormat.SRT && to == SubtitleFormat.WEBVTT -> srtToWebVtt(content)
            else -> webVttToSrt(content)
        }

    fun srtToWebVtt(srt: String): String = buildWebVtt(parseCues(srt, toWebVtt = true))

    fun webVttToSrt(vtt: String): String = buildSrt(parseCues(vtt, toWebVtt = false))

    fun normalizeWebVtt(vtt: String): String = buildWebVtt(parseCues(vtt, toWebVtt = true))

    private data class Cue(
        val timing: String,
        val text: String,
    )

    private val BLOCK_SEPARATOR = Regex("""\r?\n\s*\r?\n""")

    private fun parseCues(
        content: String,
        toWebVtt: Boolean,
    ): List<Cue> {
        val normalized = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        return BLOCK_SEPARATOR
            .split(normalized)
            .mapNotNull { block ->
                val lines = block.lines()
                val timingIndex = lines.indexOfFirst { it.contains("-->") }
                if (timingIndex < 0) return@mapNotNull null
                val timing = convertTimingLine(lines[timingIndex], toWebVtt) ?: return@mapNotNull null
                val text = lines.drop(timingIndex + 1).joinToString("\n").trimEnd()
                if (text.isBlank()) null else Cue(timing = timing, text = text)
            }
    }

    private fun convertTimingLine(
        line: String,
        toWebVtt: Boolean,
    ): String? {
        val arrow = line.indexOf("-->")
        if (arrow < 0) return null
        val start = line.substring(0, arrow).trim()
        val after = line.substring(arrow + 3).trim()
        val end = after.substringBefore(' ')
        return "${normalizeTimestamp(start, toWebVtt)} --> ${normalizeTimestamp(end, toWebVtt)}"
    }

    private fun normalizeTimestamp(
        timestamp: String,
        toWebVtt: Boolean,
    ): String = if (toWebVtt) timestamp.replace(',', '.') else timestamp.replace('.', ',')

    @Suppress("StringShouldBeRawString")
    private fun buildWebVtt(cues: List<Cue>): String =
        if (cues.isEmpty()) {
            "WEBVTT\n"
        } else {
            "WEBVTT\n\n" + cues.joinToString("\n\n") { "${it.timing}\n${it.text}" } + "\n"
        }

    @Suppress("StringShouldBeRawString")
    private fun buildSrt(cues: List<Cue>): String =
        if (cues.isEmpty()) {
            ""
        } else {
            cues
                .mapIndexed { index, cue -> "${index + 1}\n${cue.timing}\n${cue.text}" }
                .joinToString("\n\n") + "\n"
        }
}
