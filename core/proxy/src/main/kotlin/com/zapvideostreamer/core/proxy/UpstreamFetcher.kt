package com.zapvideostreamer.core.proxy

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpstreamRequest(
    val url: String,
    val method: String = "GET",
    val headers: Map<String, String> = emptyMap(),
    val range: String? = null,
)

data class UpstreamResponse(
    val statusCode: Int,
    val headers: Map<String, String>,
    val contentLength: Long?,
    val body: InputStream?,
    val finalUrl: String,
    private val closeAction: () -> Unit,
) : Closeable {
    override fun close() {
        ignoreErrors { body?.close() }
        ignoreErrors { closeAction() }
    }
}

private fun ignoreErrors(block: () -> Unit) {
    val result = runCatching(block)
    if (result.isFailure) return
}

interface UpstreamFetcher {
    fun fetch(request: UpstreamRequest): UpstreamResponse
}

class HttpUrlConnectionUpstreamFetcher(
    private val connectTimeoutMillis: Int = 15_000,
    private val readTimeoutMillis: Int = 30_000,
    private val followRedirects: Boolean = true,
) : UpstreamFetcher {
    override fun fetch(request: UpstreamRequest): UpstreamResponse {
        val connection =
            (URL(request.url).openConnection() as HttpURLConnection).apply {
                this.requestMethod = request.method
                connectTimeout = connectTimeoutMillis
                readTimeout = readTimeoutMillis
                instanceFollowRedirects = followRedirects
                setRequestProperty("Accept", "*/*")
                request.headers.forEach { (key, value) ->
                    if (key.isNotBlank() && value.isNotBlank()) setRequestProperty(key, value)
                }
                request.range?.takeIf { it.isNotBlank() }?.let { setRequestProperty("Range", it) }
            }
        return try {
            val status = connection.responseCode
            val responseHeaders = collectHeaders(connection)
            val contentLength =
                responseHeaders.entries
                    .firstOrNull { it.key.equals("Content-Length", ignoreCase = true) }
                    ?.value
                    ?.toLongOrNull()
                    ?: connection.contentLengthLong.takeIf { it >= 0L }
            val noBody = request.method.equals("HEAD", ignoreCase = true) || status == 204 || status == 304
            val body =
                when {
                    noBody -> null
                    status >= 400 -> connection.errorStream
                    else -> connection.inputStream
                }
            UpstreamResponse(
                statusCode = status,
                headers = responseHeaders,
                contentLength = contentLength,
                body = body,
                finalUrl = connection.url?.toString() ?: request.url,
                closeAction = { connection.disconnect() },
            )
        } catch (error: IOException) {
            connection.disconnect()
            throw error
        }
    }

    private fun collectHeaders(connection: HttpURLConnection): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val fields = connection.headerFields
        fields.forEach { (name, values) ->
            if (name.isNullOrBlank() || values.isNullOrEmpty()) return@forEach
            if (name.equals("Set-Cookie", ignoreCase = true)) return@forEach
            result[name] = values.joinToString(", ")
        }
        return result
    }
}
