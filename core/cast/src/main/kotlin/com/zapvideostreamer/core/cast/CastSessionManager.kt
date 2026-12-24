package com.zapvideostreamer.core.cast

import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.proxy.LocalProxyServer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class CastSession(
    val id: String,
    val media: CastQueueItem,
    val queue: List<CastQueueItem>,
    val queueIndex: Int,
    val handoffMode: HandoffMode,
    val playback: PlaybackState = PlaybackState(),
    val autoplay: Boolean = true,
    val createdAtMillis: Long = 0L,
    val receiverLabel: String? = null,
) {
    val currentItem: CastQueueItem
        get() = queue.getOrNull(queueIndex) ?: media

    val hasNext: Boolean
        get() = queueIndex < queue.lastIndex

    val hasPrevious: Boolean
        get() = queueIndex > 0

    fun toSnapshot(): CastSessionSnapshot =
        CastSessionSnapshot(
            sessionId = id,
            media = currentItem,
            handoffMode = handoffMode,
            queue = queue,
            playback = playback,
            startPositionMs = playback.positionMs,
            autoplay = autoplay,
            createdAtMillis = createdAtMillis,
        )
}

@Suppress("TooManyFunctions", "ReturnCount")
class CastSessionManager(
    private val proxyServerProvider: () -> LocalProxyServer? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
) {
    private val lock = Any()
    private val _state = MutableStateFlow<CastSession?>(null)
    val state: StateFlow<CastSession?> = _state.asStateFlow()
    private val _commands = MutableSharedFlow<CastCommandEnvelope>(extraBufferCapacity = 64)
    val commands: SharedFlow<CastCommandEnvelope> = _commands.asSharedFlow()
    private var sequence = 0L

    @Suppress("ReturnCount")
    fun startSession(
        stream: MediaStream,
        options: HandoffOptions = HandoffOptions(),
        autoplay: Boolean = true,
        receiverLabel: String? = null,
    ): CastSession {
        val prepared = prepareItem(stream, options)
        val sessionId = idGenerator()
        val item = prepared.first
        val session =
            CastSession(
                id = sessionId,
                media = item,
                queue = listOf(item),
                queueIndex = 0,
                handoffMode = prepared.second,
                playback = PlaybackState(status = if (autoplay) PlaybackStatus.BUFFERING else PlaybackStatus.IDLE),
                autoplay = autoplay,
                createdAtMillis = clock(),
                receiverLabel = receiverLabel,
            )
        synchronized(lock) {
            _state.value = session
        }
        return session
    }

    fun stopSession(): Boolean {
        val envelope =
            synchronized(lock) {
                val session = _state.value ?: return false
                sequence++
                val command = CastCommandEnvelope(session.id, sequence, CastCommand.Stop)
                _state.value = null
                command
            }
        _commands.tryEmit(envelope)
        return true
    }

    fun play(positionMs: Long? = null): Boolean =
        updateActive { session ->
            val updated =
                session.copy(
                    playback =
                        session.playback.copy(
                            status = PlaybackStatus.PLAYING,
                            positionMs = positionMs?.coerceAtLeast(0L) ?: session.playback.positionMs,
                        ),
                )
            updated to CastCommand.Play(positionMs)
        }

    fun pause(): Boolean =
        updateActive { session ->
            session.copy(playback = session.playback.copy(status = PlaybackStatus.PAUSED)) to CastCommand.Pause
        }

    fun seekTo(positionMs: Long): Boolean =
        updateActive { session ->
            val position = positionMs.coerceAtLeast(0L)
            session.copy(playback = session.playback.copy(positionMs = position)) to CastCommand.Seek(position)
        }

    fun setVolume(volume: Float): Boolean =
        updateActive { session ->
            val clamped = volume.coerceIn(0f, 1f)
            session.copy(playback = session.playback.copy(volume = clamped)) to CastCommand.SetVolume(clamped)
        }

    fun setPlaybackRate(rate: Float): Boolean =
        updateActive { session ->
            val clamped = rate.coerceIn(0.25f, 4f)
            session.copy(playback = session.playback.copy(playbackRate = clamped)) to
                CastCommand.SetPlaybackRate(clamped)
        }

    fun enqueue(
        stream: MediaStream,
        options: HandoffOptions = HandoffOptions(),
    ): CastQueueItem? {
        val prepared = prepareItem(stream, options)
        val item = prepared.first
        val envelope =
            synchronized(lock) {
                val session = _state.value ?: return null
                _state.value = session.copy(queue = session.queue + item)
                sequence++
                CastCommandEnvelope(session.id, sequence, CastCommand.EnqueueMedia(item))
            }
        _commands.tryEmit(envelope)
        return item
    }

    fun selectQueueItem(
        itemId: String,
        autoplay: Boolean = true,
    ): Boolean =
        updateActive { session ->
            val index = session.queue.indexOfFirst { it.id == itemId }
            if (index < 0) return@updateActive null
            val item = session.queue[index]
            val updated =
                session.copy(
                    media = item,
                    queueIndex = index,
                    playback =
                        PlaybackState(
                            status = if (autoplay) PlaybackStatus.BUFFERING else PlaybackStatus.IDLE,
                            volume = session.playback.volume,
                            playbackRate = session.playback.playbackRate,
                        ),
                )
            updated to CastCommand.LoadMedia(item = item, autoplay = autoplay, startPositionMs = 0L)
        }

    fun next(): Boolean {
        val nextId =
            synchronized(lock) {
                val session = _state.value ?: return false
                session.queue.getOrNull(session.queueIndex + 1)?.id
            } ?: return false
        return selectQueueItem(nextId)
    }

    fun previous(): Boolean {
        val previousId =
            synchronized(lock) {
                val session = _state.value ?: return false
                session.queue.getOrNull(session.queueIndex - 1)?.id
            } ?: return false
        return selectQueueItem(previousId)
    }

    fun removeFromQueue(itemId: String): Boolean {
        val envelope =
            synchronized(lock) {
                val session = _state.value ?: return false
                val index = session.queue.indexOfFirst { it.id == itemId }
                if (index < 0 || index == session.queueIndex) return false
                val queue = session.queue.toMutableList().apply { removeAt(index) }
                val newIndex = if (index < session.queueIndex) session.queueIndex - 1 else session.queueIndex
                _state.value = session.copy(queue = queue, queueIndex = newIndex)
                sequence++
                CastCommandEnvelope(session.id, sequence, CastCommand.RemoveQueueItem(itemId))
            }
        _commands.tryEmit(envelope)
        return true
    }

    fun updatePlayback(playback: PlaybackState) {
        synchronized(lock) {
            val session = _state.value ?: return
            _state.value =
                session.copy(
                    playback =
                        playback.copy(
                            durationMs = playback.durationMs ?: session.currentItem.durationMs,
                        ),
                )
        }
    }

    fun clearSessionFromReceiver(sessionId: String) {
        synchronized(lock) {
            if (_state.value?.id == sessionId) _state.value = null
        }
    }

    fun sessionRequest(): CastSessionRequest? {
        val session = _state.value ?: return null
        return CastSessionRequest(
            protocolVersion = CastProtocol.VERSION,
            sessionId = session.id,
            media = session.currentItem,
            handoffMode = session.handoffMode,
            queue = session.queue,
            startPositionMs = session.playback.positionMs,
            autoplay = session.autoplay,
        )
    }

    private fun prepareItem(
        stream: MediaStream,
        options: HandoffOptions,
    ): Pair<CastQueueItem, HandoffMode> {
        val decision = HandoffPlanner.plan(stream, options)
        return when (decision) {
            is HandoffDecision.Unsupported -> throw IllegalArgumentException(decision.reason)
            is HandoffDecision.Direct -> {
                val item =
                    CastQueueItem(
                        id = newItemId(),
                        title = stream.title?.takeIf { it.isNotBlank() } ?: stream.url,
                        url = decision.url,
                        type = stream.type.displayName,
                        headers = decision.headers,
                        mimeType = effectiveMimeType(stream),
                        thumbnailUrl = stream.posterUrl,
                        durationMs = stream.durationMs,
                    )
                item to HandoffMode.DIRECT
            }
            is HandoffDecision.Proxy -> {
                val proxyServer = proxyServerProvider() ?: error("Proxy server is not running")
                val target = HandoffPlanner.proxyUpstream(stream)
                val resource =
                    when (stream.type) {
                        MediaStreamType.HLS -> proxyServer.registerHlsManifest(target)
                        MediaStreamType.DASH -> proxyServer.registerDashManifest(target)
                        else -> proxyServer.registerFile(target)
                    }
                val item =
                    CastQueueItem(
                        id = newItemId(),
                        title = stream.title?.takeIf { it.isNotBlank() } ?: stream.url,
                        url = resource.url,
                        type = stream.type.displayName,
                        headers = emptyMap(),
                        mimeType = effectiveMimeType(stream),
                        thumbnailUrl = stream.posterUrl,
                        durationMs = stream.durationMs,
                    )
                item to HandoffMode.PROXY
            }
        }
    }

    private fun updateActive(transform: (CastSession) -> Pair<CastSession, CastCommand>?): Boolean {
        val envelope =
            synchronized(lock) {
                val session = _state.value ?: return false
                val result = transform(session) ?: return false
                _state.value = result.first
                sequence++
                CastCommandEnvelope(session.id, sequence, result.second)
            }
        _commands.tryEmit(envelope)
        return true
    }

    private fun effectiveMimeType(stream: MediaStream): String? =
        when (stream.type) {
            MediaStreamType.HLS -> "application/x-mpegURL"
            MediaStreamType.DASH -> "application/dash+xml"
            else -> stream.mimeType
        }

    private fun newItemId(): String = UUID.randomUUID().toString().replace("-", "").take(16)
}
