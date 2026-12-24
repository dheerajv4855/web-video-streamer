package com.zapvideostreamer.core.sniff

import com.zapvideostreamer.core.playlist.DashManifestParser
import com.zapvideostreamer.core.playlist.M3u8Parser
import com.zapvideostreamer.core.playlist.MediaOrigin
import com.zapvideostreamer.core.playlist.MediaPlayability
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.playlist.PlaylistKind
import com.zapvideostreamer.core.playlist.SubtitleConverter
import com.zapvideostreamer.core.playlist.SubtitleFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.net.URI

@Suppress("TooManyFunctions", "ReturnCount", "ComplexCondition", "LargeClass")
class MediaSniffer(
    private val manifestFetcher: ManifestFetcher? = null,
    private val requestFilter: (url: String, pageUrl: String) -> Boolean = { _, _ -> true },
    private val cookieProvider: (url: String) -> String? = { null },
    private val userAgentProvider: () -> String? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class PendingBlob(
        val blobUrl: String,
        val pageUrl: String,
        val mimeType: String? = null,
        val posterUrl: String? = null,
        val durationMs: Long? = null,
        val title: String? = null,
        val player: String? = null,
        val detectedAtMillis: Long = 0L,
    )

    private val lock = Any()
    private val _streams = MutableStateFlow<List<MediaStream>>(emptyList())
    val streams: StateFlow<List<MediaStream>> = _streams.asStateFlow()
    private val pendingBlobs = mutableListOf<PendingBlob>()
    private var nextId = 1L

    fun onNetworkRequest(request: MediaRequestInfo): MediaStream? {
        val headers = request.headers
        val classification =
            MediaRequestClassifier.classify(
                url = request.url,
                contentType = request.contentType,
                accept = headers.headerValue("Accept"),
            ) ?: return null
        if (classification.isSegment || !requestFilter(request.url, request.pageUrl)) return null
        val stream =
            newStream(
                url = request.url,
                pageUrl = request.pageUrl,
                type = classification.type,
                origin = MediaOrigin.NETWORK,
                mimeType = request.contentType,
                headers = headers,
            )
        return upsert(stream)
    }

    fun onJsReport(
        payloadJson: String,
        pageUrl: String?,
    ): List<MediaStream> {
        val json = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return emptyList()
        val page = pageUrl?.takeIf { it.isNotBlank() } ?: json.optStringOrNull("pageUrl").orEmpty()
        return when (json.optString("kind")) {
            "video" -> handleVideo(json, page)
            "track" -> handleTrack(json, page)
            "fetch" -> handleFetchLike(json, page, MediaOrigin.JS_FETCH)
            "xhr" -> handleFetchLike(json, page, MediaOrigin.JS_XHR)
            "mediaSource" -> handleMediaSource(json, page)
            "player" -> handlePlayer(json, page)
            else -> emptyList()
        }
    }

    suspend fun inspectManifest(streamId: String): MediaStream? {
        val stream = synchronized(lock) { _streams.value.firstOrNull { it.id == streamId } } ?: return null
        val fetcher = manifestFetcher ?: return null
        val headers =
            stream.headers +
                (stream.referer?.takeIf { it.isNotBlank() }?.let { mapOf("Referer" to it) } ?: emptyMap())
        val result =
            runCatching {
                fetcher.fetch(
                    url = stream.url,
                    headers = headers,
                    cookies = stream.cookies,
                    userAgent = stream.userAgent,
                    referer = stream.referer,
                )
            }.getOrNull()
        if (result == null) {
            markUnplayable(streamId, "Could not load stream manifest")
            return null
        }
        return ingestManifest(streamId, result.body, result.contentType)
    }

    fun ingestManifest(
        streamId: String,
        body: String,
        contentType: String? = null,
    ): MediaStream? {
        val stream = synchronized(lock) { _streams.value.firstOrNull { it.id == streamId } } ?: return null
        val trimmed = body.trimStart('\uFEFF', ' ', '\n', '\r')
        val mime = contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
        val looksHls = stream.type == MediaStreamType.HLS && !trimmed.startsWith("<")
        val looksDash = stream.type == MediaStreamType.DASH && trimmed.startsWith("<")
        return when {
            looksDash || trimmed.contains("<MPD") || mime?.contains("dash+xml", ignoreCase = true) == true ->
                ingestDash(stream, body, mime)
            looksHls || trimmed.startsWith("#EXTM3U") || mime?.contains("mpegurl", ignoreCase = true) == true ->
                ingestHls(stream, body, mime)
            else -> markUnplayable(streamId, "Not a valid media manifest")
        }
    }

    suspend fun extractSubtitleAsWebVtt(streamId: String): String? {
        val stream = synchronized(lock) { _streams.value.firstOrNull { it.id == streamId } } ?: return null
        if (stream.type != MediaStreamType.SUBTITLE) return null
        val fetcher = manifestFetcher ?: return null
        val result =
            runCatching {
                fetcher.fetch(
                    url = stream.url,
                    headers = stream.headers,
                    cookies = stream.cookies,
                    userAgent = stream.userAgent,
                    referer = stream.referer,
                )
            }.getOrNull() ?: return null
        val format =
            SubtitleConverter.detectFormat(result.contentType)
                ?: SubtitleConverter.detectFormat(result.url)
                ?: SubtitleConverter.detectFormat(stream.url)
                ?: SubtitleFormat.SRT
        return SubtitleConverter.convert(result.body, format, SubtitleFormat.WEBVTT)
    }

    fun removeStream(streamId: String) {
        synchronized(lock) {
            _streams.value = _streams.value.filterNot { it.id == streamId }
        }
    }

    fun clear() {
        synchronized(lock) {
            _streams.value = emptyList()
            pendingBlobs.clear()
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun ingestHls(
        stream: MediaStream,
        body: String,
        mime: String?,
    ): MediaStream {
        val playlist = M3u8Parser.parse(body, stream.url)
        if (playlist.kind == PlaylistKind.UNKNOWN) {
            return markUnplayable(stream.id, "Invalid HLS playlist") ?: stream
        }
        val durationMs =
            stream.durationMs
                ?: playlist.totalDurationSeconds
                    .takeIf { it > 0.0 }
                    ?.let { (it * 1000.0).toLong() }
        val encryption =
            if (playlist.encryption.isEncrypted) {
                playlist.encryption
            } else {
                stream.encryption
            }
        val hasPlayableContent =
            playlist.variants.isNotEmpty() ||
                playlist.segments.isNotEmpty() ||
                playlist.totalDurationSeconds > 0.0 ||
                playlist.isLive
        val playability =
            when {
                encryption.drm -> MediaPlayability.UNPLAYABLE
                !hasPlayableContent -> MediaPlayability.UNPLAYABLE
                else -> MediaPlayability.PLAYABLE
            }
        val reason =
            when {
                encryption.drm -> "DRM protected stream"
                !hasPlayableContent -> "HLS playlist has no playable tracks"
                else -> null
            }
        val updated =
            stream.copy(
                type = MediaStreamType.HLS,
                hls = playlist,
                mimeType = stream.mimeType ?: mime ?: "application/vnd.apple.mpegurl",
                durationMs = durationMs,
                encryption = encryption,
                playability = playability,
                playabilityReason = reason,
            )
        return upsert(updated)
    }

    @Suppress("CyclomaticComplexMethod")
    private fun ingestDash(
        stream: MediaStream,
        body: String,
        mime: String?,
    ): MediaStream {
        val manifest = DashManifestParser.parse(body, stream.url)
        if (manifest.representations.isEmpty() && manifest.protectionSchemes.isEmpty() && manifest.type == null) {
            return markUnplayable(stream.id, "Invalid DASH manifest") ?: stream
        }
        val durationMs =
            stream.durationMs
                ?: manifest.durationSeconds
                    ?.takeIf { it > 0.0 }
                    ?.let { (it * 1000.0).toLong() }
        val encryption =
            if (manifest.encryption.isEncrypted) {
                manifest.encryption
            } else {
                stream.encryption
            }
        val playability =
            when {
                encryption.drm -> MediaPlayability.UNPLAYABLE
                manifest.representations.isEmpty() -> MediaPlayability.UNPLAYABLE
                else -> MediaPlayability.PLAYABLE
            }
        val reason =
            when {
                encryption.drm -> "DRM protected stream"
                manifest.representations.isEmpty() -> "DASH manifest has no playable representations"
                else -> null
            }
        val updated =
            stream.copy(
                type = MediaStreamType.DASH,
                dash = manifest,
                mimeType = stream.mimeType ?: mime ?: "application/dash+xml",
                durationMs = durationMs,
                encryption = encryption,
                playability = playability,
                playabilityReason = reason,
            )
        return upsert(updated)
    }

    private fun handleVideo(
        json: JSONObject,
        page: String,
    ): List<MediaStream> {
        val rawSource = json.optStringOrNull("currentSrc") ?: json.optStringOrNull("src") ?: return emptyList()
        val url = resolveUrl(page, rawSource)
        val poster = json.optStringOrNull("poster")?.let { resolveUrl(page, it) }
        val durationMs = json.optDoubleOrNull("duration")?.takeIf { it.isFinite() && it > 0.0 }?.times(1000.0)?.toLong()
        val title = json.optStringOrNull("title")
        if (url.startsWith("blob:")) {
            val pending =
                PendingBlob(
                    blobUrl = url,
                    pageUrl = page,
                    mimeType = json.optStringOrNull("mimeType"),
                    posterUrl = poster,
                    durationMs = durationMs,
                    title = title,
                    detectedAtMillis = clock(),
                )
            val manifest = findLatestManifest(page, null)
            if (manifest != null) return listOf(applyBlobToStream(manifest, pending))
            addPendingBlob(pending)
            return emptyList()
        }
        if (!isHttpUrl(url) || !requestFilter(url, page)) return emptyList()
        val classification = MediaRequestClassifier.classify(url, json.optStringOrNull("mimeType"))
        if (classification?.isSegment == true) return emptyList()
        val type = classification?.type ?: MediaStreamType.UNKNOWN
        return listOf(
            upsert(
                newStream(
                    url = url,
                    pageUrl = page,
                    type = type,
                    origin = MediaOrigin.VIDEO_ELEMENT,
                    title = title,
                    mimeType = json.optStringOrNull("mimeType"),
                    posterUrl = poster,
                    durationMs = durationMs,
                ),
            ),
        )
    }

    private fun handleTrack(
        json: JSONObject,
        page: String,
    ): List<MediaStream> {
        val rawSource = json.optStringOrNull("src") ?: return emptyList()
        val url = resolveUrl(page, rawSource)
        if (!isHttpUrl(url) || !requestFilter(url, page)) return emptyList()
        val title = json.optStringOrNull("label") ?: json.optStringOrNull("language")
        return listOf(
            upsert(
                newStream(
                    url = url,
                    pageUrl = page,
                    type = MediaStreamType.SUBTITLE,
                    origin = MediaOrigin.SUBTITLE_TRACK,
                    title = title,
                    mimeType = MediaRequestClassifier.classify(url)?.let { mediaTypeToMime(it.type) },
                ),
            ),
        )
    }

    private fun handleFetchLike(
        json: JSONObject,
        page: String,
        origin: MediaOrigin,
    ): List<MediaStream> {
        val rawUrl = json.optStringOrNull("url") ?: return emptyList()
        val url = resolveUrl(page, rawUrl)
        if (!isHttpUrl(url) || !requestFilter(url, page)) return emptyList()
        val headers = parseHeaders(json.opt("headers"))
        val contentType = json.optStringOrNull("contentType")
        val classification = MediaRequestClassifier.classify(url, contentType, headers.headerValue("Accept"))
        if (classification == null || classification.isSegment) return emptyList()
        val stream =
            newStream(
                url = url,
                pageUrl = page,
                type = classification.type,
                origin = origin,
                title = json.optStringOrNull("title"),
                mimeType = contentType,
                headers = headers,
            )
        return listOf(upsert(stream))
    }

    private fun handleMediaSource(
        json: JSONObject,
        page: String,
    ): List<MediaStream> {
        val blobUrl = json.optStringOrNull("blobUrl")
        val mime = json.optStringOrNull("mime")
        val player = json.optStringOrNull("player")
        val title = json.optStringOrNull("title")
        val manifestRaw = json.optStringOrNull("manifestUrl")
        val pending =
            PendingBlob(
                blobUrl = blobUrl.orEmpty(),
                pageUrl = page,
                mimeType = mime,
                title = title,
                player = player,
                detectedAtMillis = clock(),
            )
        if (manifestRaw != null) {
            val manifest = upsertManifestUrl(manifestRaw, page, player, title)
            if (manifest != null) return listOf(applyBlobToStream(manifest, pending))
        }
        val existing = findLatestManifest(page, player)
        if (existing != null && blobUrl != null) return listOf(applyBlobToStream(existing, pending))
        if (blobUrl != null) addPendingBlob(pending)
        return emptyList()
    }

    private fun handlePlayer(
        json: JSONObject,
        page: String,
    ): List<MediaStream> {
        val rawUrl = json.optStringOrNull("url") ?: return emptyList()
        val player = json.optStringOrNull("player")
        val manifest = upsertManifestUrl(rawUrl, page, player, json.optStringOrNull("title")) ?: return emptyList()
        return listOf(mergeLatestPendingBlob(manifest, page))
    }

    private fun upsertManifestUrl(
        rawUrl: String,
        page: String,
        player: String?,
        title: String?,
    ): MediaStream? {
        val url = resolveUrl(page, rawUrl)
        if (!isHttpUrl(url) || !requestFilter(url, page)) return null
        val classification = MediaRequestClassifier.classify(url)
        if (classification?.isSegment == true) return null
        val type = classification?.type ?: playerToType(player)
        return upsert(
            newStream(
                url = url,
                pageUrl = page,
                type = type,
                origin = MediaOrigin.PLAYER,
                title = title,
                player = player,
            ),
        )
    }

    private fun newStream(
        url: String,
        pageUrl: String,
        type: MediaStreamType,
        origin: MediaOrigin,
        title: String? = null,
        mimeType: String? = null,
        posterUrl: String? = null,
        durationMs: Long? = null,
        headers: Map<String, String> = emptyMap(),
        player: String? = null,
    ): MediaStream {
        val playability =
            when {
                type == MediaStreamType.SUBTITLE -> MediaPlayability.UNPLAYABLE
                !isHttpUrl(url) -> MediaPlayability.UNPLAYABLE
                type == MediaStreamType.PROGRESSIVE || type == MediaStreamType.AUDIO ->
                    MediaPlayability.PLAYABLE
                type.isManifest -> MediaPlayability.UNKNOWN
                else -> MediaPlayability.UNKNOWN
            }
        val reason =
            when {
                type == MediaStreamType.SUBTITLE -> "Subtitle track"
                !isHttpUrl(url) -> "Unsupported stream URL"
                else -> null
            }
        return MediaStream(
            id = "",
            url = url,
            pageUrl = pageUrl,
            type = type,
            origin = origin,
            title = title,
            mimeType = mimeType,
            posterUrl = posterUrl,
            durationMs = durationMs,
            headers = headers,
            cookies = cookieProvider(url)?.takeIf { it.isNotBlank() } ?: headers.headerValue("Cookie"),
            userAgent = headers.headerValue("User-Agent") ?: userAgentProvider()?.takeIf { it.isNotBlank() },
            referer = headers.headerValue("Referer") ?: pageUrl.takeIf { it.isNotBlank() },
            detectedAtMillis = clock(),
            player = player,
            playability = playability,
            playabilityReason = reason,
        )
    }

    private fun markUnplayable(
        streamId: String,
        reason: String,
    ): MediaStream? =
        synchronized(lock) {
            val current = _streams.value
            val index = current.indexOfFirst { it.id == streamId }
            if (index < 0) return null
            val updated =
                current[index].copy(
                    playability = MediaPlayability.UNPLAYABLE,
                    playabilityReason = reason,
                )
            _streams.value = current.toMutableList().apply { set(index, updated) }
            updated
        }

    private fun upsert(candidate: MediaStream): MediaStream =
        synchronized(lock) {
            val current = _streams.value
            val existingIndex =
                current.indexOfFirst {
                    it.id == candidate.id &&
                        candidate.id.isNotEmpty() ||
                        it.url == candidate.url
                }
            if (existingIndex >= 0) {
                val merged = merge(current[existingIndex], candidate)
                val updated = current.toMutableList().apply { set(existingIndex, merged) }
                _streams.value = updated.sortedByDescending { it.detectedAtMillis }
                merged
            } else {
                val withId = candidate.copy(id = candidate.id.ifBlank { "media-${nextId++}" })
                _streams.value = (current + withId).sortedByDescending { it.detectedAtMillis }
                withId
            }
        }

    @Suppress("CyclomaticComplexMethod")
    private fun merge(
        existing: MediaStream,
        incoming: MediaStream,
    ): MediaStream =
        existing.copy(
            pageUrl = incoming.pageUrl.ifBlank { existing.pageUrl },
            type = if (existing.type == MediaStreamType.UNKNOWN) incoming.type else existing.type,
            origin = existing.origin,
            title = incoming.title?.takeIf { it.isNotBlank() } ?: existing.title,
            mimeType = incoming.mimeType?.takeIf { it.isNotBlank() } ?: existing.mimeType,
            posterUrl = incoming.posterUrl ?: existing.posterUrl,
            durationMs = incoming.durationMs ?: existing.durationMs,
            headers = existing.headers + incoming.headers,
            cookies = incoming.cookies?.takeIf { it.isNotBlank() } ?: existing.cookies,
            userAgent = incoming.userAgent?.takeIf { it.isNotBlank() } ?: existing.userAgent,
            referer = incoming.referer?.takeIf { it.isNotBlank() } ?: existing.referer,
            detectedAtMillis = maxOf(existing.detectedAtMillis, incoming.detectedAtMillis),
            encryption =
                if (incoming.encryption.isEncrypted) {
                    incoming.encryption
                } else {
                    existing.encryption
                },
            hls = incoming.hls ?: existing.hls,
            dash = incoming.dash ?: existing.dash,
            blobUrl = incoming.blobUrl ?: existing.blobUrl,
            player = incoming.player ?: existing.player,
            playability =
                if (incoming.playability != MediaPlayability.UNKNOWN) {
                    incoming.playability
                } else {
                    existing.playability
                },
            playabilityReason =
                if (incoming.playability != MediaPlayability.UNKNOWN) {
                    incoming.playabilityReason
                } else {
                    existing.playabilityReason
                },
        )

    private fun findLatestManifest(
        page: String,
        player: String?,
    ): MediaStream? =
        synchronized(lock) {
            _streams.value.firstOrNull { stream ->
                stream.pageUrl == page &&
                    stream.type.isManifest &&
                    (player == null || stream.player == null || stream.player == player)
            }
        }

    private fun addPendingBlob(blob: PendingBlob) {
        synchronized(lock) {
            val existing =
                pendingBlobs.firstOrNull {
                    it.pageUrl == blob.pageUrl &&
                        (it.blobUrl == blob.blobUrl || blob.blobUrl.isBlank() || it.blobUrl.isBlank())
                }
            if (existing != null) {
                pendingBlobs.remove(existing)
                pendingBlobs +=
                    existing.copy(
                        blobUrl = existing.blobUrl.ifBlank { blob.blobUrl },
                        mimeType = blob.mimeType ?: existing.mimeType,
                        posterUrl = blob.posterUrl ?: existing.posterUrl,
                        durationMs = blob.durationMs ?: existing.durationMs,
                        title = blob.title ?: existing.title,
                        player = blob.player ?: existing.player,
                        detectedAtMillis = maxOf(existing.detectedAtMillis, blob.detectedAtMillis),
                    )
            } else {
                pendingBlobs += blob
            }
            while (pendingBlobs.size > MAX_PENDING_BLOBS) {
                pendingBlobs.removeAt(0)
            }
        }
    }

    private fun mergeLatestPendingBlob(
        stream: MediaStream,
        page: String,
    ): MediaStream {
        val pending =
            synchronized(lock) {
                pendingBlobs.filter { it.pageUrl == page }.maxByOrNull { it.detectedAtMillis }
            } ?: return stream
        return applyBlobToStream(stream, pending)
    }

    private fun applyBlobToStream(
        stream: MediaStream,
        blob: PendingBlob,
    ): MediaStream {
        val merged =
            upsert(
                stream.copy(
                    mimeType = stream.mimeType ?: blob.mimeType,
                    posterUrl = stream.posterUrl ?: blob.posterUrl,
                    durationMs = stream.durationMs ?: blob.durationMs,
                    title = stream.title ?: blob.title,
                    blobUrl = stream.blobUrl ?: blob.blobUrl.takeIf { it.isNotBlank() },
                    player = stream.player ?: blob.player,
                    detectedAtMillis = maxOf(stream.detectedAtMillis, blob.detectedAtMillis),
                ),
            )
        synchronized(lock) {
            pendingBlobs.removeAll { it.pageUrl == blob.pageUrl && it.blobUrl == blob.blobUrl }
        }
        return merged
    }

    private fun parseHeaders(raw: Any?): Map<String, String> {
        val json =
            when (raw) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            } ?: return emptyMap()
        val result = linkedMapOf<String, String>()
        val keys = json.keys()
        while (keys.hasNext() && result.size < MAX_HEADERS) {
            val key = keys.next()
            val value = json.optString(key).takeIf { it.isNotBlank() } ?: continue
            result[key] = value
        }
        return result
    }

    private fun playerToType(player: String?): MediaStreamType =
        when (player?.lowercase()) {
            "hls.js", "hls" -> MediaStreamType.HLS
            "dash.js", "dashjs", "dash" -> MediaStreamType.DASH
            else -> MediaStreamType.UNKNOWN
        }

    private fun mediaTypeToMime(type: MediaStreamType): String? =
        when (type) {
            MediaStreamType.SUBTITLE -> "text/vtt"
            else -> null
        }

    private fun resolveUrl(
        pageUrl: String,
        reference: String,
    ): String {
        if (reference.startsWith("http://") ||
            reference.startsWith("https://") ||
            reference.startsWith("blob:") ||
            reference.startsWith("data:")
        ) {
            return reference
        }
        if (pageUrl.isBlank()) return reference
        return runCatching { URI(pageUrl).resolve(reference).toString() }.getOrDefault(reference)
    }

    private fun isHttpUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    private fun Map<String, String>.headerValue(name: String): String? =
        entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        return optDouble(key).takeIf { !it.isNaN() }
    }

    companion object {
        private const val MAX_PENDING_BLOBS = 16
        private const val MAX_HEADERS = 100
    }
}
