package com.zapvideostreamer.core.cast

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@Suppress("ReturnCount")
object ReceiverProbe {
    fun ping(
        host: String,
        port: Int,
        timeoutMillis: Int = 1_500,
    ): CastPingResponse? {
        val connection =
            runCatching {
                (
                    URL(
                        "http://${PairingClient.formatHost(host)}:$port${CastProtocol.PING_PATH}",
                    ).openConnection() as HttpURLConnection
                )
                    .apply {
                        requestMethod = "GET"
                        connectTimeout = timeoutMillis
                        readTimeout = timeoutMillis
                        instanceFollowRedirects = false
                        setRequestProperty("Accept", "application/json")
                        setRequestProperty(CastProtocol.HEADER_PROTOCOL, CastProtocol.VERSION.toString())
                    }
            }.getOrNull() ?: return null
        return try {
            val status = connection.responseCode
            if (status !in 200..299) return null
            val body = connection.inputStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            runCatching { CastJson.decodePingResponse(body) }.getOrNull()
        } catch (_: IOException) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
