package com.zapvideostreamer.app.casting

import android.content.Context
import com.zapvideostreamer.core.cast.CastDiscoveryConstants
import com.zapvideostreamer.core.cast.CastPingResponse
import com.zapvideostreamer.core.cast.CastProtocol
import com.zapvideostreamer.core.cast.DiscoveredReceiver
import com.zapvideostreamer.core.cast.DiscoverySource
import com.zapvideostreamer.core.cast.NsdReceiverDiscovery
import com.zapvideostreamer.core.cast.PairedReceiver
import com.zapvideostreamer.core.cast.PairingClient
import com.zapvideostreamer.core.cast.PairingPayload
import com.zapvideostreamer.core.cast.ReceiverProbe
import com.zapvideostreamer.core.cast.UdpDiscoveryClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import kotlin.coroutines.coroutineContext

data class CastDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val protocolVersion: Int = CastProtocol.VERSION,
    val pairingRequired: Boolean = true,
    val isPaired: Boolean = false,
    val pairedDeviceId: String? = null,
    val isOnline: Boolean = false,
    val source: DiscoverySource = DiscoverySource.NSD,
    val lastSeenMillis: Long = 0L,
)

@Suppress("TooManyFunctions", "CyclomaticComplexMethod", "LongMethod")
class CastDiscoveryController(
    context: Context,
    private val pairedStore: PairedReceiverStore,
    private val identityStore: DeviceIdentityStore,
    private val scope: CoroutineScope,
    private val pollIntervalMillis: Long = DEFAULT_POLL_INTERVAL_MILLIS,
    private val discoveryTimeoutMillis: Long = DEFAULT_DISCOVERY_TIMEOUT_MILLIS,
    private val nsdDiscovery: NsdReceiverDiscovery = NsdReceiverDiscovery(context),
    private val udpDiscovery: UdpDiscoveryClient = UdpDiscoveryClient(timeoutMillis = discoveryTimeoutMillis),
    private val probe: (String, Int) -> CastPingResponse? = { host, port ->
        ReceiverProbe.ping(host, port, timeoutMillis = PROBE_TIMEOUT_MILLIS)
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class ManualEndpoint(
        val id: String,
        val host: String,
        val port: Int,
        val label: String? = null,
        val addedAtMillis: Long = 0L,
    )

    private data class HealthStatus(
        val online: Boolean,
        val response: CastPingResponse?,
        val checkedAtMillis: Long,
    )

    private val lock = Any()
    private var pairedSnapshot: List<PairedReceiver> = emptyList()
    private var nsdReceivers: List<DiscoveredReceiver> = emptyList()
    private var udpReceivers: List<DiscoveredReceiver> = emptyList()
    private val manualEndpoints = linkedMapOf<String, ManualEndpoint>()
    private val health = mutableMapOf<String, HealthStatus>()
    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()
    private var rootJob: Job? = null

    fun start() {
        if (rootJob?.isActive == true) return
        nsdDiscovery.start()
        rootJob =
            scope.launch {
                val pairedJob =
                    launch {
                        pairedStore.devices.collect { devices ->
                            synchronized(lock) {
                                pairedSnapshot = devices
                            }
                            refresh()
                        }
                    }
                val nsdJob =
                    launch {
                        nsdDiscovery.receivers.collect { receivers ->
                            synchronized(lock) {
                                nsdReceivers = receivers
                            }
                            refresh()
                        }
                    }
                val pollJob = launch(Dispatchers.IO) { pollLoop() }
                try {
                    joinAll(pairedJob, nsdJob, pollJob)
                } finally {
                    nsdDiscovery.stop()
                }
            }
    }

    fun stop() {
        rootJob?.cancel()
        rootJob = null
        nsdDiscovery.stop()
        synchronized(lock) {
            nsdReceivers = emptyList()
            udpReceivers = emptyList()
        }
        refresh()
    }

    fun refreshNow() {
        scope.launch(Dispatchers.IO) { pollOnce() }
    }

    fun addManualDevice(
        rawHost: String,
        rawPort: String?,
    ): Boolean {
        val parsed = parseHostAndPort(rawHost, rawPort) ?: return false
        val (host, port) = parsed
        val id = "manual-${host.lowercase()}:$port"
        synchronized(lock) {
            manualEndpoints[endpointKey(host, port)] = ManualEndpoint(id, host, port, addedAtMillis = clock())
        }
        refresh()
        refreshNow()
        return true
    }

    suspend fun pairFromPayload(
        encoded: String,
        hostOverride: String? = null,
        portOverride: String? = null,
    ): Result<PairedReceiver> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (host, port) =
                    if (!hostOverride.isNullOrBlank()) {
                        parseHostAndPort(hostOverride, portOverride)
                            ?: throw IllegalArgumentException("Invalid receiver address")
                    } else {
                        null to null
                    }
                val payload =
                    PairingPayload.resolve(encoded, host, port)
                        ?: throw IllegalArgumentException("Invalid pairing code")
                val paired =
                    PairingClient.pair(
                        payload = payload,
                        deviceId = identityStore.deviceId(),
                        deviceName = identityStore.deviceName(),
                        clock = clock,
                    )
                pairedStore.upsert(paired)
                synchronized(lock) {
                    manualEndpoints.remove(endpointKey(paired.host, paired.port))
                    health[endpointKey(paired.host, paired.port)] =
                        HealthStatus(online = true, response = null, checkedAtMillis = clock())
                }
                refresh()
                paired
            }
        }

    fun forgetPaired(pairedDeviceId: String) {
        pairedStore.remove(pairedDeviceId)
        refresh()
    }

    fun reconnect(device: CastDevice) {
        scope.launch(Dispatchers.IO) {
            val response = probe(device.host, device.port)
            val now = clock()
            synchronized(lock) {
                health[endpointKey(device.host, device.port)] =
                    HealthStatus(online = response != null, response = response, checkedAtMillis = now)
            }
            if (response != null) {
                device.pairedDeviceId?.let { pairedStore.updateLastSeen(it, now) }
            }
            refresh()
        }
    }

    private suspend fun pollLoop() {
        while (coroutineContext.isActive) {
            pollOnce()
            delay(pollIntervalMillis)
        }
    }

    private suspend fun pollOnce() {
        val discovered =
            withContext(Dispatchers.IO) {
                runCatching { udpDiscovery.discover() }.getOrDefault(emptyList())
            }
        synchronized(lock) {
            udpReceivers = discovered
        }
        probeKnownEndpoints()
        refresh()
    }

    private fun probeKnownEndpoints() {
        val targets = linkedMapOf<String, Pair<String, Int>>()
        synchronized(lock) {
            val discoveredKeys = (nsdReceivers + udpReceivers).map { endpointKey(it.host, it.port) }.toSet()
            pairedSnapshot.forEach { paired ->
                val key = endpointKey(paired.host, paired.port)
                if (key !in discoveredKeys) targets[key] = paired.host to paired.port
            }
            manualEndpoints.forEach { (key, manual) ->
                if (key !in discoveredKeys) targets[key] = manual.host to manual.port
            }
        }
        targets.forEach { (key, address) ->
            val response = probe(address.first, address.second)
            synchronized(lock) {
                health[key] = HealthStatus(online = response != null, response = response, checkedAtMillis = clock())
            }
        }
    }

    private fun refresh() {
        synchronized(lock) {
            val discovered = linkedMapOf<String, DiscoveredReceiver>()
            nsdReceivers.forEach { discovered[endpointKey(it.host, it.port)] = it }
            udpReceivers.forEach { discovered[endpointKey(it.host, it.port)] = it }
            val matchedPairedIds = mutableSetOf<String>()
            val result = mutableListOf<CastDevice>()

            discovered.forEach { (key, receiver) ->
                val paired =
                    pairedSnapshot.firstOrNull { paired ->
                        paired.receiverId == receiver.id ||
                            paired.id == receiver.id ||
                            endpointKey(paired.host, paired.port) == key
                    }
                if (paired != null) matchedPairedIds += paired.id
                result +=
                    CastDevice(
                        id = receiver.id,
                        name = receiver.name.ifBlank { paired?.name ?: receiver.id },
                        host = receiver.host,
                        port = receiver.port,
                        protocolVersion = receiver.protocolVersion,
                        pairingRequired = receiver.pairingRequired,
                        isPaired = paired != null,
                        pairedDeviceId = paired?.id,
                        isOnline = true,
                        source = receiver.source,
                        lastSeenMillis = receiver.lastSeenMillis,
                    )
            }

            pairedSnapshot.filterNot { it.id in matchedPairedIds }.forEach { paired ->
                val key = endpointKey(paired.host, paired.port)
                val status = health[key]
                result +=
                    CastDevice(
                        id = paired.receiverId ?: paired.id,
                        name = status?.response?.receiverName?.takeIf { it.isNotBlank() } ?: paired.name,
                        host = paired.host,
                        port = paired.port,
                        protocolVersion = status?.response?.protocolVersion ?: paired.protocolVersion,
                        pairingRequired = status?.response?.pairingRequired ?: true,
                        isPaired = true,
                        pairedDeviceId = paired.id,
                        isOnline = status?.online == true,
                        source = DiscoverySource.PAIRED,
                        lastSeenMillis = status?.checkedAtMillis ?: paired.lastSeenMillis,
                    )
            }

            manualEndpoints.values.forEach { manual ->
                val key = endpointKey(manual.host, manual.port)
                val pairedAtEndpoint =
                    pairedSnapshot.any { endpointKey(it.host, it.port) == key || it.receiverId == manual.id }
                if (!pairedAtEndpoint && !discovered.containsKey(key)) {
                    val status = health[key]
                    result +=
                        CastDevice(
                            id = status?.response?.receiverId ?: manual.id,
                            name =
                                status?.response?.receiverName?.takeIf { it.isNotBlank() } ?: manual.label
                                    ?: "${manual.host}:${manual.port}",
                            host = manual.host,
                            port = manual.port,
                            protocolVersion = status?.response?.protocolVersion ?: CastProtocol.VERSION,
                            pairingRequired = status?.response?.pairingRequired ?: true,
                            isPaired = false,
                            pairedDeviceId = null,
                            isOnline = status?.online == true,
                            source = DiscoverySource.MANUAL,
                            lastSeenMillis = status?.checkedAtMillis ?: manual.addedAtMillis,
                        )
                }
            }

            _devices.value =
                result.sortedWith(
                    compareByDescending<CastDevice> { it.isPaired }
                        .thenByDescending { it.isOnline }
                        .thenBy { it.name.lowercase() },
                )
        }
    }

    @Suppress("ReturnCount")
    private fun parseHostAndPort(
        rawHost: String,
        rawPort: String?,
    ): Pair<String, Int>? {
        val trimmed = rawHost.trim()
        if (trimmed.isEmpty()) return null
        val portOverride =
            rawPort?.trim()?.takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: return null }
        val uriText = if (trimmed.contains("://")) trimmed else "http://$trimmed"
        val uri = runCatching { URI(uriText) }.getOrNull() ?: return null
        val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
        val port = portOverride ?: uri.port.takeIf { it > 0 } ?: CastDiscoveryConstants.DEFAULT_CONTROL_PORT
        if (port !in 1..65535) return null
        return host to port
    }

    private fun endpointKey(
        host: String,
        port: Int,
    ): String = "${host.lowercase()}:$port"

    companion object {
        private const val DEFAULT_POLL_INTERVAL_MILLIS = 5_000L
        private const val DEFAULT_DISCOVERY_TIMEOUT_MILLIS = 1_500L
        private const val PROBE_TIMEOUT_MILLIS = 1_200
    }
}
