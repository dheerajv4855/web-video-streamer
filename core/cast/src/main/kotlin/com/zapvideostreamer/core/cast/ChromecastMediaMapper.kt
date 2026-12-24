package com.zapvideostreamer.core.cast

import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType

enum class ChromecastReceiverKind {
    DEFAULT_MEDIA_RECEIVER,
    CUSTOM_CAF_RECEIVER,
    CAST_CONNECT,
}

enum class CastStreamType {
    BUFFERED,
    LIVE,
}

data class ChromecastOptions(
    val receiverApplicationId: String = ChromecastMediaMapper.DEFAULT_MEDIA_RECEIVER_APP_ID,
    val castConnectAppId: String? = null,
)

data class ChromecastPlan(
    val receiverKind: ChromecastReceiverKind,
    val appId: String,
    val contentUrl: String,
    val contentType: String,
    val streamType: CastStreamType,
    val title: String,
    val posterUrl: String? = null,
    val durationMs: Long? = null,
    val usesProxy: Boolean = false,
    val requestHeaders: Map<String, String> = emptyMap(),
    val unsupportedReason: String? = null,
) {
    val isSupported: Boolean
        get() = unsupportedReason == null
}

@Suppress("ReturnCount", "TooManyFunctions", "CyclomaticComplexMethod", "LongMethod")
object ChromecastMediaMapper {
    const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"

    fun plan(
        stream: MediaStream,
        options: ChromecastOptions = ChromecastOptions(),
        proxyRegistrar: (MediaStream) -> String? = { null },
    ): ChromecastPlan {
        val receiverKind =
            when {
                !options.castConnectAppId.isNullOrBlank() &&
                    options.receiverApplicationId == options.castConnectAppId ->
                    ChromecastReceiverKind.CAST_CONNECT
                options.receiverApplicationId == DEFAULT_MEDIA_RECEIVER_APP_ID ->
                    ChromecastReceiverKind.DEFAULT_MEDIA_RECEIVER
                else -> ChromecastReceiverKind.CUSTOM_CAF_RECEIVER
            }
        val title = stream.title?.takeIf { it.isNotBlank() } ?: stream.url
        val streamType = if (stream.hls?.isLive == true) CastStreamType.LIVE else CastStreamType.BUFFERED
        val contentType = resolveContentType(stream)
        if (!isPlayableUrl(stream.url)) {
            return unsupported(
                receiverKind = receiverKind,
                appId = options.receiverApplicationId,
                contentType = contentType ?: "application/octet-stream",
                streamType = streamType,
                title = title,
                reason = "Stream URL is not directly playable",
            )
        }
        if (contentType == null) {
            return unsupported(
                receiverKind = receiverKind,
                appId = options.receiverApplicationId,
                contentType = "application/octet-stream",
                streamType = streamType,
                title = title,
                reason = "Unsupported media type for Chromecast",
            )
        }
        val headers = mergedHeaders(stream)
        if (receiverKind == ChromecastReceiverKind.CAST_CONNECT) {
            return ChromecastPlan(
                receiverKind = receiverKind,
                appId = options.receiverApplicationId,
                contentUrl = stream.url,
                contentType = contentType,
                streamType = streamType,
                title = title,
                posterUrl = stream.posterUrl,
                durationMs = stream.durationMs,
                usesProxy = false,
                requestHeaders = headers,
            )
        }
        if (receiverKind == ChromecastReceiverKind.DEFAULT_MEDIA_RECEIVER && isDash(stream)) {
            return unsupported(
                receiverKind = receiverKind,
                appId = options.receiverApplicationId,
                contentType = contentType,
                streamType = streamType,
                title = title,
                reason = "DASH streams require a custom Cast receiver or Cast Connect",
            )
        }
        val needsProxy = headers.isNotEmpty()
        val contentUrl =
            if (needsProxy) {
                proxyRegistrar(stream) ?: return unsupported(
                    receiverKind = receiverKind,
                    appId = options.receiverApplicationId,
                    contentType = contentType,
                    streamType = streamType,
                    title = title,
                    reason = "Proxy server is unavailable for header replay",
                )
            } else {
                stream.url
            }
        return ChromecastPlan(
            receiverKind = receiverKind,
            appId = options.receiverApplicationId,
            contentUrl = contentUrl,
            contentType = contentType,
            streamType = streamType,
            title = title,
            posterUrl = stream.posterUrl,
            durationMs = stream.durationMs,
            usesProxy = needsProxy,
        )
    }

    private fun unsupported(
        receiverKind: ChromecastReceiverKind,
        appId: String,
        contentType: String,
        streamType: CastStreamType,
        title: String,
        reason: String,
    ): ChromecastPlan =
        ChromecastPlan(
            receiverKind = receiverKind,
            appId = appId,
            contentUrl = "",
            contentType = contentType,
            streamType = streamType,
            title = title,
            unsupportedReason = reason,
        )

    private fun isPlayableUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    private fun isDash(stream: MediaStream): Boolean =
        stream.type == MediaStreamType.DASH ||
            stream.mimeType?.contains("dash+xml", ignoreCase = true) == true ||
            urlPath(stream.url).endsWith(".mpd")

    private fun mergedHeaders(stream: MediaStream): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        stream.headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) headers[key] = value
        }
        stream.cookies?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
        stream.userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
        return headers
    }

    private fun resolveContentType(stream: MediaStream): String? {
        val mime = stream.mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        return when (stream.type) {
            MediaStreamType.HLS ->
                mime.takeIf { it.contains("mpegurl") } ?: "application/vnd.apple.mpegurl"
            MediaStreamType.DASH ->
                mime.takeIf { it.contains("dash+xml") } ?: "application/dash+xml"
            MediaStreamType.PROGRESSIVE ->
                mime.takeIf { it.startsWith("video/") } ?: videoContentType(stream.url)
            MediaStreamType.AUDIO ->
                mime.takeIf { it.startsWith("audio/") } ?: audioContentType(stream.url)
            MediaStreamType.SUBTITLE -> null
            MediaStreamType.UNKNOWN -> inferFromMimeOrExtension(mime, stream.url)
        }
    }

    private fun inferFromMimeOrExtension(
        mime: String,
        url: String,
    ): String? {
        if (mime.contains("mpegurl")) return "application/vnd.apple.mpegurl"
        if (mime.contains("dash+xml")) return "application/dash+xml"
        if (mime.startsWith("video/")) return mime
        if (mime.startsWith("audio/")) return mime
        val path = urlPath(url)
        return when {
            path.endsWith(".m3u8") || path.endsWith(".m3u") -> "application/vnd.apple.mpegurl"
            path.endsWith(".mpd") -> "application/dash+xml"
            path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
            path.endsWith(".webm") -> "video/webm"
            path.endsWith(".mp3") -> "audio/mpeg"
            path.endsWith(".m4a") || path.endsWith(".aac") -> "audio/mp4"
            path.endsWith(".ogg") || path.endsWith(".oga") -> "audio/ogg"
            path.endsWith(".wav") -> "audio/wav"
            path.endsWith(".flac") -> "audio/flac"
            else -> null
        }
    }

    private fun videoContentType(url: String): String =
        when {
            urlPath(url).endsWith(".webm") -> "video/webm"
            urlPath(url).endsWith(".mkv") -> "video/x-matroska"
            urlPath(url).endsWith(".mov") -> "video/quicktime"
            else -> "video/mp4"
        }

    private fun audioContentType(url: String): String =
        when {
            urlPath(url).endsWith(".mp3") -> "audio/mpeg"
            urlPath(url).endsWith(".m4a") || urlPath(url).endsWith(".aac") -> "audio/mp4"
            urlPath(url).endsWith(".ogg") || urlPath(url).endsWith(".oga") -> "audio/ogg"
            urlPath(url).endsWith(".wav") -> "audio/wav"
            urlPath(url).endsWith(".flac") -> "audio/flac"
            else -> "audio/mpeg"
        }

    private fun urlPath(url: String): String =
        runCatching { java.net.URI(url).path.orEmpty() }.getOrElse {
            url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
        }.lowercase()
}
