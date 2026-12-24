package com.zapvideostreamer.app.casting

import android.content.Context
import com.zapvideostreamer.app.R
import com.zapvideostreamer.app.diagnostics.AppDiagnostics
import com.zapvideostreamer.core.cast.CastCommand
import com.zapvideostreamer.core.cast.CastCommandEnvelope
import com.zapvideostreamer.core.cast.CastControlClient
import com.zapvideostreamer.core.cast.CastEvent
import com.zapvideostreamer.core.cast.CastSession
import com.zapvideostreamer.core.cast.CastSessionManager
import com.zapvideostreamer.core.cast.HandoffMode
import com.zapvideostreamer.core.cast.HandoffOptions
import com.zapvideostreamer.core.cast.HandoffPlanner
import com.zapvideostreamer.core.cast.PairedReceiver
import com.zapvideostreamer.core.cast.PlaybackState
import com.zapvideostreamer.core.cast.PlaybackStatus
import com.zapvideostreamer.core.cast.SecurePreferences
import com.zapvideostreamer.core.common.logging.LogLevel
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.proxy.LanAddressResolver
import com.zapvideostreamer.core.proxy.LocalProxyServer
import com.zapvideostreamer.core.proxy.ProxyServerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class ReceiverCastState(
    val active: Boolean = false,
    val receiverName: String? = null,
    val mediaTitle: String? = null,
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val playback: PlaybackState = PlaybackState(),
    val sessionKey: Long = 0L,
    val errorMessage: String? = null,
)

@Suppress("TooManyFunctions", "LongMethod", "CyclomaticComplexMethod")
class CastingRuntime private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var proxyServer: LocalProxyServer? = null
    private var proxyAdvertisedHost: String? = null
    private var proxyFixedPort: Int = 0

    @Volatile
    private var receiverClient: CastControlClient? = null

    @Volatile
    private var activeReceiver: PairedReceiver? = null

    @Volatile
    private var activeStream: MediaStream? = null

    @Volatile
    private var proxyFallbackAttempted = false

    @Volatile
    private var chromecastActive = false
    val chromecast: ChromecastManager by lazy { ChromecastManager(appContext, this) }
    val pairedReceiverStore =
        PairedReceiverStore(SecurePreferences.createOrFallback(appContext, "paired_receivers"))
    private val sessionManager =
        CastSessionManager(
            proxyServerProvider = { ensureProxyServer() },
        )
    private val castSessionCounter = AtomicLong(0L)

    private val _receiverCastState = MutableStateFlow(ReceiverCastState())
    val receiverCastState: StateFlow<ReceiverCastState> = _receiverCastState.asStateFlow()
    val sessionState: StateFlow<CastSession?> = sessionManager.state
    val commands: SharedFlow<CastCommandEnvelope> = sessionManager.commands

    fun startSession(
        stream: MediaStream,
        options: HandoffOptions = HandoffOptions(),
        autoplay: Boolean = true,
    ): CastSession {
        CastProxyService.start(appContext)
        val result =
            runCatching { sessionManager.startSession(stream = stream, options = options, autoplay = autoplay) }
        if (result.isFailure) {
            AppDiagnostics.get(appContext).log(
                LogLevel.WARN,
                "Casting",
                "session_start_failed",
                mapOf("streamType" to stream.type.name),
            )
            closeProxy()
            CastProxyService.stop(appContext)
        } else {
            AppDiagnostics.get(appContext).log(
                LogLevel.INFO,
                "Casting",
                "session_started",
                mapOf("streamType" to stream.type.name, "autoplay" to autoplay.toString()),
            )
        }
        return result.getOrThrow()
    }

    suspend fun castToReceiver(
        receiver: PairedReceiver,
        stream: MediaStream,
        autoplay: Boolean = true,
    ): Result<CastSession> =
        startReceiverCast(
            receiver = receiver,
            stream = stream,
            autoplay = autoplay,
            forceProxy = false,
            fallbackAttempted = false,
        )

    @Suppress("LongMethod", "CyclomaticComplexMethod")
    private suspend fun startReceiverCast(
        receiver: PairedReceiver,
        stream: MediaStream,
        autoplay: Boolean,
        forceProxy: Boolean,
        fallbackAttempted: Boolean,
    ): Result<CastSession> =
        withContext(Dispatchers.IO) {
            runCatching {
                endDetachedReceiverClient()
                sessionManager.stopSession()
                closeProxy()
                activeReceiver = receiver
                activeStream = stream
                proxyFallbackAttempted = fallbackAttempted
                val bridgeMode = receiver.host == EMULATOR_HOST_LOOPBACK
                proxyAdvertisedHost = if (bridgeMode) receiver.host else null
                proxyFixedPort = if (bridgeMode) EMULATOR_PROXY_BRIDGE_PORT else 0
                CastProxyService.start(appContext)
                _receiverCastState.value =
                    ReceiverCastState(
                        active = true,
                        receiverName = receiver.name,
                        mediaTitle = stream.title?.takeIf { it.isNotBlank() } ?: stream.url,
                        status = PlaybackStatus.BUFFERING,
                        playback = PlaybackState(status = PlaybackStatus.BUFFERING),
                        sessionKey = castSessionCounter.incrementAndGet(),
                    )
                val options =
                    if (forceProxy) {
                        HandoffOptions(forceProxy = true)
                    } else {
                        HandoffOptions(allowDirectCredentials = true)
                    }
                val session =
                    sessionManager.startSession(
                        stream = stream,
                        options = options,
                        autoplay = autoplay,
                        receiverLabel = receiver.name,
                    )
                val request =
                    sessionManager.sessionRequest()
                        ?: throw IllegalStateException("No active cast session")
                val client =
                    CastControlClient(
                        baseUrl = receiverBaseUrl(receiver),
                        authToken = receiver.deviceToken,
                    )
                val started =
                    runCatching {
                        client.createSession(request)
                        receiverClient = client
                        client.connectEvents { event -> onReceiverEvent(event) }
                    }
                if (started.isFailure) {
                    receiverClient = null
                    runCatching { client.close() }
                    throw started.exceptionOrNull() ?: IllegalStateException("Failed to start receiver session")
                }
                if (started.getOrDefault(false).not()) {
                    AppDiagnostics.get(appContext).log(
                        LogLevel.WARN,
                        "Casting",
                        "receiver_events_disconnected",
                    )
                }
                AppDiagnostics.get(appContext).log(
                    LogLevel.INFO,
                    "Casting",
                    "receiver_session_started",
                    mapOf(
                        "streamType" to stream.type.name,
                        "handoffMode" to session.handoffMode.name,
                        "receiver" to receiver.name,
                        "proxy" to (proxyBaseUrl() ?: "none"),
                    ),
                )
                session
            }.onFailure { error ->
                receiverClient?.let { client -> runCatching { client.close() } }
                receiverClient = null
                sessionManager.stopSession()
                closeProxy()
                clearActiveCastSource()
                CastProxyService.stop(appContext)
                _receiverCastState.value = ReceiverCastState(errorMessage = castErrorMessage(error))
                AppDiagnostics.get(appContext).log(
                    LogLevel.WARN,
                    "Casting",
                    "receiver_session_failed",
                    mapOf("reason" to (error.message ?: error.javaClass.simpleName)),
                )
            }
        }

    fun receiverTogglePlayPause() {
        val snapshot = _receiverCastState.value
        if (!snapshot.active) return
        val shouldPause =
            snapshot.playback.status == PlaybackStatus.PLAYING ||
                snapshot.playback.status == PlaybackStatus.BUFFERING
        val nextStatus = if (shouldPause) PlaybackStatus.PAUSED else PlaybackStatus.PLAYING
        _receiverCastState.update {
            it.copy(
                status = nextStatus,
                playback = it.playback.copy(status = nextStatus),
                errorMessage = null,
            )
        }
        sendReceiverCommand(if (shouldPause) CastCommand.Pause else CastCommand.Play())
    }

    fun receiverSeekBy(deltaMillis: Long) {
        val snapshot = _receiverCastState.value
        if (!snapshot.active) return
        receiverSeekTo(snapshot.playback.positionMs + deltaMillis)
    }

    fun receiverSeekTo(positionMs: Long) {
        val snapshot = _receiverCastState.value
        if (!snapshot.active) return
        val duration = snapshot.playback.durationMs?.takeIf { it > 0L }
        val target =
            positionMs.coerceAtLeast(0L).let { position ->
                if (duration != null) position.coerceAtMost(duration) else position
            }
        _receiverCastState.update {
            it.copy(
                playback = it.playback.copy(positionMs = target),
                errorMessage = null,
            )
        }
        sendReceiverCommand(CastCommand.Seek(target))
    }

    private fun sendReceiverCommand(command: CastCommand) {
        val client = receiverClient ?: return
        scope.launch {
            val sent = client.sendCommandViaWebSocket(command) || client.sendCommand(command)
            if (!sent) {
                _receiverCastState.update {
                    it.copy(errorMessage = appContext.getString(R.string.media_cast_tv_command_failed))
                }
            }
        }
    }

    fun stopSession() {
        endDetachedReceiverClientAsync()
        sessionManager.stopSession()
        clearActiveCastSource()
        _receiverCastState.value = ReceiverCastState()
        if (!chromecastActive) {
            closeProxy()
            CastProxyService.stop(appContext)
        }
    }

    fun stopSessionFromService() {
        endDetachedReceiverClientAsync()
        sessionManager.stopSession()
        clearActiveCastSource()
        _receiverCastState.value = ReceiverCastState()
        closeProxy()
    }

    fun proxyBaseUrl(): String? =
        synchronized(this) {
            proxyServer?.baseUrl
        }

    fun setChromecastActive(active: Boolean) {
        chromecastActive = active
        if (active) {
            CastProxyService.start(appContext)
        } else if (sessionManager.state.value == null) {
            closeProxy()
            CastProxyService.stop(appContext)
        }
    }

    fun registerProxyStream(stream: MediaStream): String? {
        val proxy = ensureProxyServer() ?: return null
        val target = HandoffPlanner.proxyUpstream(stream)
        val resource =
            when (stream.type) {
                MediaStreamType.HLS -> proxy.registerHlsManifest(target)
                MediaStreamType.DASH -> proxy.registerDashManifest(target)
                else -> proxy.registerFile(target)
            }
        return resource.url
    }

    private fun onReceiverEvent(event: CastEvent) {
        when (event) {
            is CastEvent.PlaybackUpdate -> handleReceiverPlayback(event)
            is CastEvent.SessionEnded -> handleReceiverSessionEnded(event)
            is CastEvent.Error ->
                _receiverCastState.update {
                    it.copy(errorMessage = event.message)
                }
            is CastEvent.SessionReady, is CastEvent.CommandAck -> Unit
        }
    }

    private fun handleReceiverPlayback(event: CastEvent.PlaybackUpdate) {
        if (!isCurrentReceiverSession(event.sessionId)) return
        sessionManager.updatePlayback(event.state)
        _receiverCastState.update { current ->
            if (!current.active) {
                current
            } else {
                current.copy(
                    status = event.state.status,
                    playback = event.state,
                )
            }
        }
        if (event.state.status == PlaybackStatus.ERROR) {
            maybeFallbackToProxy(event.sessionId)
        }
    }

    private fun handleReceiverSessionEnded(event: CastEvent.SessionEnded) {
        if (!isCurrentReceiverSession(event.sessionId)) return
        sessionManager.clearSessionFromReceiver(event.sessionId)
        receiverClient?.let { client -> runCatching { client.close() } }
        receiverClient = null
        sessionManager.stopSession()
        clearActiveCastSource()
        _receiverCastState.value = ReceiverCastState()
        if (!chromecastActive) {
            closeProxy()
            CastProxyService.stop(appContext)
        }
    }

    private fun isCurrentReceiverSession(sessionId: String): Boolean = receiverClient?.currentSessionId == sessionId

    @Suppress("ReturnCount")
    private fun maybeFallbackToProxy(sessionId: String) {
        val session = sessionManager.state.value ?: return
        if (session.id != sessionId || session.handoffMode != HandoffMode.DIRECT) return
        val receiver = activeReceiver ?: return
        val stream = activeStream ?: return
        val shouldFallback =
            synchronized(this) {
                if (proxyFallbackAttempted) {
                    false
                } else {
                    proxyFallbackAttempted = true
                    true
                }
            }
        if (!shouldFallback) return
        AppDiagnostics.get(appContext).log(
            LogLevel.INFO,
            "Casting",
            "receiver_proxy_fallback",
            mapOf("streamType" to stream.type.name, "receiver" to receiver.name),
        )
        _receiverCastState.update { current ->
            current.copy(
                status = PlaybackStatus.BUFFERING,
                playback = current.playback.copy(status = PlaybackStatus.BUFFERING),
                errorMessage = null,
            )
        }
        scope.launch {
            startReceiverCast(
                receiver = receiver,
                stream = stream,
                autoplay = true,
                forceProxy = true,
                fallbackAttempted = true,
            )
        }
    }

    private fun clearActiveCastSource() {
        activeReceiver = null
        activeStream = null
        proxyFallbackAttempted = false
    }

    private fun endDetachedReceiverClient() {
        val client =
            synchronized(this) {
                val current = receiverClient
                receiverClient = null
                current
            } ?: return
        runCatching { client.endSession() }
        runCatching { client.close() }
    }

    private fun endDetachedReceiverClientAsync() {
        val client =
            synchronized(this) {
                val current = receiverClient
                receiverClient = null
                current
            } ?: return
        scope.launch {
            runCatching { client.endSession() }
            runCatching { client.close() }
        }
    }

    private fun receiverBaseUrl(receiver: PairedReceiver): String {
        val host =
            if (receiver.host.contains(':') && !receiver.host.startsWith("[")) {
                "[${receiver.host}]"
            } else {
                receiver.host
            }
        return "http://$host:${receiver.port}"
    }

    private fun castErrorMessage(error: Throwable): String =
        error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName

    private fun ensureProxyServer(): LocalProxyServer? =
        synchronized(this) {
            proxyServer?.let { return it }
            val lanHost = proxyAdvertisedHost ?: LanAddressResolver.findSiteLocalIpv4() ?: "127.0.0.1"
            val config =
                ProxyServerConfig(
                    bindAddress = "0.0.0.0",
                    port = proxyFixedPort,
                    advertisedHost = lanHost,
                )
            val started = runCatching { LocalProxyServer(config).start() }.getOrNull()
            val fallback =
                started
                    ?: if (proxyFixedPort != 0) {
                        runCatching {
                            LocalProxyServer(config.copy(port = 0)).start()
                        }.getOrNull()
                    } else {
                        null
                    }
            fallback?.also { proxyServer = it }
        }

    private fun closeProxy() {
        synchronized(this) {
            val server = proxyServer ?: return
            proxyServer = null
            proxyAdvertisedHost = null
            proxyFixedPort = 0
            if (runCatching { server.close() }.isFailure) return
        }
    }

    companion object {
        private const val EMULATOR_HOST_LOOPBACK = "10.0.2.2"
        private const val EMULATOR_PROXY_BRIDGE_PORT = 8766

        @Volatile
        private var instance: CastingRuntime? = null

        fun get(context: Context): CastingRuntime =
            instance ?: synchronized(this) {
                instance ?: CastingRuntime(context).also { instance = it }
            }
    }
}
