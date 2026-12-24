package com.zapvideostreamer.app.browser

import android.content.SharedPreferences
import androidx.core.content.edit
import com.zapvideostreamer.core.playlist.EncryptionInfo
import com.zapvideostreamer.core.playlist.MediaOrigin
import com.zapvideostreamer.core.playlist.MediaPlayability
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class MediaFavoritesStore(
    private val preferences: SharedPreferences,
) {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    val streams: StateFlow<List<MediaStream>> = state.asStateFlow()

    fun toggle(stream: MediaStream): Boolean {
        if (stream.url.isBlank()) return false
        synchronized(lock) {
            val existing = state.value.firstOrNull { it.url == stream.url }
            val updated =
                if (existing != null) {
                    state.value.filterNot { it.url == stream.url }
                } else {
                    (listOf(stream) + state.value).take(MAX_ENTRIES)
                }
            state.value = updated
            persist(updated)
            return existing == null
        }
    }

    fun remove(url: String) {
        if (url.isBlank()) return
        synchronized(lock) {
            val updated = state.value.filterNot { it.url == url }
            state.value = updated
            persist(updated)
        }
    }

    private fun load(): List<MediaStream> {
        val raw = preferences.getString(KEY_STREAMS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val json = array.optJSONObject(index) ?: return@mapNotNull null
                streamFromJson(json)
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(streams: List<MediaStream>) {
        val array = JSONArray()
        streams.forEach { stream -> array.put(streamToJson(stream)) }
        preferences.edit { putString(KEY_STREAMS, array.toString()) }
    }

    private fun streamToJson(stream: MediaStream): JSONObject {
        val headers = JSONObject()
        stream.headers.forEach { (key, value) -> headers.put(key, value) }
        val encryption =
            JSONObject()
                .put("isEncrypted", stream.encryption.isEncrypted)
                .put("aes128", stream.encryption.aes128)
                .put("sampleAes", stream.encryption.sampleAes)
                .put("drm", stream.encryption.drm)
        return JSONObject()
            .put("id", stream.id)
            .put("url", stream.url)
            .put("pageUrl", stream.pageUrl)
            .put("type", stream.type.name)
            .put("origin", stream.origin.name)
            .put("title", stream.title ?: JSONObject.NULL)
            .put("mimeType", stream.mimeType ?: JSONObject.NULL)
            .put("posterUrl", stream.posterUrl ?: JSONObject.NULL)
            .put("durationMs", stream.durationMs ?: JSONObject.NULL)
            .put("headers", headers)
            .put("cookies", stream.cookies ?: JSONObject.NULL)
            .put("userAgent", stream.userAgent ?: JSONObject.NULL)
            .put("referer", stream.referer ?: JSONObject.NULL)
            .put("detectedAtMillis", stream.detectedAtMillis)
            .put("encryption", encryption)
            .put("blobUrl", stream.blobUrl ?: JSONObject.NULL)
            .put("player", stream.player ?: JSONObject.NULL)
            .put("playability", stream.playability.name)
            .put("playabilityReason", stream.playabilityReason ?: JSONObject.NULL)
    }

    @Suppress("ReturnCount")
    private fun streamFromJson(json: JSONObject): MediaStream? {
        val url = json.optString("url")
        if (url.isBlank()) return null
        val headers = linkedMapOf<String, String>()
        json.optJSONObject("headers")?.let { headerJson ->
            headerJson.keys().forEach { key -> headers[key] = headerJson.optString(key) }
        }
        val type =
            runCatching { MediaStreamType.valueOf(json.optString("type")) }
                .getOrDefault(MediaStreamType.UNKNOWN)
        val origin =
            runCatching { MediaOrigin.valueOf(json.optString("origin")) }
                .getOrDefault(MediaOrigin.NETWORK)
        val encryptionJson = json.optJSONObject("encryption")
        val encryption =
            EncryptionInfo(
                isEncrypted = encryptionJson?.optBoolean("isEncrypted", false) ?: false,
                aes128 = encryptionJson?.optBoolean("aes128", false) ?: false,
                sampleAes = encryptionJson?.optBoolean("sampleAes", false) ?: false,
                drm = encryptionJson?.optBoolean("drm", false) ?: false,
            )
        val playability =
            runCatching { MediaPlayability.valueOf(json.optString("playability")) }
                .getOrDefault(MediaPlayability.UNKNOWN)
        return MediaStream(
            id = json.optString("id").ifBlank { "favorite-${url.hashCode()}" },
            url = url,
            pageUrl = json.optString("pageUrl"),
            type = type,
            origin = origin,
            title = json.optStringOrNull("title"),
            mimeType = json.optStringOrNull("mimeType"),
            posterUrl = json.optStringOrNull("posterUrl"),
            durationMs = if (json.has("durationMs") && !json.isNull("durationMs")) json.optLong("durationMs") else null,
            headers = headers,
            cookies = json.optStringOrNull("cookies"),
            userAgent = json.optStringOrNull("userAgent"),
            referer = json.optStringOrNull("referer"),
            detectedAtMillis = json.optLong("detectedAtMillis", 0L),
            encryption = encryption,
            blobUrl = json.optStringOrNull("blobUrl"),
            player = json.optStringOrNull("player"),
            playability = playability,
            playabilityReason = json.optStringOrNull("playabilityReason"),
        )
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotEmpty() }
    }

    companion object {
        private const val KEY_STREAMS = "media_favorites_v1"
        private const val MAX_ENTRIES = 200
    }
}
