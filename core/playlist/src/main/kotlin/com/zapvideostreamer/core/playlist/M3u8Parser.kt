package com.zapvideostreamer.core.playlist

import java.net.URI

object M3u8Parser {
    fun parse(
        content: String,
        baseUrl: String? = null,
    ): HlsPlaylistInfo {
        val state = ParserState(baseUrl)
        for (rawLine in content.lineSequence()) {
            val line = rawLine.trim().removePrefix("\uFEFF")
            if (line.isEmpty()) continue
            if (line.startsWith("#")) state.handleTag(line) else state.handleUri(line)
        }
        return state.build()
    }

    fun parseAttributes(raw: String): Map<String, String> {
        val attributes = linkedMapOf<String, String>()
        var index = 0
        while (index < raw.length) {
            index = skipSeparators(raw, index)
            if (index >= raw.length) break
            val equalsIndex = raw.indexOf('=', index)
            if (equalsIndex < 0) {
                index = raw.length
            } else {
                val key = raw.substring(index, equalsIndex).trim()
                val value = readAttributeValue(raw, equalsIndex + 1)
                index = value.second
                if (key.isNotEmpty()) attributes[key.uppercase()] = value.first
            }
        }
        return attributes
    }

    private fun skipSeparators(
        raw: String,
        start: Int,
    ): Int {
        var index = start
        while (index < raw.length && (raw[index] == ',' || raw[index].isWhitespace())) index++
        return index
    }

    private fun readAttributeValue(
        raw: String,
        startIndex: Int,
    ): Pair<String, Int> {
        var index = startIndex
        if (index < raw.length && raw[index] == '"') {
            index++
            val valueStart = index
            while (index < raw.length && raw[index] != '"') index++
            val value = raw.substring(valueStart, index)
            if (index < raw.length) index++
            return value to index
        }
        val valueStart = index
        while (index < raw.length && raw[index] != ',') index++
        return raw.substring(valueStart, index).trim() to index
    }

    private class ParserState(
        private val baseUrl: String?,
    ) {
        private var version: Int? = null
        private var targetDuration: Int? = null
        private var mediaSequence: Long? = null
        private var playlistType: String? = null
        private var ended = false
        private var independentSegments = false
        private var totalDuration = 0.0
        private val variants = mutableListOf<HlsVariant>()
        private val renditions = mutableListOf<MediaRendition>()
        private val segments = mutableListOf<HlsSegment>()
        private val keys = mutableListOf<HlsKey>()
        private var pendingVariantAttributes: Map<String, String>? = null
        private var pendingDuration: Double? = null
        private var pendingTitle: String? = null
        private var pendingByteRange: String? = null
        private var pendingKey: HlsKey? = null

        fun handleTag(line: String) {
            val tag = line.substringBefore(':')
            val value = line.substringAfter(':', "")
            when (tag) {
                "#EXT-X-VERSION" -> version = value.trim().toIntOrNull()
                "#EXT-X-TARGETDURATION" -> targetDuration = value.trim().toIntOrNull()
                "#EXT-X-MEDIA-SEQUENCE" -> mediaSequence = value.trim().toLongOrNull()
                "#EXT-X-PLAYLIST-TYPE" -> playlistType = value.trim()
                "#EXT-X-ENDLIST" -> ended = true
                "#EXT-X-INDEPENDENT-SEGMENTS" -> independentSegments = true
                "#EXT-X-KEY", "#EXT-X-SESSION-KEY" -> handleKey(tag, value)
                "#EXT-X-MEDIA" -> renditions += parseRendition(value)
                "#EXT-X-STREAM-INF" -> pendingVariantAttributes = parseAttributes(value)
                "#EXTINF" -> handleExtInf(value)
                "#EXT-X-BYTERANGE" -> pendingByteRange = value.trim()
            }
        }

        fun handleUri(line: String) {
            val attributes = pendingVariantAttributes
            if (attributes != null) {
                variants += parseVariant(attributes, resolveUri(line))
                pendingVariantAttributes = null
                return
            }
            val duration = pendingDuration ?: return
            segments +=
                HlsSegment(
                    uri = resolveUri(line),
                    durationSeconds = duration,
                    sequence = (mediaSequence ?: 0L) + segments.size.toLong(),
                    title = pendingTitle,
                    byteRange = pendingByteRange,
                    key = pendingKey,
                )
            totalDuration += duration
            pendingDuration = null
            pendingTitle = null
            pendingByteRange = null
        }

        fun build(): HlsPlaylistInfo {
            val kind =
                when {
                    variants.isNotEmpty() -> PlaylistKind.MASTER
                    segments.isNotEmpty() || targetDuration != null || mediaSequence != null || ended ->
                        PlaylistKind.MEDIA
                    else -> PlaylistKind.UNKNOWN
                }
            val isLive =
                kind == PlaylistKind.MEDIA &&
                    !ended &&
                    !playlistType.equals("VOD", ignoreCase = true)
            return HlsPlaylistInfo(
                kind = kind,
                version = version,
                targetDurationSeconds = targetDuration,
                mediaSequence = mediaSequence,
                playlistType = playlistType,
                isLive = isLive,
                ended = ended,
                independentSegments = independentSegments,
                variants = variants.toList(),
                renditions = renditions.toList(),
                segments = segments.toList(),
                keys = keys.toList(),
                totalDurationSeconds = totalDuration,
            )
        }

        private fun handleKey(
            tag: String,
            value: String,
        ) {
            val key = parseKey(value)
            keys += key
            if (tag == "#EXT-X-KEY") {
                pendingKey = key.takeUnless { it.isNone }
            }
        }

        private fun handleExtInf(value: String) {
            val durationRaw = value.substringBefore(',').trim()
            pendingDuration = durationRaw.toDoubleOrNull() ?: 0.0
            pendingTitle = value.substringAfter(',', "").trim().takeIf { it.isNotEmpty() }
        }

        private fun parseKey(raw: String): HlsKey {
            val attributes = parseAttributes(raw)
            return HlsKey(
                method = attributes["METHOD"] ?: "NONE",
                uri = attributes["URI"]?.takeIf { it.isNotBlank() }?.let(::resolveUri),
                iv = attributes["IV"],
                keyFormat = attributes["KEYFORMAT"],
                keyFormatVersions = attributes["KEYFORMATVERSIONS"],
            )
        }

        private fun parseRendition(raw: String): MediaRendition {
            val attributes = parseAttributes(raw)
            return MediaRendition(
                type = attributes["TYPE"].orEmpty(),
                groupId = attributes["GROUP-ID"],
                name = attributes["NAME"],
                language = attributes["LANGUAGE"],
                uri = attributes["URI"]?.takeIf { it.isNotBlank() }?.let(::resolveUri),
                isDefault = attributes["DEFAULT"].equals("YES", ignoreCase = true),
                isAutoselect = attributes["AUTOSELECT"].equals("YES", ignoreCase = true),
                channels = attributes["CHANNELS"],
                forced = attributes["FORCED"].equals("YES", ignoreCase = true),
            )
        }

        private fun parseVariant(
            attributes: Map<String, String>,
            uri: String,
        ): HlsVariant {
            val resolution = parseResolution(attributes["RESOLUTION"])
            return HlsVariant(
                uri = uri,
                bandwidth = attributes["BANDWIDTH"]?.toLongOrNull(),
                averageBandwidth = attributes["AVERAGE-BANDWIDTH"]?.toLongOrNull(),
                width = resolution?.first,
                height = resolution?.second,
                frameRate = attributes["FRAME-RATE"]?.toDoubleOrNull(),
                codecs = attributes["CODECS"],
                audioGroup = attributes["AUDIO"],
                subtitleGroup = attributes["SUBTITLES"],
            )
        }

        private fun parseResolution(raw: String?): Pair<Int, Int>? =
            raw
                ?.lowercase()
                ?.split('x')
                ?.takeIf { it.size == 2 }
                ?.let { parts ->
                    val width = parts[0].trim().toIntOrNull()
                    val height = parts[1].trim().toIntOrNull()
                    if (width != null && height != null) width to height else null
                }

        private fun resolveUri(reference: String): String {
            val base = baseUrl ?: return reference
            return runCatching { URI(base).resolve(reference).toString() }.getOrDefault(reference)
        }
    }
}
