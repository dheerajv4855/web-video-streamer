package com.zapvideostreamer.core.cast

object CastDiscoveryConstants {
    const val NSD_SERVICE_TYPE = "_wvc._tcp."
    const val UDP_DISCOVERY_PORT = 47890
    const val DEFAULT_CONTROL_PORT = 8765
    const val DISCOVER_REQUEST_TYPE = "wvc.discover"
    const val ANNOUNCE_TYPE = "wvc.announce"
}

enum class DiscoverySource {
    NSD,
    UDP,
    MANUAL,
    PAIRED,
}

data class DiscoveredReceiver(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val protocolVersion: Int = CastProtocol.VERSION,
    val pairingRequired: Boolean = true,
    val source: DiscoverySource = DiscoverySource.NSD,
    val lastSeenMillis: Long = 0L,
)

data class PairedReceiver(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val deviceToken: String,
    val receiverId: String? = null,
    val protocolVersion: Int = CastProtocol.VERSION,
    val pairedAtMillis: Long = 0L,
    val lastSeenMillis: Long = 0L,
)
