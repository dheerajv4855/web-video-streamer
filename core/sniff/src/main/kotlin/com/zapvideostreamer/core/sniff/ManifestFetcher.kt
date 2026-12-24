package com.zapvideostreamer.core.sniff

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class ManifestFetchResult(
    val url: String,
    val body: String,
    val contentType: String?,
)

interface ManifestFetcher {
    suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        referer: String?,
    ): ManifestFetchResult
}

class HttpUrlConnectionManifestFetcher(
    private val connectTimeoutMillis: Int = 12_000,
    private val readTimeoutMillis: Int = 20_000,
    private val maxBytes: Int = 5 * 1024 * 1024,
) : ManifestFetcher {
    override suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        referer: String?,
    ): ManifestFetchResult =
        withContext(Dispatchers.IO) {
            val connection =
                (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = connectTimeoutMillis
                    readTimeout = readTimeoutMillis
                    instanceFollowRedirects = true
                    setRequestProperty(
                        "Accept",
                        "application/vnd.apple.mpegurl,application/dash+xml,application/x-mpegURL,*/*",
                    )
                    headers.forEach { (key, value) ->
                        if (key.isNotBlank() && value.isNotBlank()) {
                            setRequestProperty(key, value)
                        }
                    }
                    cookies?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Cookie", it) }
                    userAgent?.takeIf { it.isNotBlank() }?.let { setRequestProperty("User-Agent", it) }
                    referer?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Referer", it) }
                }
            try {
                val status = connection.responseCode
                if (status !in 200..299) {
                    throw IOException("HTTP $status while fetching manifest")
                }
                val body = readBody(connection).toString(Charsets.UTF_8)
                ManifestFetchResult(
                    url = connection.url?.toString() ?: url,
                    body = body,
                    contentType = connection.contentType,
                )
            } finally {
                connection.disconnect()
            }
        }

    private suspend fun readBody(connection: HttpURLConnection): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        connection.inputStream.use { input ->
            while (true) {
                coroutineContext.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                if (output.size() + count > maxBytes) {
                    throw IOException("Manifest exceeds maximum allowed size")
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }
}
