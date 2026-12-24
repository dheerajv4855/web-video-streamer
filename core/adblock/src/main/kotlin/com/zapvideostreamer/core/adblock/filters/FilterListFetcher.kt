package com.zapvideostreamer.core.adblock.filters

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

data class FetchResult(
    val body: String? = null,
    val notModified: Boolean = false,
    val etag: String? = null,
    val lastModified: String? = null,
)

interface FilterListFetcher {
    suspend fun fetch(
        url: String,
        etag: String?,
        lastModified: String?,
    ): FetchResult
}

class HttpUrlConnectionFilterListFetcher(
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
    private val maxBytes: Int = 30 * 1024 * 1024,
) : FilterListFetcher {
    override suspend fun fetch(
        url: String,
        etag: String?,
        lastModified: String?,
    ): FetchResult =
        withContext(Dispatchers.IO) {
            val connection =
                (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = connectTimeoutMillis
                    readTimeout = readTimeoutMillis
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "ZapVideoStreamer/0.1 (adblock filter updater)")
                    setRequestProperty("Accept", "text/plain,*/*")
                    etag?.takeIf { it.isNotBlank() }?.let { setRequestProperty("If-None-Match", it) }
                    lastModified?.takeIf { it.isNotBlank() }?.let {
                        setRequestProperty("If-Modified-Since", it)
                    }
                }
            try {
                val status = connection.responseCode
                if (status == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return@withContext FetchResult(
                        notModified = true,
                        etag = connection.getHeaderField("ETag") ?: etag,
                        lastModified = connection.getHeaderField("Last-Modified") ?: lastModified,
                    )
                }
                if (status !in 200..299) {
                    throw IOException("HTTP $status while fetching $url")
                }
                val body = readBody(connection)
                FetchResult(
                    body = body.toString(Charsets.UTF_8),
                    etag = connection.getHeaderField("ETag"),
                    lastModified = connection.getHeaderField("Last-Modified"),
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
                    throw IOException("Filter list exceeds maximum allowed size")
                }
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }
}
