package com.zapvideostreamer.tv.receiver

import com.zapvideostreamer.core.cast.CastCommand
import com.zapvideostreamer.core.cast.CastProtocol
import com.zapvideostreamer.core.cast.CastQueueItem
import com.zapvideostreamer.core.cast.CastSessionRequest
import com.zapvideostreamer.core.cast.CastSubtitleTrack
import com.zapvideostreamer.core.cast.HandoffMode
import com.zapvideostreamer.core.playlist.MediaStreamType
import org.json.JSONObject

@Suppress("CyclomaticComplexMethod")
object CastConnectMapper {
    fun classifyMediaType(
        url: String,
        contentType: String?,
    ): MediaStreamType {
        val mime = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            mime.contains("mpegurl") || path.endsWith(".m3u8") || path.endsWith(".m3u") ->
                MediaStreamType.HLS
            mime.contains("dash+xml") || path.endsWith(".mpd") ->
                MediaStreamType.DASH
            mime.startsWith("audio/") ||
                path.endsWith(".mp3") ||
                path.endsWith(".m4a") ||
                path.endsWith(".aac") ||
                path.endsWith(".ogg") ||
                path.endsWith(".wav") ||
                path.endsWith(".flac") ->
                MediaStreamType.AUDIO
            mime.startsWith("video/") ||
                path.endsWith(".mp4") ||
                path.endsWith(".m4v") ||
                path.endsWith(".webm") ||
                path.endsWith(".mkv") ||
                path.endsWith(".mov") ->
                MediaStreamType.PROGRESSIVE
            else -> MediaStreamType.UNKNOWN
        }
    }

    @Suppress("ReturnCount")
    fun parseHeaders(customData: JSONObject?): Map<String, String> {
        if (customData == null) return emptyMap()
        val result = linkedMapOf<String, String>()
        val nested = customData.optJSONObject("headers")
        if (nested != null) {
            val keys = nested.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = nested.optString(key).takeIf { it.isNotBlank() } ?: continue
                result[key] = value
            }
            return result
        }
        val keys = customData.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = customData.opt(key)
            if (value is String && value.isNotBlank()) result[key] = value
        }
        return result
    }

    fun seekCommand(currentTimeMs: Long?): CastCommand.Seek? =
        currentTimeMs?.let { CastCommand.Seek(it.coerceAtLeast(0L)) }

    fun playbackRateCommand(playbackRate: Double?): CastCommand.SetPlaybackRate? =
        playbackRate?.let { CastCommand.SetPlaybackRate(it.coerceIn(0.25, 4.0).toFloat()) }

    fun buildSessionRequest(
        contentUrl: String,
        contentType: String?,
        title: String?,
        headers: Map<String, String>,
        subtitles: List<CastSubtitleTrack>,
        durationMs: Long?,
        startPositionMs: Long,
        autoplay: Boolean,
        sessionId: String,
        itemId: String,
    ): CastSessionRequest {
        val type = classifyMediaType(contentUrl, contentType)
        val resolvedTitle = title?.takeIf { it.isNotBlank() } ?: contentUrl
        val item =
            CastQueueItem(
                id = itemId,
                title = resolvedTitle,
                url = contentUrl,
                type = type.displayName,
                headers = headers,
                mimeType = contentType,
                durationMs = durationMs?.takeIf { it > 0L },
                subtitles = subtitles,
            )
        return CastSessionRequest(
            protocolVersion = CastProtocol.VERSION,
            sessionId = sessionId,
            media = item,
            handoffMode = HandoffMode.DIRECT,
            queue = listOf(item),
            startPositionMs = startPositionMs.coerceAtLeast(0L),
            autoplay = autoplay,
        )
    }
}
