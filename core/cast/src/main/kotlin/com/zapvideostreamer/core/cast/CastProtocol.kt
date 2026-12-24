package com.zapvideostreamer.core.cast

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

object CastProtocol {
    const val VERSION = 1
    const val API_PREFIX = "/api/v1"
    const val SESSIONS_PATH = "$API_PREFIX/sessions"
    const val PAIR_CLAIM_PATH = "$API_PREFIX/pair/claim"
    const val PING_PATH = "$API_PREFIX/ping"
    const val HEADER_AUTH = "Authorization"
    const val HEADER_PROTOCOL = "X-WVC-Protocol"

    fun sessionPath(sessionId: String): String = "$SESSIONS_PATH/$sessionId"

    fun commandsPath(sessionId: String): String = "${sessionPath(sessionId)}/commands"

    fun eventsPath(sessionId: String): String = "${sessionPath(sessionId)}/events"

    fun bearer(token: String): String = "Bearer $token"

    fun isAuthorized(
        authorizationHeader: String?,
        token: String,
    ): Boolean {
        if (authorizationHeader == null) return false
        return MessageDigest.isEqual(
            bearer(token).toByteArray(Charsets.UTF_8),
            authorizationHeader.toByteArray(Charsets.UTF_8),
        )
    }
}

enum class HandoffMode {
    DIRECT,
    PROXY,
}

data class CastSubtitleTrack(
    val url: String,
    val label: String? = null,
    val language: String? = null,
    val mimeType: String? = null,
    val isDefault: Boolean = false,
)

data class CastQueueItem(
    val id: String,
    val title: String,
    val url: String,
    val type: String = "Media",
    val headers: Map<String, String> = emptyMap(),
    val mimeType: String? = null,
    val thumbnailUrl: String? = null,
    val durationMs: Long? = null,
    val subtitles: List<CastSubtitleTrack> = emptyList(),
)

data class CastSessionRequest(
    val protocolVersion: Int = CastProtocol.VERSION,
    val sessionId: String,
    val media: CastQueueItem,
    val handoffMode: HandoffMode,
    val queue: List<CastQueueItem> = listOf(media),
    val startPositionMs: Long = 0L,
    val autoplay: Boolean = true,
)

enum class PlaybackStatus {
    IDLE,
    BUFFERING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR,
}

data class PlaybackState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long? = null,
    val bufferedMs: Long? = null,
    val volume: Float = 1.0f,
    val playbackRate: Float = 1.0f,
)

sealed interface CastCommand {
    data class Play(
        val positionMs: Long? = null,
    ) : CastCommand

    data object Pause : CastCommand

    data class Seek(
        val positionMs: Long,
    ) : CastCommand

    data class SetVolume(
        val volume: Float,
    ) : CastCommand

    data class SetPlaybackRate(
        val playbackRate: Float,
    ) : CastCommand

    data object Stop : CastCommand

    data class LoadMedia(
        val item: CastQueueItem,
        val autoplay: Boolean = true,
        val startPositionMs: Long = 0L,
    ) : CastCommand

    data class EnqueueMedia(
        val item: CastQueueItem,
    ) : CastCommand

    data class RemoveQueueItem(
        val itemId: String,
    ) : CastCommand
}

data class CastCommandEnvelope(
    val sessionId: String,
    val sequence: Long,
    val command: CastCommand,
)

sealed interface CastEvent {
    data class SessionReady(
        val sessionId: String,
        val protocolVersion: Int,
    ) : CastEvent

    data class PlaybackUpdate(
        val sessionId: String,
        val state: PlaybackState,
    ) : CastEvent

    data class CommandAck(
        val sessionId: String,
        val sequence: Long,
        val success: Boolean,
        val error: String? = null,
    ) : CastEvent

    data class SessionEnded(
        val sessionId: String,
        val reason: String? = null,
    ) : CastEvent

    data class Error(
        val message: String,
    ) : CastEvent
}

data class CastSessionSnapshot(
    val sessionId: String,
    val media: CastQueueItem,
    val handoffMode: HandoffMode,
    val queue: List<CastQueueItem>,
    val playback: PlaybackState,
    val startPositionMs: Long,
    val autoplay: Boolean,
    val createdAtMillis: Long,
)

data class CastSessionAccepted(
    val sessionId: String,
    val protocolVersion: Int,
    val eventsPath: String,
)

data class CastPingResponse(
    val receiverId: String? = null,
    val receiverName: String? = null,
    val protocolVersion: Int = CastProtocol.VERSION,
    val pairingRequired: Boolean = true,
)

@Suppress("TooManyFunctions")
object CastJson {
    fun encodeSessionRequest(request: CastSessionRequest): String =
        JSONObject()
            .put("protocolVersion", request.protocolVersion)
            .put("sessionId", request.sessionId)
            .put("media", queueItemToJson(request.media))
            .put("handoffMode", request.handoffMode.name)
            .put("queue", JSONArray(request.queue.map(::queueItemToJson)))
            .put("startPositionMs", request.startPositionMs)
            .put("autoplay", request.autoplay)
            .toString()

    fun decodeSessionRequest(json: String): CastSessionRequest {
        val root = JSONObject(json)
        val media = queueItemFromJson(root.getJSONObject("media"))
        val queueJson = root.optJSONArray("queue")
        val queue =
            if (queueJson == null) {
                listOf(media)
            } else {
                (0 until queueJson.length()).map { queueItemFromJson(queueJson.getJSONObject(it)) }
            }
        return CastSessionRequest(
            protocolVersion = root.optInt("protocolVersion", CastProtocol.VERSION),
            sessionId = root.getString("sessionId"),
            media = media,
            handoffMode = HandoffMode.valueOf(root.optString("handoffMode", HandoffMode.DIRECT.name)),
            queue = queue,
            startPositionMs = root.optLong("startPositionMs", 0L),
            autoplay = root.optBoolean("autoplay", true),
        )
    }

    fun encodeSessionAccepted(accepted: CastSessionAccepted): String =
        JSONObject()
            .put("sessionId", accepted.sessionId)
            .put("protocolVersion", accepted.protocolVersion)
            .put("eventsPath", accepted.eventsPath)
            .toString()

    fun decodeSessionAccepted(json: String): CastSessionAccepted {
        val root = JSONObject(json)
        return CastSessionAccepted(
            sessionId = root.getString("sessionId"),
            protocolVersion = root.optInt("protocolVersion", CastProtocol.VERSION),
            eventsPath = root.optString("eventsPath", CastProtocol.eventsPath(root.getString("sessionId"))),
        )
    }

    fun encodeSessionSnapshot(snapshot: CastSessionSnapshot): String =
        JSONObject()
            .put("sessionId", snapshot.sessionId)
            .put("media", queueItemToJson(snapshot.media))
            .put("handoffMode", snapshot.handoffMode.name)
            .put("queue", JSONArray(snapshot.queue.map(::queueItemToJson)))
            .put("playback", playbackToJson(snapshot.playback))
            .put("startPositionMs", snapshot.startPositionMs)
            .put("autoplay", snapshot.autoplay)
            .put("createdAtMillis", snapshot.createdAtMillis)
            .toString()

    fun decodeSessionSnapshot(json: String): CastSessionSnapshot {
        val root = JSONObject(json)
        val queueJson = root.optJSONArray("queue") ?: JSONArray()
        return CastSessionSnapshot(
            sessionId = root.getString("sessionId"),
            media = queueItemFromJson(root.getJSONObject("media")),
            handoffMode = HandoffMode.valueOf(root.optString("handoffMode", HandoffMode.DIRECT.name)),
            queue = (0 until queueJson.length()).map { queueItemFromJson(queueJson.getJSONObject(it)) },
            playback = decodePlaybackState(root.optJSONObject("playback") ?: JSONObject()),
            startPositionMs = root.optLong("startPositionMs", 0L),
            autoplay = root.optBoolean("autoplay", true),
            createdAtMillis = root.optLong("createdAtMillis", 0L),
        )
    }

    fun encodePingResponse(response: CastPingResponse): String =
        JSONObject()
            .put("receiverId", response.receiverId ?: JSONObject.NULL)
            .put("receiverName", response.receiverName ?: JSONObject.NULL)
            .put("protocolVersion", response.protocolVersion)
            .put("pairingRequired", response.pairingRequired)
            .toString()

    fun decodePingResponse(json: String): CastPingResponse {
        val root = JSONObject(json)
        return CastPingResponse(
            receiverId = root.optStringOrNull("receiverId"),
            receiverName = root.optStringOrNull("receiverName"),
            protocolVersion = root.optInt("protocolVersion", CastProtocol.VERSION),
            pairingRequired = root.optBoolean("pairingRequired", true),
        )
    }

    fun encodePlaybackState(state: PlaybackState): String = playbackToJson(state).toString()

    fun decodePlaybackState(json: String): PlaybackState = decodePlaybackState(JSONObject(json))

    fun encodeCommand(command: CastCommand): String = commandToJson(command).toString()

    fun decodeCommand(json: String): CastCommand = commandFromJson(JSONObject(json))

    fun encodeEnvelope(envelope: CastCommandEnvelope): String =
        JSONObject()
            .put("sessionId", envelope.sessionId)
            .put("sequence", envelope.sequence)
            .put("command", commandToJson(envelope.command))
            .toString()

    fun decodeEnvelope(json: String): CastCommandEnvelope {
        val root = JSONObject(json)
        return CastCommandEnvelope(
            sessionId = root.getString("sessionId"),
            sequence = root.getLong("sequence"),
            command = commandFromJson(root.getJSONObject("command")),
        )
    }

    fun encodeEvent(event: CastEvent): String {
        val root = JSONObject()
        when (event) {
            is CastEvent.SessionReady -> {
                root.put("type", "sessionReady")
                root.put("sessionId", event.sessionId)
                root.put("protocolVersion", event.protocolVersion)
            }
            is CastEvent.PlaybackUpdate -> {
                root.put("type", "playbackUpdate")
                root.put("sessionId", event.sessionId)
                root.put("state", playbackToJson(event.state))
            }
            is CastEvent.CommandAck -> {
                root.put("type", "commandAck")
                root.put("sessionId", event.sessionId)
                root.put("sequence", event.sequence)
                root.put("success", event.success)
                if (event.error != null) root.put("error", event.error)
            }
            is CastEvent.SessionEnded -> {
                root.put("type", "sessionEnded")
                root.put("sessionId", event.sessionId)
                if (event.reason != null) root.put("reason", event.reason)
            }
            is CastEvent.Error -> {
                root.put("type", "error")
                root.put("message", event.message)
            }
        }
        return root.toString()
    }

    fun decodeEvent(json: String): CastEvent {
        val root = JSONObject(json)
        return when (root.optString("type")) {
            "sessionReady" ->
                CastEvent.SessionReady(
                    sessionId = root.getString("sessionId"),
                    protocolVersion = root.optInt("protocolVersion", CastProtocol.VERSION),
                )
            "playbackUpdate" ->
                CastEvent.PlaybackUpdate(
                    sessionId = root.getString("sessionId"),
                    state = decodePlaybackState(root.optJSONObject("state") ?: JSONObject()),
                )
            "commandAck" ->
                CastEvent.CommandAck(
                    sessionId = root.getString("sessionId"),
                    sequence = root.optLong("sequence", 0L),
                    success = root.optBoolean("success", false),
                    error = root.optStringOrNull("error"),
                )
            "sessionEnded" ->
                CastEvent.SessionEnded(
                    sessionId = root.getString("sessionId"),
                    reason = root.optStringOrNull("reason"),
                )
            "error" -> CastEvent.Error(root.optString("message", "Unknown error"))
            else -> throw IllegalArgumentException("Unknown cast event type")
        }
    }

    private fun queueItemToJson(item: CastQueueItem): JSONObject {
        val headers = JSONObject()
        item.headers.forEach { (key, value) -> headers.put(key, value) }
        return JSONObject()
            .put("id", item.id)
            .put("title", item.title)
            .put("url", item.url)
            .put("type", item.type)
            .put("headers", headers)
            .put("mimeType", item.mimeType ?: JSONObject.NULL)
            .put("thumbnailUrl", item.thumbnailUrl ?: JSONObject.NULL)
            .put("durationMs", item.durationMs ?: JSONObject.NULL)
            .put("subtitles", JSONArray(item.subtitles.map(::subtitleTrackToJson)))
    }

    private fun queueItemFromJson(json: JSONObject): CastQueueItem {
        val headers = linkedMapOf<String, String>()
        json.optJSONObject("headers")?.let { headerJson ->
            headerJson.keys().forEach { key -> headers[key] = headerJson.optString(key) }
        }
        return CastQueueItem(
            id = json.optString("id"),
            title = json.optString("title"),
            url = json.getString("url"),
            type = json.optString("type", "Media"),
            headers = headers,
            mimeType = json.optStringOrNull("mimeType"),
            thumbnailUrl = json.optStringOrNull("thumbnailUrl"),
            durationMs = if (json.has("durationMs") && !json.isNull("durationMs")) json.optLong("durationMs") else null,
            subtitles = parseSubtitles(json.optJSONArray("subtitles")),
        )
    }

    private fun subtitleTrackToJson(track: CastSubtitleTrack): JSONObject =
        JSONObject()
            .put("url", track.url)
            .put("label", track.label ?: JSONObject.NULL)
            .put("language", track.language ?: JSONObject.NULL)
            .put("mimeType", track.mimeType ?: JSONObject.NULL)
            .put("isDefault", track.isDefault)

    private fun parseSubtitles(array: JSONArray?): List<CastSubtitleTrack> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val json = array.optJSONObject(index) ?: return@mapNotNull null
            val url = json.optString("url")
            if (url.isBlank()) return@mapNotNull null
            CastSubtitleTrack(
                url = url,
                label = json.optStringOrNull("label"),
                language = json.optStringOrNull("language"),
                mimeType = json.optStringOrNull("mimeType"),
                isDefault = json.optBoolean("isDefault", false),
            )
        }
    }

    private fun playbackToJson(state: PlaybackState): JSONObject =
        JSONObject()
            .put("status", state.status.name)
            .put("positionMs", state.positionMs)
            .put("durationMs", state.durationMs ?: JSONObject.NULL)
            .put("bufferedMs", state.bufferedMs ?: JSONObject.NULL)
            .put("volume", state.volume.toDouble())
            .put("playbackRate", state.playbackRate.toDouble())

    private fun decodePlaybackState(json: JSONObject): PlaybackState =
        PlaybackState(
            status = PlaybackStatus.valueOf(json.optString("status", PlaybackStatus.IDLE.name)),
            positionMs = json.optLong("positionMs", 0L),
            durationMs = json.optLongOrNull("durationMs"),
            bufferedMs = json.optLongOrNull("bufferedMs"),
            volume = json.optDouble("volume", 1.0).toFloat(),
            playbackRate = json.optDouble("playbackRate", 1.0).toFloat(),
        )

    private fun commandToJson(command: CastCommand): JSONObject =
        when (command) {
            is CastCommand.Play ->
                JSONObject()
                    .put("type", "play")
                    .apply {
                        if (command.positionMs != null) put("positionMs", command.positionMs)
                    }
            CastCommand.Pause -> JSONObject().put("type", "pause")
            is CastCommand.Seek ->
                JSONObject()
                    .put("type", "seek")
                    .put("positionMs", command.positionMs)
            is CastCommand.SetVolume ->
                JSONObject()
                    .put("type", "setVolume")
                    .put("volume", command.volume.toDouble())
            is CastCommand.SetPlaybackRate ->
                JSONObject()
                    .put("type", "setPlaybackRate")
                    .put("playbackRate", command.playbackRate.toDouble())
            CastCommand.Stop -> JSONObject().put("type", "stop")
            is CastCommand.LoadMedia ->
                JSONObject()
                    .put("type", "loadMedia")
                    .put("item", queueItemToJson(command.item))
                    .put("autoplay", command.autoplay)
                    .put("startPositionMs", command.startPositionMs)
            is CastCommand.EnqueueMedia ->
                JSONObject()
                    .put("type", "enqueueMedia")
                    .put("item", queueItemToJson(command.item))
            is CastCommand.RemoveQueueItem ->
                JSONObject()
                    .put("type", "removeQueueItem")
                    .put("itemId", command.itemId)
        }

    private fun commandFromJson(json: JSONObject): CastCommand =
        when (val type = json.optString("type")) {
            "play" ->
                CastCommand.Play(
                    positionMs =
                        if (json.has("positionMs") &&
                            !json.isNull("positionMs")
                        ) {
                            json.optLong("positionMs")
                        } else {
                            null
                        },
                )
            "pause" -> CastCommand.Pause
            "seek" -> CastCommand.Seek(json.getLong("positionMs"))
            "setVolume" -> CastCommand.SetVolume(json.getDouble("volume").toFloat())
            "setPlaybackRate" -> CastCommand.SetPlaybackRate(json.getDouble("playbackRate").toFloat())
            "stop" -> CastCommand.Stop
            "loadMedia" ->
                CastCommand.LoadMedia(
                    item = queueItemFromJson(json.getJSONObject("item")),
                    autoplay = json.optBoolean("autoplay", true),
                    startPositionMs = json.optLong("startPositionMs", 0L),
                )
            "enqueueMedia" -> CastCommand.EnqueueMedia(queueItemFromJson(json.getJSONObject("item")))
            "removeQueueItem" -> CastCommand.RemoveQueueItem(json.getString("itemId"))
            else -> throw IllegalArgumentException("Unknown cast command type: $type")
        }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotEmpty() }
    }

    private fun JSONObject.optLongOrNull(key: String): Long? = if (!has(key) || isNull(key)) null else optLong(key)
}
