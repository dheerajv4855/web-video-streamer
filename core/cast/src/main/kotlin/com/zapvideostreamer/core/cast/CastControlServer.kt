package com.zapvideostreamer.core.cast

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

@Suppress(
    "TooManyFunctions",
    "ReturnCount",
    "LongMethod",
    "NestedBlockDepth",
    "LoopWithTooManyJumpStatements",
    "CyclomaticComplexMethod",
    "StringShouldBeRawString",
)
class CastControlServer(
    private val authToken: String,
    private val bindAddress: String = "127.0.0.1",
    private val port: Int = 0,
    private val advertisedHost: String? = null,
    private val listener: Listener = object : Listener {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val pairingManager: PairingManager? = null,
    private val receiverId: String? = null,
    private val receiverName: String? = null,
) : AutoCloseable {
    interface Listener {
        fun onSessionStarted(request: CastSessionRequest) = Unit

        fun onCommand(envelope: CastCommandEnvelope) = Unit

        fun onSessionEnded(
            sessionId: String,
            reason: String?,
        ) = Unit

        fun onEventConnectionOpened(sessionId: String) = Unit
    }

    private data class SessionRecord(
        val request: CastSessionRequest,
        var playback: PlaybackState,
        val createdAtMillis: Long,
    )

    private data class HttpRequest(
        val method: String,
        val target: String,
        val version: String,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        val path: String
            get() = target.substringBefore('?')
    }

    private data class SessionRoute(
        val sessionId: String,
        val action: String?,
    )

    private val lock = Any()
    private val sessions = LinkedHashMap<String, SessionRecord>()
    private val eventConnections = ConcurrentHashMap<String, CopyOnWriteArraySet<WebSocketConnection>>()
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null

    @Volatile
    private var running = false

    val actualPort: Int
        get() = serverSocket?.localPort ?: error("Cast control server is not running")

    val baseUrl: String
        get() = "http://${hostForUrls()}:$actualPort"

    fun start(): CastControlServer {
        synchronized(lock) {
            if (running) return this
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(bindAddress, port), 50)
            serverSocket = socket
            running = true
            executor =
                Executors.newCachedThreadPool { runnable ->
                    Thread(runnable, "wvc-cast-server").apply { isDaemon = true }
                }
            Thread({ acceptLoop(socket) }, "wvc-cast-accept").apply {
                isDaemon = true
                start()
            }
            return this
        }
    }

    fun sessionSnapshot(sessionId: String): CastSessionSnapshot? {
        val record = synchronized(lock) { sessions[sessionId] } ?: return null
        return record.toSnapshot()
    }

    fun activeSessions(): List<CastSessionSnapshot> = synchronized(lock) { sessions.values.map { it.toSnapshot() } }

    fun publishPlayback(
        sessionId: String,
        state: PlaybackState,
    ): Boolean {
        synchronized(lock) {
            val record = sessions[sessionId] ?: return false
            record.playback = state
        }
        publishEvent(sessionId, CastEvent.PlaybackUpdate(sessionId, state))
        return true
    }

    fun endSession(
        sessionId: String,
        reason: String? = null,
    ): Boolean {
        val removed =
            synchronized(lock) {
                sessions.remove(sessionId) != null
            }
        if (!removed) return false
        publishEvent(sessionId, CastEvent.SessionEnded(sessionId, reason))
        val connections = eventConnections.remove(sessionId) ?: emptySet()
        connections.forEach { connection ->
            ignoreCastFailure { connection.close() }
        }
        listener.onSessionEnded(sessionId, reason)
        return true
    }

    override fun close() {
        synchronized(lock) {
            if (!running) return
            running = false
            ignoreCastFailure { serverSocket?.close() }
            serverSocket = null
            executor?.shutdownNow()
            executor = null
            eventConnections.values.forEach { connections ->
                connections.forEach { connection -> ignoreCastFailure { connection.close() } }
            }
            eventConnections.clear()
            sessions.clear()
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client = runCatching { socket.accept() }.getOrNull() ?: break
            val worker = executor
            if (worker == null) {
                ignoreCastFailure { client.close() }
                break
            }
            try {
                worker.execute { handleConnection(client) }
            } catch (_: RejectedExecutionException) {
                ignoreCastFailure { client.close() }
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        socket.use { client ->
            client.soTimeout = 15_000
            val input = BufferedInputStream(client.getInputStream())
            val output = client.getOutputStream()
            val request = runCatching { readRequest(input) }.getOrNull()
            if (request == null) {
                writeJson(output, 400, """{"error":"Bad Request"}""")
                return
            }
            val method = request.method.uppercase()
            if (request.path == CastProtocol.PING_PATH && method == "GET") {
                handlePing(output)
                return
            }
            if (request.path == CastProtocol.PAIR_CLAIM_PATH && method == "POST") {
                handlePairClaim(request, output)
                return
            }
            if (!isAuthorized(request.headers["authorization"])) {
                writeJson(
                    output,
                    401,
                    """{"error":"Unauthorized"}""",
                    extraHeaders = mapOf("WWW-Authenticate" to "Bearer"),
                )
                return
            }
            if (request.path == CastProtocol.SESSIONS_PATH && method == "POST") {
                handleCreateSession(request, output)
                return
            }
            val route = parseSessionRoute(request.path)
            if (route == null) {
                writeJson(output, 404, """{"error":"Not Found"}""")
                return
            }
            when {
                route.action == "events" && method == "GET" && WebSocketProtocol.isUpgradeRequest(request.headers) -> {
                    handleEventSocket(client, input, output, request, route.sessionId)
                }
                route.action == "commands" && method == "POST" -> handleCommand(route.sessionId, request, output)
                route.action == null && method == "GET" -> handleGetSession(route.sessionId, output)
                route.action == null && method == "DELETE" -> handleDeleteSession(route.sessionId, output)
                else -> writeJson(output, 404, """{"error":"Not Found"}""")
            }
        }
    }

    private fun handlePing(output: OutputStream) {
        val response =
            CastPingResponse(
                receiverId = receiverId ?: pairingManager?.receiverId,
                receiverName = receiverName ?: pairingManager?.receiverName,
                protocolVersion = CastProtocol.VERSION,
                pairingRequired = true,
            )
        writeJson(output, 200, CastJson.encodePingResponse(response))
    }

    private fun handlePairClaim(
        request: HttpRequest,
        output: OutputStream,
    ) {
        val manager = pairingManager
        if (manager == null) {
            writeJson(output, 404, """{"error":"Pairing not enabled"}""")
            return
        }
        val claim = runCatching { PairingJson.decodeClaimRequest(String(request.body, Charsets.UTF_8)) }.getOrNull()
        if (claim == null) {
            writeJson(output, 400, """{"error":"Invalid pairing request"}""")
            return
        }
        val outcome = manager.claim(claim)
        val response = outcome.response
        if (response == null) {
            val error = org.json.JSONObject().put("error", outcome.error ?: "Pairing failed").toString()
            writeJson(output, 401, error)
        } else {
            writeJson(output, 200, PairingJson.encodeClaimResponse(response))
        }
    }

    private fun isAuthorized(header: String?): Boolean {
        if (CastProtocol.isAuthorized(header, authToken)) return true
        val token = extractBearerToken(header) ?: return false
        return pairingManager?.isValidToken(token) == true
    }

    private fun extractBearerToken(header: String?): String? {
        if (header == null) return null
        val prefix = "Bearer "
        return if (header.startsWith(prefix)) header.removePrefix(prefix).trim().takeIf { it.isNotEmpty() } else null
    }

    private fun handleCreateSession(
        request: HttpRequest,
        output: OutputStream,
    ) {
        val decoded =
            runCatching { CastJson.decodeSessionRequest(String(request.body, Charsets.UTF_8)) }.getOrNull()
        if (decoded == null || decoded.sessionId.isBlank() || decoded.media.url.isBlank()) {
            writeJson(output, 400, """{"error":"Invalid session request"}""")
            return
        }
        if (decoded.protocolVersion > CastProtocol.VERSION) {
            writeJson(output, 426, """{"error":"Unsupported protocol version"}""")
            return
        }
        val playback =
            PlaybackState(
                status = if (decoded.autoplay) PlaybackStatus.BUFFERING else PlaybackStatus.IDLE,
                positionMs = decoded.startPositionMs,
                durationMs = decoded.media.durationMs,
            )
        synchronized(lock) {
            sessions[decoded.sessionId] = SessionRecord(decoded, playback, clock())
        }
        listener.onSessionStarted(decoded)
        val accepted =
            CastSessionAccepted(
                sessionId = decoded.sessionId,
                protocolVersion = CastProtocol.VERSION,
                eventsPath = CastProtocol.eventsPath(decoded.sessionId),
            )
        writeJson(output, 201, CastJson.encodeSessionAccepted(accepted))
    }

    private fun handleGetSession(
        sessionId: String,
        output: OutputStream,
    ) {
        val snapshot =
            synchronized(lock) { sessions[sessionId]?.toSnapshot() }
        if (snapshot == null) {
            writeJson(output, 404, """{"error":"Not Found"}""")
        } else {
            writeJson(output, 200, CastJson.encodeSessionSnapshot(snapshot))
        }
    }

    private fun handleDeleteSession(
        sessionId: String,
        output: OutputStream,
    ) {
        if (endSession(sessionId, "client_request")) {
            writeJson(output, 204, "")
        } else {
            writeJson(output, 404, """{"error":"Not Found"}""")
        }
    }

    private fun handleCommand(
        sessionId: String,
        request: HttpRequest,
        output: OutputStream,
    ) {
        val exists = synchronized(lock) { sessions.containsKey(sessionId) }
        if (!exists) {
            writeJson(output, 404, """{"error":"Not Found"}""")
            return
        }
        val envelope =
            runCatching { CastJson.decodeEnvelope(String(request.body, Charsets.UTF_8)) }.getOrNull()
        if (envelope == null || envelope.sessionId != sessionId) {
            writeJson(output, 400, """{"error":"Invalid command"}""")
            return
        }
        val result = runCatching { listener.onCommand(envelope) }
        val error = result.exceptionOrNull()?.message
        publishEvent(sessionId, CastEvent.CommandAck(sessionId, envelope.sequence, result.isSuccess, error))
        writeJson(output, 200, """{"accepted":${result.isSuccess}}""")
    }

    private fun handleEventSocket(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        request: HttpRequest,
        sessionId: String,
    ) {
        if (!synchronized(lock) { sessions.containsKey(sessionId) }) {
            writeJson(output, 404, """{"error":"Not Found"}""", extraHeaders = mapOf("Connection" to "close"))
            return
        }
        val key = request.headers["sec-websocket-key"] ?: return
        val accept = WebSocketProtocol.acceptKey(key)
        val handshake =
            "HTTP/1.1 101 Switching Protocols\r\n" +
                "Upgrade: websocket\r\n" +
                "Connection: Upgrade\r\n" +
                "Sec-WebSocket-Accept: $accept\r\n" +
                "${CastProtocol.HEADER_PROTOCOL}: ${CastProtocol.VERSION}\r\n" +
                "\r\n"
        output.write(handshake.toByteArray(Charsets.ISO_8859_1))
        output.flush()
        socket.soTimeout = 0
        val connection = WebSocketConnection(input, output, clientSide = false)
        val connections = eventConnections.computeIfAbsent(sessionId) { CopyOnWriteArraySet() }
        connections += connection
        listener.onEventConnectionOpened(sessionId)
        ignoreCastFailure {
            connection.sendText(CastJson.encodeEvent(CastEvent.SessionReady(sessionId, CastProtocol.VERSION)))
        }
        try {
            while (running) {
                val text = connection.readText() ?: break
                val envelope = runCatching { CastJson.decodeEnvelope(text) }.getOrNull()
                if (envelope == null || envelope.sessionId != sessionId) {
                    ignoreCastFailure {
                        connection.sendText(
                            CastJson.encodeEvent(CastEvent.Error("Invalid command envelope")),
                        )
                    }
                } else {
                    val result = runCatching { listener.onCommand(envelope) }
                    val ack =
                        CastEvent.CommandAck(
                            sessionId = sessionId,
                            sequence = envelope.sequence,
                            success = result.isSuccess,
                            error = result.exceptionOrNull()?.message,
                        )
                    ignoreCastFailure { connection.sendText(CastJson.encodeEvent(ack)) }
                }
            }
        } catch (_: IOException) {
        } finally {
            connections -= connection
            if (connections.isEmpty()) eventConnections.remove(sessionId, connections)
            ignoreCastFailure { connection.close() }
        }
    }

    private fun publishEvent(
        sessionId: String,
        event: CastEvent,
    ) {
        val connections = eventConnections[sessionId] ?: return
        val payload = CastJson.encodeEvent(event)
        connections.forEach { connection ->
            if (runCatching { connection.sendText(payload) }.isFailure) {
                connections -= connection
            }
        }
    }

    private fun readRequest(input: InputStream): HttpRequest? {
        val headerText = readHeaderBlock(input) ?: return null
        val lines = headerText.split("\r\n")
        val requestLine = lines.firstOrNull()?.split(' ') ?: return null
        if (requestLine.size < 3) return null
        val headers = linkedMapOf<String, String>()
        for (index in 1 until lines.size) {
            val line = lines[index]
            if (line.isEmpty()) continue
            val colon = line.indexOf(':')
            if (colon <= 0) continue
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            headers[name] = value
        }
        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
        if (contentLength < 0 || contentLength > MAX_BODY_BYTES) return null
        val body = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)
        return HttpRequest(
            method = requestLine[0],
            target = requestLine[1],
            version = requestLine[2],
            headers = headers,
            body = body,
        )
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

    private fun readExact(
        input: InputStream,
        count: Int,
    ): ByteArray {
        val result = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(result, offset, count - offset)
            if (read < 0) throw EOFException("Unexpected end of stream")
            offset += read
        }
        return result
    }

    private fun writeJson(
        output: OutputStream,
        status: Int,
        json: String,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val body = json.toByteArray(Charsets.UTF_8)
        val headers = linkedMapOf<String, String>()
        headers["Content-Type"] = "application/json"
        headers["Content-Length"] = body.size.toString()
        headers["Connection"] = "close"
        headers["${CastProtocol.HEADER_PROTOCOL}"] = CastProtocol.VERSION.toString()
        headers.putAll(extraHeaders)
        val head =
            "HTTP/1.1 $status ${statusReason(status)}\r\n" +
                headers.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } +
                "\r\n"
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        if (status != 204 && body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun parseSessionRoute(path: String): SessionRoute? {
        val prefix = "${CastProtocol.SESSIONS_PATH}/"
        if (!path.startsWith(prefix)) return null
        val parts = path.removePrefix(prefix).split('/')
        return when (parts.size) {
            1 -> if (parts[0].isNotBlank()) SessionRoute(parts[0], null) else null
            2 ->
                if (parts[0].isNotBlank() && (parts[1] == "commands" || parts[1] == "events")) {
                    SessionRoute(parts[0], parts[1])
                } else {
                    null
                }
            else -> null
        }
    }

    private fun SessionRecord.toSnapshot(): CastSessionSnapshot =
        CastSessionSnapshot(
            sessionId = request.sessionId,
            media = request.media,
            handoffMode = request.handoffMode,
            queue = request.queue,
            playback = playback,
            startPositionMs = request.startPositionMs,
            autoplay = request.autoplay,
            createdAtMillis = createdAtMillis,
        )

    private fun hostForUrls(): String =
        advertisedHost?.takeIf { it.isNotBlank() }
            ?: if (bindAddress == "0.0.0.0" || bindAddress == "::") "127.0.0.1" else bindAddress

    private fun statusReason(status: Int): String =
        when (status) {
            200 -> "OK"
            201 -> "Created"
            204 -> "No Content"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            426 -> "Upgrade Required"
            500 -> "Internal Server Error"
            else -> "OK"
        }

    companion object {
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_BODY_BYTES = 1024 * 1024
    }
}
