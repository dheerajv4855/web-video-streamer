package com.zapvideostreamer.core.cast

import com.zapvideostreamer.core.proxy.ProxyToken
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID

data class PairingPayload(
    val receiverId: String,
    val receiverName: String,
    val host: String,
    val port: Int,
    val pairingToken: String,
    val protocolVersion: Int = CastProtocol.VERSION,
    val expiresAtMillis: Long? = null,
) {
    fun toUri(): String {
        val params =
            linkedMapOf(
                "receiverId" to receiverId,
                "name" to receiverName,
                "host" to host,
                "port" to port.toString(),
                "token" to pairingToken,
                "protocol" to protocolVersion.toString(),
            )
        expiresAtMillis?.let { params["expires"] = it.toString() }
        return "wvc-pair://v1?" +
            params.entries.joinToString("&") { (key, value) ->
                "${encode(key)}=${encode(value)}"
            }
    }

    fun toJson(): String =
        """
        {
          "receiverId": ${quote(receiverId)},
          "receiverName": ${quote(receiverName)},
          "host": ${quote(host)},
          "port": $port,
          "pairingToken": ${quote(pairingToken)},
          "protocolVersion": $protocolVersion,
          "expiresAtMillis": ${expiresAtMillis ?: "null"}
        }
        """.trimIndent()

    companion object {
        fun parse(encoded: String?): PairingPayload? {
            val trimmed = encoded?.trim().orEmpty()
            return when {
                trimmed.startsWith("wvc-pair://", ignoreCase = true) -> parseUri(trimmed)
                trimmed.startsWith("{") -> parseJson(trimmed)
                else -> null
            }
        }

        @Suppress("ReturnCount")
        fun resolve(
            encoded: String?,
            hostOverride: String? = null,
            portOverride: Int? = null,
        ): PairingPayload? {
            val parsed = parse(encoded)
            val overrideHost = hostOverride?.trim()?.takeIf { it.isNotBlank() }
            val overridePort = portOverride?.takeIf { it in 1..65535 }
            if (parsed != null) {
                if (overrideHost == null && overridePort == null) return parsed
                return parsed.copy(
                    host = overrideHost ?: parsed.host,
                    port = overridePort ?: parsed.port,
                )
            }
            val token = encoded?.trim().orEmpty()
            if (token.isBlank() || overrideHost == null || overridePort == null) return null
            if (token.startsWith("wvc-pair://", ignoreCase = true) || token.startsWith("{")) return null
            return PairingPayload(
                receiverId = overrideHost,
                receiverName = "ZapVideoStreamer TV",
                host = overrideHost,
                port = overridePort,
                pairingToken = token,
            )
        }

        fun fromJson(json: String): PairingPayload? =
            runCatching {
                val root = org.json.JSONObject(json)
                fromValues(
                    receiverId = root.optString("receiverId"),
                    receiverName = root.optString("receiverName").ifBlank { root.optString("name") },
                    host = root.optString("host"),
                    port = root.optInt("port", 0),
                    pairingToken = root.optString("pairingToken").ifBlank { root.optString("token") },
                    protocolVersion = root.optInt("protocolVersion", root.optInt("protocol", CastProtocol.VERSION)),
                    expiresAtMillis =
                        if (root.has("expiresAtMillis") &&
                            !root.isNull("expiresAtMillis")
                        ) {
                            root.optLong("expiresAtMillis")
                        } else {
                            null
                        },
                )
            }.getOrNull()

        private fun parseUri(uri: String): PairingPayload? {
            val query = uri.substringAfter('?', "")
            if (query.isBlank()) return null
            val params = linkedMapOf<String, String>()
            query.split('&').forEach { part ->
                val index = part.indexOf('=')
                if (index > 0) {
                    val key = runCatching { decode(part.substring(0, index)) }.getOrDefault(part.substring(0, index))
                    val value =
                        runCatching {
                            decode(part.substring(index + 1))
                        }.getOrDefault(part.substring(index + 1))
                    params[key] = value
                }
            }
            return fromValues(
                receiverId = params["receiverId"].orEmpty(),
                receiverName = params["name"] ?: params["receiverName"].orEmpty(),
                host = params["host"].orEmpty(),
                port = params["port"]?.toIntOrNull() ?: 0,
                pairingToken = params["token"] ?: params["pairingToken"].orEmpty(),
                protocolVersion = params["protocol"]?.toIntOrNull() ?: CastProtocol.VERSION,
                expiresAtMillis = params["expires"]?.toLongOrNull(),
            )
        }

        @Suppress("ReturnCount")
        private fun fromValues(
            receiverId: String,
            receiverName: String,
            host: String,
            port: Int,
            pairingToken: String,
            protocolVersion: Int,
            expiresAtMillis: Long?,
        ): PairingPayload? {
            if (host.isBlank() || pairingToken.isBlank()) return null
            if (port !in 1..65535) return null
            if (protocolVersion !in 1..CastProtocol.VERSION) return null
            return PairingPayload(
                receiverId = receiverId.ifBlank { host },
                receiverName = receiverName.ifBlank { receiverId.ifBlank { host } },
                host = host,
                port = port,
                pairingToken = pairingToken,
                protocolVersion = protocolVersion,
                expiresAtMillis = expiresAtMillis,
            )
        }

        private fun parseJson(json: String): PairingPayload? = fromJson(json)

        private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

        private fun decode(value: String): String = URLDecoder.decode(value, Charsets.UTF_8.name())

        private fun quote(value: String): String = org.json.JSONObject.quote(value)
    }
}

data class PairingClaimRequest(
    val pairingToken: String,
    val deviceId: String,
    val deviceName: String,
    val protocolVersion: Int = CastProtocol.VERSION,
)

data class PairingClaimResponse(
    val deviceId: String,
    val deviceToken: String,
    val receiverName: String,
    val receiverId: String? = null,
    val protocolVersion: Int = CastProtocol.VERSION,
)

object PairingJson {
    fun encodeClaimRequest(request: PairingClaimRequest): String =
        org.json.JSONObject()
            .put("pairingToken", request.pairingToken)
            .put("deviceId", request.deviceId)
            .put("deviceName", request.deviceName)
            .put("protocolVersion", request.protocolVersion)
            .toString()

    fun decodeClaimRequest(json: String): PairingClaimRequest {
        val root = org.json.JSONObject(json)
        return PairingClaimRequest(
            pairingToken = root.getString("pairingToken"),
            deviceId = root.getString("deviceId"),
            deviceName = root.optString("deviceName"),
            protocolVersion = root.optInt("protocolVersion", CastProtocol.VERSION),
        )
    }

    fun encodeClaimResponse(response: PairingClaimResponse): String =
        org.json.JSONObject()
            .put("deviceId", response.deviceId)
            .put("deviceToken", response.deviceToken)
            .put("receiverName", response.receiverName)
            .put("receiverId", response.receiverId ?: org.json.JSONObject.NULL)
            .put("protocolVersion", response.protocolVersion)
            .toString()

    fun decodeClaimResponse(json: String): PairingClaimResponse {
        val root = org.json.JSONObject(json)
        return PairingClaimResponse(
            deviceId = root.getString("deviceId"),
            deviceToken = root.getString("deviceToken"),
            receiverName = root.optString("receiverName"),
            receiverId =
                if (root.has("receiverId") &&
                    !root.isNull("receiverId")
                ) {
                    root.optString("receiverId")
                } else {
                    null
                },
            protocolVersion = root.optInt("protocolVersion", CastProtocol.VERSION),
        )
    }
}

interface PairingPersistence {
    fun loadDevices(): List<PairingManager.PairedDevice>

    fun saveDevices(devices: List<PairingManager.PairedDevice>)
}

@Suppress("TooManyFunctions", "ReturnCount")
class PairingManager(
    val receiverId: String = UUID.randomUUID().toString(),
    receiverName: String = "ZapVideoStreamer TV",
    private val clock: () -> Long = System::currentTimeMillis,
    private val tokenGenerator: () -> String = { ProxyToken.generate() },
    private val ticketTtlMillis: Long = DEFAULT_TICKET_TTL_MILLIS,
    private val persistence: PairingPersistence? = null,
) {
    data class PairingTicket(
        val token: String,
        val receiverId: String,
        val receiverName: String,
        val expiresAtMillis: Long,
    )

    data class PairedDevice(
        val deviceId: String,
        val deviceName: String,
        val deviceToken: String,
        val pairedAtMillis: Long,
        val lastSeenMillis: Long,
    )

    data class PairingOutcome(
        val response: PairingClaimResponse? = null,
        val error: String? = null,
    ) {
        val success: Boolean
            get() = response != null
    }

    @Volatile
    var receiverName: String = receiverName
        private set

    private val lock = Any()
    private val tickets = linkedMapOf<String, PairingTicket>()
    private val devices = linkedMapOf<String, PairedDevice>()

    init {
        persistence?.loadDevices()?.forEach { device -> devices[device.deviceId] = device }
    }

    fun updateReceiverName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty()) receiverName = trimmed
    }

    fun createTicket(receiverNameOverride: String? = null): PairingTicket {
        val now = clock()
        val token = tokenGenerator()
        val ticket =
            PairingTicket(
                token = token,
                receiverId = receiverId,
                receiverName = receiverNameOverride?.takeIf { it.isNotBlank() } ?: receiverName,
                expiresAtMillis = now + ticketTtlMillis,
            )
        synchronized(lock) {
            pruneExpiredTickets(now)
            tickets[token] = ticket
            while (tickets.size > MAX_ACTIVE_TICKETS) {
                val oldest = tickets.keys.firstOrNull() ?: break
                tickets.remove(oldest)
            }
        }
        return ticket
    }

    fun createPayload(
        host: String,
        port: Int,
    ): PairingPayload {
        val ticket = createTicket()
        return PairingPayload(
            receiverId = ticket.receiverId,
            receiverName = ticket.receiverName,
            host = host,
            port = port,
            pairingToken = ticket.token,
            protocolVersion = CastProtocol.VERSION,
            expiresAtMillis = ticket.expiresAtMillis,
        )
    }

    fun claim(request: PairingClaimRequest): PairingOutcome {
        if (request.protocolVersion !in 1..CastProtocol.VERSION) {
            return PairingOutcome(error = "Unsupported protocol version")
        }
        val deviceId = request.deviceId.trim()
        if (deviceId.isEmpty()) return PairingOutcome(error = "Missing device id")
        val now = clock()
        return synchronized(lock) {
            pruneExpiredTickets(now)
            val ticket =
                tickets[request.pairingToken] ?: return PairingOutcome(error = "Invalid or expired pairing ticket")
            tickets.remove(request.pairingToken)
            val deviceToken = tokenGenerator()
            val device =
                PairedDevice(
                    deviceId = deviceId,
                    deviceName = request.deviceName.trim().ifBlank { deviceId },
                    deviceToken = deviceToken,
                    pairedAtMillis = now,
                    lastSeenMillis = now,
                )
            devices[deviceId] = device
            saveLocked()
            PairingOutcome(
                response =
                    PairingClaimResponse(
                        deviceId = deviceId,
                        deviceToken = deviceToken,
                        receiverName = ticket.receiverName,
                        receiverId = ticket.receiverId,
                        protocolVersion = CastProtocol.VERSION,
                    ),
            )
        }
    }

    fun isValidToken(token: String?): Boolean {
        if (token.isNullOrBlank()) return false
        synchronized(lock) {
            return devices.values.any { device ->
                MessageDigest.isEqual(device.deviceToken.toByteArray(), token.toByteArray())
            }
        }
    }

    fun isTicketActive(token: String): Boolean {
        val now = clock()
        return synchronized(lock) {
            pruneExpiredTickets(now)
            tickets.containsKey(token)
        }
    }

    fun pairedDevices(): List<PairedDevice> =
        synchronized(lock) {
            devices.values.toList()
        }

    fun revokeDevice(deviceId: String): Boolean {
        val removed =
            synchronized(lock) {
                val existed = devices.remove(deviceId) != null
                if (existed) saveLocked()
                existed
            }
        return removed
    }

    fun markDeviceSeen(deviceId: String): PairedDevice? {
        val updated =
            synchronized(lock) {
                val existing = devices[deviceId] ?: return null
                existing.copy(lastSeenMillis = clock()).also {
                    devices[deviceId] = it
                    saveLocked()
                }
            }
        return updated
    }

    private fun pruneExpiredTickets(now: Long) {
        val expired = tickets.entries.filter { it.value.expiresAtMillis <= now }.map { it.key }
        expired.forEach { tickets.remove(it) }
    }

    private fun saveLocked() {
        persistence?.saveDevices(devices.values.toList())
    }

    companion object {
        const val DEFAULT_TICKET_TTL_MILLIS: Long = 5 * 60 * 1000L
        private const val MAX_ACTIVE_TICKETS = 16
    }
}

@Suppress("TooManyFunctions")
object PairingClient {
    fun pair(
        payload: PairingPayload,
        deviceId: String,
        deviceName: String,
        timeoutMillis: Int = 5_000,
        clock: () -> Long = System::currentTimeMillis,
    ): PairedReceiver {
        val response = claim(payload, deviceId, deviceName, timeoutMillis)
        val now = clock()
        return PairedReceiver(
            id = response.receiverId ?: payload.receiverId,
            name = response.receiverName.ifBlank { payload.receiverName },
            host = payload.host,
            port = payload.port,
            deviceToken = response.deviceToken,
            receiverId = response.receiverId ?: payload.receiverId,
            protocolVersion = response.protocolVersion,
            pairedAtMillis = now,
            lastSeenMillis = now,
        )
    }

    fun claim(
        payload: PairingPayload,
        deviceId: String,
        deviceName: String,
        timeoutMillis: Int = 5_000,
    ): PairingClaimResponse {
        val baseUrl = "http://${formatHost(payload.host)}:${payload.port}"
        val connection =
            (URL("$baseUrl${CastProtocol.PAIR_CLAIM_PATH}").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = timeoutMillis
                readTimeout = timeoutMillis
                instanceFollowRedirects = false
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty(CastProtocol.HEADER_PROTOCOL, CastProtocol.VERSION.toString())
            }
        try {
            val body =
                PairingJson
                    .encodeClaimRequest(
                        PairingClaimRequest(
                            pairingToken = payload.pairingToken,
                            deviceId = deviceId,
                            deviceName = deviceName,
                            protocolVersion = CastProtocol.VERSION,
                        ),
                    ).toByteArray(Charsets.UTF_8)
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val responseText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IOException("Pairing failed: HTTP $status $responseText")
            }
            return PairingJson.decodeClaimResponse(responseText)
        } finally {
            connection.disconnect()
        }
    }

    internal fun formatHost(host: String): String = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
}
