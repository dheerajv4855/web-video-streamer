package com.zapvideostreamer.core.cast

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URL

@Suppress(
    "TooManyFunctions",
    "ReturnCount",
    "LoopWithTooManyJumpStatements",
    "ThrowsCount",
    "StringShouldBeRawString",
)
class CastControlClient(
    baseUrl: String,
    private val authToken: String,
    private val connectTimeoutMillis: Int = 5_000,
    private val readTimeoutMillis: Int = 5_000,
) : AutoCloseable {
    private val baseUrl: String = baseUrl.trimEnd('/')
    private val uri: URI = URI(this.baseUrl)

    init {
        require(uri.scheme == "http") { "Cast control client supports local http endpoints only" }
    }

    private var sessionId: String? = null
    private var eventsPath: String? = null
    private var socket: Socket? = null
    private var webSocket: WebSocketConnection? = null
    private var readerThread: Thread? = null
    private var sequence = 0L

    val currentSessionId: String?
        get() = sessionId

    fun createSession(request: CastSessionRequest): CastSessionAccepted {
        val response = httpRequest("POST", CastProtocol.SESSIONS_PATH, CastJson.encodeSessionRequest(request))
        if (response.status !in 200..299) {
            throw IOException("Cast session creation failed: HTTP ${response.status} ${response.body}")
        }
        val accepted = CastJson.decodeSessionAccepted(response.body)
        sessionId = accepted.sessionId
        eventsPath = accepted.eventsPath
        return accepted
    }

    fun connectEvents(onEvent: (CastEvent) -> Unit): Boolean {
        val id = sessionId ?: return false
        val path = eventsPath ?: CastProtocol.eventsPath(id)
        return runCatching { openEventSocket(path, onEvent) }.getOrDefault(false)
    }

    fun sendCommand(command: CastCommand): Boolean {
        val id = sessionId ?: return false
        sequence++
        val envelope = CastCommandEnvelope(id, sequence, command)
        val response =
            runCatching {
                httpRequest("POST", CastProtocol.commandsPath(id), CastJson.encodeEnvelope(envelope))
            }.getOrNull() ?: return false
        return response.status in 200..299
    }

    fun sendCommandViaWebSocket(command: CastCommand): Boolean {
        val id = sessionId ?: return false
        val connection = webSocket ?: return false
        sequence++
        val envelope = CastCommandEnvelope(id, sequence, command)
        return runCatching {
            connection.sendText(CastJson.encodeEnvelope(envelope))
            true
        }.getOrDefault(false)
    }

    fun sessionSnapshot(): CastSessionSnapshot? {
        val id = sessionId ?: return null
        val response = runCatching { httpRequest("GET", CastProtocol.sessionPath(id), null) }.getOrNull() ?: return null
        if (response.status !in 200..299) return null
        return runCatching { CastJson.decodeSessionSnapshot(response.body) }.getOrNull()
    }

    fun endSession(): Boolean {
        val id = sessionId ?: return false
        val response =
            runCatching { httpRequest("DELETE", CastProtocol.sessionPath(id), null) }.getOrNull() ?: return false
        return response.status in 200..299
    }

    override fun close() {
        ignoreCastFailure { webSocket?.close() }
        ignoreCastFailure { socket?.close() }
        ignoreCastFailure { readerThread?.interrupt() }
        webSocket = null
        socket = null
        readerThread = null
    }

    private fun openEventSocket(
        path: String,
        onEvent: (CastEvent) -> Unit,
    ): Boolean {
        val host = uri.host ?: throw IOException("Invalid cast base URL")
        val port = if (uri.port > 0) uri.port else 80
        val eventSocket = Socket()
        eventSocket.connect(InetSocketAddress(host, port), connectTimeoutMillis)
        val input = BufferedInputStream(eventSocket.getInputStream())
        val output = eventSocket.getOutputStream()
        val clientKey = WebSocketProtocol.newClientKey()
        val request =
            "GET $path HTTP/1.1\r\n" +
                "Host: $host:$port\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Key: $clientKey\r\n" +
                "Sec-WebSocket-Version: 13\r\n" +
                "${CastProtocol.HEADER_AUTH}: ${CastProtocol.bearer(authToken)}\r\n" +
                "${CastProtocol.HEADER_PROTOCOL}: ${CastProtocol.VERSION}\r\n" +
                "\r\n"
        output.write(request.toByteArray(Charsets.ISO_8859_1))
        output.flush()
        val headerText = readHeaderBlock(input) ?: throw IOException("Missing WebSocket handshake response")
        val lines = headerText.split("\r\n")
        if (lines.firstOrNull()?.contains(" 101 ") != true) {
            ignoreCastFailure { eventSocket.close() }
            throw IOException("WebSocket upgrade failed: ${lines.firstOrNull()}")
        }
        val headers = linkedMapOf<String, String>()
        lines.drop(1).forEach { line ->
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
        }
        val expectedAccept = WebSocketProtocol.acceptKey(clientKey)
        if (headers["sec-websocket-accept"] != expectedAccept) {
            ignoreCastFailure { eventSocket.close() }
            throw IOException("Invalid WebSocket accept header")
        }
        eventSocket.soTimeout = 0
        val connection = WebSocketConnection(input, output, clientSide = true)
        socket = eventSocket
        webSocket = connection
        readerThread =
            Thread(
                {
                    try {
                        while (true) {
                            val text = connection.readText() ?: break
                            val event = runCatching { CastJson.decodeEvent(text) }.getOrNull()
                            if (event != null) onEvent(event)
                        }
                    } catch (_: IOException) {
                    }
                },
                "wvc-cast-events",
            ).apply {
                isDaemon = true
                start()
            }
        return true
    }

    private fun httpRequest(
        method: String,
        path: String,
        body: String?,
    ): HttpResponse {
        val connection =
            (URL("$baseUrl$path").openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = connectTimeoutMillis
                readTimeout = readTimeoutMillis
                instanceFollowRedirects = false
                setRequestProperty(CastProtocol.HEADER_AUTH, CastProtocol.bearer(authToken))
                setRequestProperty(CastProtocol.HEADER_PROTOCOL, CastProtocol.VERSION.toString())
                setRequestProperty("Accept", "application/json")
                if (body != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
            }
        try {
            if (body != null) {
                val bytes = body.toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            val responseBody = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val headers = linkedMapOf<String, String>()
            connection.headerFields.forEach { (name, values) ->
                if (!name.isNullOrBlank() && !values.isNullOrEmpty()) {
                    headers[name.lowercase()] = values.joinToString(", ")
                }
            }
            return HttpResponse(status, headers, responseBody)
        } finally {
            connection.disconnect()
        }
    }

    private fun readHeaderBlock(input: InputStream): String? {
        val output = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (output.size() < MAX_HEADER_BYTES) {
            val byte = input.read()
            if (byte < 0) return null
            output.write(byte)
            if (byte.toByte() == terminator[matched]) {
                matched++
                if (matched == terminator.size) return output.toString(Charsets.ISO_8859_1.name())
            } else {
                matched = if (byte.toByte() == terminator[0]) 1 else 0
            }
        }
        return null
    }

    private data class HttpResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: String,
    )

    companion object {
        private const val MAX_HEADER_BYTES = 16 * 1024
    }
}
