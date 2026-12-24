package com.zapvideostreamer.core.playlist

enum class MediaStreamType(
    val displayName: String,
) {
    HLS("HLS"),
    DASH("DASH"),
    PROGRESSIVE("Video"),
    AUDIO("Audio"),
    SUBTITLE("Subtitles"),
    UNKNOWN("Media"),
    ;

    val isManifest: Boolean
        get() = this == HLS || this == DASH
}

enum class MediaOrigin {
    NETWORK,
    VIDEO_ELEMENT,
    JS_FETCH,
    JS_XHR,
    JS_MEDIA_SOURCE,
    PLAYER,
    SUBTITLE_TRACK,
}

enum class PlaylistKind {
    MASTER,
    MEDIA,
    UNKNOWN,
}

data class HlsKey(
    val method: String,
    val uri: String? = null,
    val iv: String? = null,
    val keyFormat: String? = null,
    val keyFormatVersions: String? = null,
) {
    val isNone: Boolean
        get() = method.equals("NONE", ignoreCase = true)
}

data class MediaRendition(
    val type: String,
    val groupId: String? = null,
    val name: String? = null,
    val language: String? = null,
    val uri: String? = null,
    val isDefault: Boolean = false,
    val isAutoselect: Boolean = false,
    val channels: String? = null,
    val forced: Boolean = false,
)

data class HlsVariant(
    val uri: String,
    val bandwidth: Long? = null,
    val averageBandwidth: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val frameRate: Double? = null,
    val codecs: String? = null,
    val audioGroup: String? = null,
    val subtitleGroup: String? = null,
) {
    val resolution: String?
        get() = if (width != null && height != null) "${width}x$height" else null
}

data class HlsSegment(
    val uri: String,
    val durationSeconds: Double? = null,
    val sequence: Long? = null,
    val title: String? = null,
    val byteRange: String? = null,
    val key: HlsKey? = null,
)

data class EncryptionInfo(
    val isEncrypted: Boolean = false,
    val aes128: Boolean = false,
    val sampleAes: Boolean = false,
    val drm: Boolean = false,
    val methods: Set<String> = emptySet(),
    val keyUris: List<String> = emptyList(),
    val keyFormats: List<String> = emptyList(),
) {
    companion object {
        val NONE = EncryptionInfo()

        fun fromHlsKeys(keys: List<HlsKey>): EncryptionInfo {
            val active = keys.filterNot { it.isNone }
            if (active.isEmpty()) return NONE
            val methods = active.map { it.method.uppercase() }.toSet()
            val keyFormats = active.mapNotNull { it.keyFormat?.takeIf(String::isNotBlank) }.distinct()
            val sampleAes = methods.any { it.contains("SAMPLE-AES") }
            val aes128 = methods.any { it == "AES-128" }
            val nonIdentityFormat = keyFormats.any { !it.equals("identity", ignoreCase = true) }
            return EncryptionInfo(
                isEncrypted = true,
                aes128 = aes128,
                sampleAes = sampleAes,
                drm = sampleAes || nonIdentityFormat,
                methods = methods,
                keyUris = active.mapNotNull { it.uri?.takeIf(String::isNotBlank) }.distinct(),
                keyFormats = keyFormats,
            )
        }

        fun fromDashProtectionSchemes(schemes: List<String>): EncryptionInfo {
            val distinct = schemes.filter { it.isNotBlank() }.distinct()
            if (distinct.isEmpty()) return NONE
            return EncryptionInfo(
                isEncrypted = true,
                aes128 = false,
                sampleAes = false,
                drm = true,
                methods = setOf("DASH-CENC"),
                keyFormats = distinct,
            )
        }
    }
}

data class HlsPlaylistInfo(
    val kind: PlaylistKind,
    val version: Int? = null,
    val targetDurationSeconds: Int? = null,
    val mediaSequence: Long? = null,
    val playlistType: String? = null,
    val isLive: Boolean = false,
    val ended: Boolean = false,
    val independentSegments: Boolean = false,
    val variants: List<HlsVariant> = emptyList(),
    val renditions: List<MediaRendition> = emptyList(),
    val segments: List<HlsSegment> = emptyList(),
    val keys: List<HlsKey> = emptyList(),
    val totalDurationSeconds: Double = 0.0,
) {
    val encryption: EncryptionInfo
        get() = EncryptionInfo.fromHlsKeys(keys)

    val subtitleRenditions: List<MediaRendition>
        get() = renditions.filter { it.type.equals("SUBTITLES", ignoreCase = true) }

    val audioRenditions: List<MediaRendition>
        get() = renditions.filter { it.type.equals("AUDIO", ignoreCase = true) }

    fun bestVariant(): HlsVariant? =
        variants.maxByOrNull { variant -> variant.bandwidth ?: variant.averageBandwidth ?: 0L }
}

data class DashRepresentation(
    val id: String? = null,
    val mimeType: String? = null,
    val codecs: String? = null,
    val bandwidth: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val language: String? = null,
    val baseUrl: String? = null,
    val segmentTemplateMedia: String? = null,
    val segmentTemplateInitialization: String? = null,
    val segmentTemplateStartNumber: Long? = null,
    val segmentTemplateDuration: Long? = null,
    val segmentTemplateTimescale: Long? = null,
    val contentProtections: List<String> = emptyList(),
) {
    val isVideo: Boolean
        get() = mimeType?.startsWith("video/") == true

    val isAudio: Boolean
        get() = mimeType?.startsWith("audio/") == true
}

data class DashManifestInfo(
    val type: String? = null,
    val isDynamic: Boolean = false,
    val durationSeconds: Double? = null,
    val minBufferTimeSeconds: Double? = null,
    val representations: List<DashRepresentation> = emptyList(),
    val protectionSchemes: List<String> = emptyList(),
) {
    val isEncrypted: Boolean
        get() = protectionSchemes.isNotEmpty()

    val encryption: EncryptionInfo
        get() = EncryptionInfo.fromDashProtectionSchemes(protectionSchemes)

    val videoRepresentations: List<DashRepresentation>
        get() = representations.filter { it.isVideo }

    val audioRepresentations: List<DashRepresentation>
        get() = representations.filter { it.isAudio }

    fun bestVideoRepresentation(): DashRepresentation? = videoRepresentations.maxByOrNull { it.bandwidth ?: 0L }
}

enum class MediaPlayability {
    UNKNOWN,
    PLAYABLE,
    UNPLAYABLE,
}

data class MediaStream(
    val id: String,
    val url: String,
    val pageUrl: String,
    val type: MediaStreamType,
    val origin: MediaOrigin,
    val title: String? = null,
    val mimeType: String? = null,
    val posterUrl: String? = null,
    val durationMs: Long? = null,
    val headers: Map<String, String> = emptyMap(),
    val cookies: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    val detectedAtMillis: Long = 0L,
    val encryption: EncryptionInfo = EncryptionInfo.NONE,
    val hls: HlsPlaylistInfo? = null,
    val dash: DashManifestInfo? = null,
    val blobUrl: String? = null,
    val player: String? = null,
    val playability: MediaPlayability = MediaPlayability.UNKNOWN,
    val playabilityReason: String? = null,
) {
    val isEncrypted: Boolean
        get() = encryption.isEncrypted
}
