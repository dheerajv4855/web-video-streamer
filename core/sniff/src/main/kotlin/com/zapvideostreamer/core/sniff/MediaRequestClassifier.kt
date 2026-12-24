package com.zapvideostreamer.core.sniff

import com.zapvideostreamer.core.playlist.MediaStreamType
import java.net.URI
import java.util.Locale

data class MediaRequestInfo(
    val url: String,
    val pageUrl: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val contentType: String? = null,
)

data class MediaClassification(
    val type: MediaStreamType,
    val isSegment: Boolean = false,
)

object MediaRequestClassifier {
    private val SEGMENT_EXTENSIONS = setOf(".ts", ".m4s", ".m4f")
    private val VIDEO_EXTENSIONS =
        setOf(".mp4", ".m4v", ".webm", ".mkv", ".mov", ".flv", ".3gp", ".ogv", ".avi")
    private val AUDIO_EXTENSIONS =
        setOf(".mp3", ".m4a", ".aac", ".ogg", ".oga", ".wav", ".flac", ".opus", ".wma")
    private val SUBTITLE_EXTENSIONS = setOf(".vtt", ".srt")

    fun classify(
        url: String,
        contentType: String? = null,
        accept: String? = null,
    ): MediaClassification? {
        val path = extractPath(url)
        val extension = path.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val dottedExtension = if (extension.isEmpty()) "" else ".$extension"
        if (dottedExtension in SEGMENT_EXTENSIONS) {
            return MediaClassification(
                type = if (dottedExtension == ".ts") MediaStreamType.HLS else MediaStreamType.DASH,
                isSegment = true,
            )
        }
        val normalizedMime = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val acceptMime = accept?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return classifyMime(normalizedMime)
            ?: classifyExtension(dottedExtension)
            ?: classifyMime(acceptMime)
    }

    fun isLikelyMediaUrl(url: String): Boolean {
        val extension = extractPath(url).substringAfterLast('.', "").lowercase(Locale.ROOT)
        if (extension.isEmpty()) return false
        val dotted = ".$extension"
        return dotted in SEGMENT_EXTENSIONS ||
            dotted in VIDEO_EXTENSIONS ||
            dotted in AUDIO_EXTENSIONS ||
            dotted in SUBTITLE_EXTENSIONS ||
            dotted == ".m3u" ||
            dotted == ".m3u8" ||
            dotted == ".mpd"
    }

    fun classifyMime(mime: String): MediaClassification? =
        when {
            mime.isEmpty() -> null
            mime.contains("mpegurl") || mime == "audio/mpegurl" || mime == "audio/x-mpegurl" ->
                MediaClassification(MediaStreamType.HLS)
            mime == "application/dash+xml" || mime == "application/vnd.ms-sstr+xml" ->
                MediaClassification(MediaStreamType.DASH)
            mime.contains("vtt") || mime.contains("subrip") || mime == "text/srt" ->
                MediaClassification(MediaStreamType.SUBTITLE)
            mime == "video/iso.segment" -> MediaClassification(MediaStreamType.DASH, isSegment = true)
            mime.startsWith("video/") -> MediaClassification(MediaStreamType.PROGRESSIVE)
            mime.startsWith("audio/") -> MediaClassification(MediaStreamType.AUDIO)
            else -> null
        }

    private fun classifyExtension(extension: String): MediaClassification? =
        when (extension) {
            ".m3u", ".m3u8" -> MediaClassification(MediaStreamType.HLS)
            ".mpd" -> MediaClassification(MediaStreamType.DASH)
            in VIDEO_EXTENSIONS -> MediaClassification(MediaStreamType.PROGRESSIVE)
            in AUDIO_EXTENSIONS -> MediaClassification(MediaStreamType.AUDIO)
            in SUBTITLE_EXTENSIONS -> MediaClassification(MediaStreamType.SUBTITLE)
            else -> null
        }

    private fun extractPath(url: String): String =
        runCatching { URI(url).path.orEmpty() }.getOrElse {
            url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
        }
}
