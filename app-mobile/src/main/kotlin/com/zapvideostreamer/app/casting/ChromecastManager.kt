package com.zapvideostreamer.app.casting

import android.content.Context
import androidx.core.net.toUri
import com.google.android.gms.cast.CastDevice
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManager
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import com.zapvideostreamer.app.R
import com.zapvideostreamer.core.cast.CastStreamType
import com.zapvideostreamer.core.cast.ChromecastMediaMapper
import com.zapvideostreamer.core.cast.ChromecastOptions
import com.zapvideostreamer.core.cast.ChromecastReceiverKind
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

data class ChromecastState(
    val available: Boolean = false,
    val connected: Boolean = false,
    val connecting: Boolean = false,
    val deviceName: String? = null,
    val sessionId: String? = null,
    val mediaTitle: String? = null,
    val statusText: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long? = null,
    val volume: Float = 1f,
    val errorMessage: String? = null,
)

@Suppress("TooManyFunctions", "LongMethod", "CyclomaticComplexMethod", "ReturnCount")
class ChromecastManager(
    context: Context,
    private val runtime: CastingRuntime,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(ChromecastState())
    val state: StateFlow<ChromecastState> = _state.asStateFlow()
    private var castContext: CastContext? = null
    private var sessionManager: SessionManager? = null
    private var castSession: CastSession? = null
    private var remoteMediaClient: RemoteMediaClient? = null

    private val sessionListener =
        object : SessionManagerListener<CastSession> {
            override fun onSessionStarting(session: CastSession) {
                _state.update { it.copy(connecting = true, connected = false, errorMessage = null) }
            }

            override fun onSessionStarted(
                session: CastSession,
                roomId: String,
            ) {
                attachSession(session)
            }

            override fun onSessionStartFailed(
                session: CastSession,
                errorCode: Int,
            ) {
                _state.update {
                    it.copy(
                        connecting = false,
                        connected = false,
                        errorMessage = appContext.getString(R.string.devices_chromecast_session_failed),
                    )
                }
                runtime.setChromecastActive(false)
            }

            override fun onSessionEnding(session: CastSession) = Unit

            override fun onSessionEnded(
                session: CastSession,
                errorCode: Int,
            ) {
                detachSession()
            }

            override fun onSessionResuming(
                session: CastSession,
                sessionId: String,
            ) {
                _state.update { it.copy(connecting = true, errorMessage = null) }
            }

            override fun onSessionResumed(
                session: CastSession,
                wasSuspended: Boolean,
            ) {
                attachSession(session)
            }

            override fun onSessionResumeFailed(
                session: CastSession,
                errorCode: Int,
            ) {
                _state.update {
                    it.copy(
                        connecting = false,
                        connected = false,
                        errorMessage = appContext.getString(R.string.devices_chromecast_session_failed),
                    )
                }
                runtime.setChromecastActive(false)
            }

            override fun onSessionSuspended(
                session: CastSession,
                reason: Int,
            ) {
                _state.update {
                    it.copy(
                        connecting = false,
                        connected = false,
                        statusText = appContext.getString(R.string.devices_chromecast_status_suspended),
                    )
                }
                runtime.setChromecastActive(false)
            }
        }

    private val mediaListener =
        object : RemoteMediaClient.Listener {
            override fun onStatusUpdated() = updateMediaState()

            override fun onMetadataUpdated() = updateMediaState()

            override fun onQueueStatusUpdated() = updateMediaState()

            override fun onPreloadStatusUpdated() = Unit

            override fun onSendingRemoteMediaRequest() = Unit

            override fun onAdBreakStatusUpdated() = Unit
        }

    init {
        initialize()
    }

    fun castStream(stream: MediaStream): Boolean {
        val session = castSession
        val remote = remoteMediaClient
        if (session == null || remote == null) {
            setError(appContext.getString(R.string.devices_chromecast_not_connected))
            return false
        }
        val receiverAppId =
            runCatching { castContext?.castOptions?.receiverApplicationId }.getOrNull()
                ?: appContext.getString(R.string.chromecast_receiver_app_id)
        val castConnectAppId =
            appContext.getString(R.string.cast_connect_app_id)
                .takeIf { it.isNotBlank() && !it.startsWith(REPLACE_PREFIX) }
        val plan =
            ChromecastMediaMapper.plan(
                stream = stream,
                options =
                    ChromecastOptions(
                        receiverApplicationId = receiverAppId,
                        castConnectAppId = castConnectAppId,
                    ),
                proxyRegistrar = { media -> runtime.registerProxyStream(media) },
            )
        if (!plan.isSupported) {
            setError(plan.unsupportedReason ?: appContext.getString(R.string.devices_chromecast_load_failed))
            return false
        }
        val metadata =
            MediaMetadata(
                if (stream.type == MediaStreamType.AUDIO) {
                    MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
                } else {
                    MediaMetadata.MEDIA_TYPE_MOVIE
                },
            ).apply {
                putString(MediaMetadata.KEY_TITLE, plan.title)
                plan.posterUrl?.takeIf { it.startsWith("http") }?.let { poster ->
                    runCatching { addImage(WebImage(poster.toUri())) }
                }
            }
        val mediaInfoBuilder =
            MediaInfo.Builder(plan.contentUrl)
                .setStreamType(
                    if (plan.streamType ==
                        CastStreamType.LIVE
                    ) {
                        MediaInfo.STREAM_TYPE_LIVE
                    } else {
                        MediaInfo.STREAM_TYPE_BUFFERED
                    },
                )
                .setContentType(plan.contentType)
                .setMetadata(metadata)
        plan.durationMs?.takeIf { it > 0L }?.let { mediaInfoBuilder.setStreamDuration(it) }
        if (plan.receiverKind == ChromecastReceiverKind.CAST_CONNECT && plan.requestHeaders.isNotEmpty()) {
            val headers = JSONObject()
            plan.requestHeaders.forEach { (key, value) -> headers.put(key, value) }
            mediaInfoBuilder.setCustomData(JSONObject().put("headers", headers))
        }
        val request =
            MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfoBuilder.build())
                .setAutoplay(true)
                .build()
        val pending = runCatching { remote.load(request) }.getOrNull()
        if (pending == null) {
            setError(appContext.getString(R.string.devices_chromecast_load_failed))
            return false
        }
        pending.setResultCallback { result ->
            if (!result.status.isSuccess) {
                setError(appContext.getString(R.string.devices_chromecast_load_failed))
            }
        }
        _state.update {
            it.copy(
                mediaTitle = plan.title,
                statusText = appContext.getString(R.string.devices_chromecast_status_loading),
                errorMessage = null,
            )
        }
        return true
    }

    fun togglePlayPause() {
        val client = remoteMediaClient ?: return
        if (client.isPlaying) client.pause() else client.play()
    }

    fun seekBy(deltaMillis: Long) {
        val client = remoteMediaClient ?: return
        client.seek((client.approximateStreamPosition + deltaMillis).coerceAtLeast(0L))
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        val session = castSession ?: return
        runCatching { session.setVolume(clamped.toDouble()) }
            .onFailure { setError(it.message ?: appContext.getString(R.string.devices_chromecast_load_failed)) }
        _state.update { it.copy(volume = clamped) }
    }

    fun volumeStep(delta: Float) {
        setVolume(_state.value.volume + delta)
    }

    fun stopPlayback() {
        remoteMediaClient?.stop()
    }

    fun disconnect() {
        sessionManager?.endCurrentSession(true)
    }

    fun reconnect() {
        val current = sessionManager?.currentCastSession
        if (current == null) {
            setError(appContext.getString(R.string.devices_chromecast_no_session))
        } else {
            attachSession(current)
            _state.update { it.copy(errorMessage = null) }
        }
    }

    fun clearError() {
        _state.update { it.copy(errorMessage = null) }
    }

    override fun close() {
        detachRemoteClient()
        val listener = sessionListener
        runCatching {
            sessionManager?.removeSessionManagerListener(listener, CastSession::class.java)
        }
        sessionManager = null
        castContext = null
        castSession = null
        scope.cancel()
        runtime.setChromecastActive(false)
    }

    private fun initialize() {
        val context = runCatching { CastContext.getSharedInstance(appContext) }.getOrNull()
        if (context == null) {
            _state.update { it.copy(available = false) }
            return
        }
        castContext = context
        sessionManager = context.sessionManager
        _state.update { it.copy(available = true) }
        runCatching {
            context.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
        }
        context.sessionManager.currentCastSession?.let { attachSession(it) }
    }

    private fun attachSession(session: CastSession) {
        detachRemoteClient()
        castSession = session
        val client = session.remoteMediaClient
        remoteMediaClient = client
        client?.addListener(mediaListener)
        val deviceName = deviceNameFor(session.castDevice) ?: DEFAULT_DEVICE_NAME
        val volume = runCatching { session.volume.toFloat() }.getOrDefault(1f)
        _state.update {
            it.copy(
                available = true,
                connected = true,
                connecting = false,
                deviceName = deviceName,
                sessionId = session.sessionId,
                volume = volume,
                errorMessage = null,
            )
        }
        runtime.setChromecastActive(true)
        updateMediaState()
    }

    private fun detachSession() {
        detachRemoteClient()
        castSession = null
        _state.update {
            ChromecastState(
                available = it.available,
                connected = false,
                connecting = false,
            )
        }
        runtime.setChromecastActive(false)
    }

    private fun detachRemoteClient() {
        val client = remoteMediaClient
        if (client != null) {
            runCatching { client.removeListener(mediaListener) }
        }
        remoteMediaClient = null
    }

    private fun updateMediaState() {
        val client = remoteMediaClient ?: return
        val info = client.mediaInfo
        val title = info?.metadata?.getString(MediaMetadata.KEY_TITLE)?.takeIf { it.isNotBlank() }
        val duration = client.streamDuration.takeIf { it > 0L }
        val statusText =
            when (client.playerState) {
                MediaStatus.PLAYER_STATE_PLAYING -> appContext.getString(R.string.devices_chromecast_status_playing)
                MediaStatus.PLAYER_STATE_PAUSED -> appContext.getString(R.string.devices_chromecast_status_paused)
                MediaStatus.PLAYER_STATE_BUFFERING -> appContext.getString(R.string.devices_chromecast_status_buffering)
                MediaStatus.PLAYER_STATE_LOADING -> appContext.getString(R.string.devices_chromecast_status_loading)
                MediaStatus.PLAYER_STATE_IDLE -> appContext.getString(R.string.devices_chromecast_status_idle)
                else -> _state.value.statusText
            }
        val volume =
            castSession?.let { session -> runCatching { session.volume.toFloat() }.getOrNull() } ?: _state.value.volume
        _state.update {
            it.copy(
                mediaTitle = title,
                statusText = statusText,
                isPlaying = client.isPlaying,
                positionMs = client.approximateStreamPosition.coerceAtLeast(0L),
                durationMs = duration,
                volume = volume,
            )
        }
    }

    private fun deviceNameFor(device: CastDevice?): String? =
        device?.friendlyName?.takeIf { it.isNotBlank() } ?: device?.modelName?.takeIf { it.isNotBlank() }

    private fun setError(message: String) {
        _state.update { it.copy(errorMessage = message) }
    }

    companion object {
        private const val DEFAULT_DEVICE_NAME = "Chromecast"
        private const val REPLACE_PREFIX = "REPLACE"
    }
}
