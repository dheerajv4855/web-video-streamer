package com.zapvideostreamer.core.proxy

import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom

data class ProxyUpstream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val cookies: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
)

enum class ProxyResourceKind {
    FILE,
    HLS_MANIFEST,
    DASH_MANIFEST,
}

data class ProxyResource(
    val url: String,
    val routeId: String,
)

data class ProxyMetrics(
    val requestsServed: Long = 0L,
    val bytesRelayed: Long = 0L,
    val activeConnections: Int = 0,
    val failedRequests: Long = 0L,
)

data class ProxyServerConfig(
    val bindAddress: String = "127.0.0.1",
    val port: Int = 0,
    val advertisedHost: String? = null,
    val token: String = ProxyToken.generate(),
    val maxRoutes: Int = 4000,
    val maxHeaderBytes: Int = 16 * 1024,
    val connectTimeoutMillis: Int = 15_000,
    val readTimeoutMillis: Int = 30_000,
    val maxManifestBytes: Int = 5 * 1024 * 1024,
    val maxConnections: Int = 16,
) {
    val hostForUrls: String
        get() =
            advertisedHost?.takeIf { it.isNotBlank() }
                ?: if (bindAddress == "0.0.0.0" || bindAddress == "::") "127.0.0.1" else bindAddress
}

object ProxyToken {
    private val random = SecureRandom()

    fun generate(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { byte -> "%02x".format(byte) }
    }

    fun constantTimeEquals(
        expected: String,
        actual: String,
    ): Boolean =
        MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            actual.toByteArray(Charsets.UTF_8),
        )
}

object LanAddressResolver {
    fun findSiteLocalIpv4(): String? = siteLocalIpv4Addresses().firstOrNull()

    fun siteLocalIpv4Addresses(): List<String> {
        val result = mutableListOf<String>()
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return emptyList()
        while (interfaces.hasMoreElements()) {
            val networkInterface = interfaces.nextElement()
            val usable =
                runCatching { networkInterface.isUp && !networkInterface.isLoopback }.getOrDefault(false)
            if (!usable) continue
            val addresses = networkInterface.inetAddresses
            while (addresses.hasMoreElements()) {
                val address = addresses.nextElement()
                if (!address.isLoopbackAddress && address.isSiteLocalAddress && address.address.size == 4) {
                    result += address.hostAddress ?: continue
                }
            }
        }
        return result.distinct()
    }
}
