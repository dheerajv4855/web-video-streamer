package com.zapvideostreamer.tv.receiver

import android.content.Context
import com.zapvideostreamer.core.cast.CastCommand
import com.zapvideostreamer.core.cast.CastCommandEnvelope
import com.zapvideostreamer.core.cast.CastControlServer
import com.zapvideostreamer.core.cast.CastDiscoveryConstants
import com.zapvideostreamer.core.cast.CastProtocol
import com.zapvideostreamer.core.cast.CastSessionRequest
import com.zapvideostreamer.core.cast.NsdReceiverAdvertiser
import com.zapvideostreamer.core.cast.PairingManager
import com.zapvideostreamer.core.cast.PairingPayload
import com.zapvideostreamer.core.cast.PlaybackState
import com.zapvideostreamer.core.cast.PlaybackStatus
import com.zapvideostreamer.core.cast.SecurePreferences
import com.zapvideostreamer.core.cast.UdpDiscoveryResponder
import com.zapvideostreamer.core.proxy.LanAddressResolver
import com.zapvideostreamer.core.proxy.ProxyToken
import com.zapvideostreamer.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

private fun ignoreErrors(block: () -> Unit) {
    val result = runCatching(block)
    if (result.isFailure) return
}

data class ReceiverSession(
    val request: CastSessionRequest,
    val startedAtMillis: Long,
    val external: Boolean = false,
)

@Suppress("TooManyFunctions")
class TvReceiverRuntime private constructor(
    appContext: Context,
) {
    private val appContext = appContext.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()

    val settingsStore = TvSettingsStore(appContext.getSharedPreferences("tv_settings", 0))
    val pairingStore = TvPairingStore(SecurePreferences.createOrFallback(appContext, "tv_pairing"))
    val pairingManager =
        PairingManager(
            receiverId = settingsStore.receiverId(),
            receiverName = settingsStore.settings.value.deviceName,
            persistence = pairingStore,
        )
    val settings: StateFlow<TvSettings> = settingsStore.settings
    val pairedDevices: StateFlow<List<PairingManager.PairedDevice>> = pairingStore.devices

    private val commandChannel = Channel<CastCommandEnvelope>(Channel.BUFFERED)
    val commands: Flow<CastCommandEnvelope> = commandChannel.receiveAsFlow()
    private val _session = MutableStateFlow<ReceiverSession?>(null)
    val session: StateFlow<ReceiverSession?> = _session.asStateFlow()
    private val _playback = MutableStateFlow(PlaybackState())
    val playback: StateFlow<PlaybackState> = _playback.asStateFlow()
    private var commandSequence = 0L

    private var advertiser: NsdReceiverAdvertiser? = null
    private var responder: UdpDiscoveryResponder? = null
    private val server: CastControlServer

    init {
        server = createServer()
        scope.launch {
            settings.collect { current ->
                pairingManager.updateReceiverName(current.deviceName)
                updateAdvertisement(current)
            }
        }
    }

    fun serverPort(): Int = server.actualPort

    val advertisedHost: String
        get() = LanAddressResolver.findSiteLocalIpv4() ?: "127.0.0.1"

    fun newPairingPayload(): PairingPayload? =
        runCatching { pairingManager.createPayload(advertisedHost, server.actualPort) }.getOrNull()

    fun updateDeviceName(name: String) {
        settingsStore.update { it.copy(deviceName = name) }
    }

    fun setAutoDiscovery(enabled: Boolean) {
        settingsStore.update { it.copy(autoDiscovery = enabled) }
    }

    fun revokeDevice(deviceId: String) {
        pairingManager.revokeDevice(deviceId)
    }

    fun publishPlayback(state: PlaybackState) {
        _playback.value = state
        val sessionId = _session.value?.request?.sessionId ?: return
        server.publishPlayback(sessionId, state)
    }

    fun startExternalSession(request: CastSessionRequest) {
        clearCommands()
        _playback.value = initialPlayback(request)
        _session.value = ReceiverSession(request, System.currentTimeMillis(), external = true)
        val text = appContext.getString(R.string.tv_casting_notification_text, request.media.title)
        TvReceiverService.update(appContext, text)
    }

    fun endCurrentSession() {
        val session = _session.value ?: return
        if (session.external) {
            clearExternalSession()
        } else {
            server.endSession(session.request.sessionId, "receiver_stopped")
        }
    }

    fun dispatchCommand(command: CastCommand) {
        val session = _session.value ?: return
        val sequence = synchronized(lock) { ++commandSequence }
        commandChannel.trySend(CastCommandEnvelope(session.request.sessionId, sequence, command))
    }

    private fun clearExternalSession() {
        _session.value = null
        _playback.value = PlaybackState()
        clearCommands()
        TvReceiverService.update(appContext, appContext.getString(R.string.tv_ready_notification_text))
    }

    private fun createServer(): CastControlServer {
        val listener =
            object : CastControlServer.Listener {
                override fun onSessionStarted(request: CastSessionRequest) {
                    clearCommands()
                    _playback.value = initialPlayback(request)
                    _session.value = ReceiverSession(request, System.currentTimeMillis())
                    val text = appContext.getString(R.string.tv_casting_notification_text, request.media.title)
                    TvReceiverService.update(appContext, text)
                }

                override fun onCommand(envelope: CastCommandEnvelope) {
                    commandChannel.trySend(envelope)
                }

                override fun onSessionEnded(
                    sessionId: String,
                    reason: String?,
                ) {
                    if (_session.value?.request?.sessionId == sessionId) {
                        _session.value = null
                        _playback.value = PlaybackState()
                        clearCommands()
                    }
                    TvReceiverService.update(appContext, appContext.getString(R.string.tv_ready_notification_text))
                }
            }
        val masterToken = ProxyToken.generate()
        val primary =
            runCatching {
                CastControlServer(
                    authToken = masterToken,
                    bindAddress = "0.0.0.0",
                    port = CastDiscoveryConstants.DEFAULT_CONTROL_PORT,
                    listener = listener,
                    pairingManager = pairingManager,
                ).start()
            }.getOrNull()
        return primary
            ?: CastControlServer(
                authToken = masterToken,
                bindAddress = "0.0.0.0",
                port = 0,
                listener = listener,
                pairingManager = pairingManager,
            ).start()
    }

    private fun updateAdvertisement(current: TvSettings) {
        synchronized(lock) {
            ignoreErrors { advertiser?.stop() }
            advertiser = null
            ignoreErrors { responder?.close() }
            responder = null
            if (!current.autoDiscovery) return
            val port = server.actualPort
            advertiser =
                NsdReceiverAdvertiser(
                    context = appContext,
                    receiverId = pairingManager.receiverId,
                    receiverName = current.deviceName,
                    controlPort = port,
                ).also { it.start() }
            responder =
                runCatching {
                    UdpDiscoveryResponder(
                        receiverId = pairingManager.receiverId,
                        receiverName = current.deviceName,
                        controlPort = port,
                        discoveryPort = CastDiscoveryConstants.UDP_DISCOVERY_PORT,
                        bindAddress = "0.0.0.0",
                    ).start()
                }.getOrNull()
        }
    }

    private fun initialPlayback(request: CastSessionRequest): PlaybackState =
        PlaybackState(
            status = if (request.autoplay) PlaybackStatus.BUFFERING else PlaybackStatus.IDLE,
            positionMs = request.startPositionMs,
            durationMs = request.media.durationMs,
        )

    private fun clearCommands() {
        var pending = commandChannel.tryReceive()
        while (pending.isSuccess) {
            pending = commandChannel.tryReceive()
        }
    }

    companion object {
        @Volatile
        private var instance: TvReceiverRuntime? = null

        fun get(context: Context): TvReceiverRuntime =
            instance ?: synchronized(this) {
                instance ?: TvReceiverRuntime(context).also { instance = it }
            }

        const val PROTOCOL_VERSION: Int = CastProtocol.VERSION
    }
}
