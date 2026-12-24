package com.zapvideostreamer.core.cast

import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

object NetworkBroadcastAddresses {
    @Suppress("NestedBlockDepth")
    fun resolve(): List<InetAddress> {
        val addresses = linkedSetOf<InetAddress>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
        if (interfaces != null) {
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                val usable =
                    runCatching { networkInterface.isUp && !networkInterface.isLoopback }.getOrDefault(false)
                if (!usable) continue
                networkInterface.interfaceAddresses.forEach { interfaceAddress ->
                    interfaceAddress.broadcast?.let { broadcast ->
                        if (broadcast.address.size == 4) addresses += broadcast
                    }
                }
            }
        }
        runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()?.let { addresses += it }
        return addresses.toList()
    }
}

@Suppress("LoopWithTooManyJumpStatements", "TooManyFunctions")
class UdpDiscoveryClient(
    private val discoveryPort: Int = CastDiscoveryConstants.UDP_DISCOVERY_PORT,
    private val timeoutMillis: Long = 1_500L,
    private val clock: () -> Long = System::currentTimeMillis,
    private val targetAddressesProvider: () -> List<InetAddress> = NetworkBroadcastAddresses::resolve,
) {
    fun discover(): List<DiscoveredReceiver> {
        val socket =
            DatagramSocket().apply {
                broadcast = true
                soTimeout = RECEIVE_POLL_TIMEOUT_MILLIS
            }
        try {
            val request =
                JSONObject()
                    .put("type", CastDiscoveryConstants.DISCOVER_REQUEST_TYPE)
                    .put("protocolVersion", CastProtocol.VERSION)
                    .toString()
                    .toByteArray(Charsets.UTF_8)
            targetAddressesProvider().forEach { address ->
                ignoreCastFailure {
                    socket.send(DatagramPacket(request, request.size, address, discoveryPort))
                }
            }
            val found = linkedMapOf<String, DiscoveredReceiver>()
            val deadline = clock() + timeoutMillis
            val buffer = ByteArray(MAX_PACKET_BYTES)
            while (clock() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                val received =
                    try {
                        socket.receive(packet)
                        true
                    } catch (_: SocketTimeoutException) {
                        false
                    } catch (_: IOException) {
                        false
                    }
                if (received) {
                    parseAnnouncement(packet)?.let { receiver ->
                        found[receiver.id] = receiver
                    }
                }
            }
            return found.values.toList()
        } finally {
            socket.close()
        }
    }

    @Suppress("ReturnCount")
    private fun parseAnnouncement(packet: DatagramPacket): DiscoveredReceiver? {
        val json =
            runCatching {
                JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
            }.getOrNull() ?: return null
        if (json.optString("type") != CastDiscoveryConstants.ANNOUNCE_TYPE) return null
        val port = json.optInt("port", CastDiscoveryConstants.DEFAULT_CONTROL_PORT)
        if (port !in 1..65535) return null
        val host = json.optString("host").takeIf { it.isNotBlank() } ?: packet.address?.hostAddress ?: return null
        val id = json.optString("receiverId").ifBlank { "udp-$host:$port" }
        val name = json.optString("name").ifBlank { id }
        return DiscoveredReceiver(
            id = id,
            name = name,
            host = host,
            port = port,
            protocolVersion = json.optInt("protocolVersion", CastProtocol.VERSION),
            pairingRequired = json.optBoolean("pairingRequired", true),
            source = DiscoverySource.UDP,
            lastSeenMillis = clock(),
        )
    }

    companion object {
        private const val MAX_PACKET_BYTES = 4096
        private const val RECEIVE_POLL_TIMEOUT_MILLIS = 150
    }
}

@Suppress("ReturnCount", "TooManyFunctions", "LoopWithTooManyJumpStatements")
class UdpDiscoveryResponder(
    private val receiverId: String,
    private val receiverName: String,
    private val controlPort: Int,
    discoveryPort: Int = CastDiscoveryConstants.UDP_DISCOVERY_PORT,
    bindAddress: String = "0.0.0.0",
    private val advertisedHost: String? = null,
    private val protocolVersion: Int = CastProtocol.VERSION,
    private val pairingRequired: Boolean = true,
) : AutoCloseable {
    private val socket: DatagramSocket =
        DatagramSocket(null).apply {
            reuseAddress = true
            broadcast = true
            bind(InetSocketAddress(bindAddress, discoveryPort))
        }
    private val thread =
        Thread({ receiveLoop() }, "wvc-udp-discovery").apply {
            isDaemon = true
        }

    @Volatile
    private var running = false

    val port: Int
        get() = socket.localPort

    fun start(): UdpDiscoveryResponder {
        if (!running) {
            running = true
            thread.start()
        }
        return this
    }

    private fun receiveLoop() {
        val buffer = ByteArray(2048)
        while (running) {
            val packet = DatagramPacket(buffer, buffer.size)
            val received =
                try {
                    socket.receive(packet)
                    true
                } catch (_: IOException) {
                    false
                }
            if (!received) continue
            val request =
                runCatching {
                    JSONObject(String(packet.data, packet.offset, packet.length, Charsets.UTF_8))
                }.getOrNull() ?: continue
            if (request.optString("type") != CastDiscoveryConstants.DISCOVER_REQUEST_TYPE) continue
            val reply =
                JSONObject()
                    .put("type", CastDiscoveryConstants.ANNOUNCE_TYPE)
                    .put("receiverId", receiverId)
                    .put("name", receiverName)
                    .put("port", controlPort)
                    .put("protocolVersion", protocolVersion)
                    .put("pairingRequired", pairingRequired)
                    .apply {
                        advertisedHost?.takeIf { it.isNotBlank() }?.let { put("host", it) }
                    }.toString()
                    .toByteArray(Charsets.UTF_8)
            ignoreCastFailure {
                socket.send(DatagramPacket(reply, reply.size, packet.socketAddress))
            }
        }
    }

    override fun close() {
        running = false
        ignoreCastFailure { socket.close() }
        thread.interrupt()
    }
}
