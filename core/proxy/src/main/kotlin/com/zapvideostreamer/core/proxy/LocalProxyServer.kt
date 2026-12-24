package com.zapvideostreamer.core.proxy

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.URLDecoder
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@Suppress(
    "TooManyFunctions",
    "ReturnCount",
    "ComplexCondition",
    "LongMethod",
    "LargeClass",
    "NestedBlockDepth",
    "LoopWithTooManyJumpStatements",
)
class LocalProxyServer(
    private val config: ProxyServerConfig = ProxyServerConfig(),
    private val upstreamFetcher: UpstreamFetcher =
        HttpUrlConnectionUpstreamFetcher(
            connectTimeoutMillis = config.connectTimeoutMillis,
            readTimeoutMillis = config.readTimeoutMillis,
        ),
) : AutoCloseable {
    private enum class RouteKind {
        FILE,
        HLS_PLAYLIST,
        DASH_MANIFEST,
        PREFIX,
    }

    private data class Route(
        val kind: RouteKind,
        val target: ProxyUpstream,
        val baseUrl: String? = null,
    )

    private data class HttpRequest(
        val method: String,
        val target: String,
        val version: String,
        val headers: Map<String, String>,
    ) {
        val path: String
            get() = target.substringBefore('?')

        val query: String?
            get() = if (target.contains('?')) target.substringAfter('?') else null
    }

    private val lock = Any()
    private val activeConnections = AtomicInteger()
    private val requestsServed = AtomicLong()
    private val bytesRelayed = AtomicLong()
    private val failedRequests = AtomicLong()
    private val routes = LinkedHashMap<String, Route>()
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private var executor: ExecutorService? = null

    @Volatile
    private var running = false

    val token: String
        get() = config.token

    val port: Int
        get() = serverSocket?.localPort ?: 0

    val baseUrl: String
        get() {
            val socket = serverSocket ?: error("Proxy server is not running")
            return "http://${config.hostForUrls}:${socket.localPort}"
        }

    fun start(): LocalProxyServer {
        synchronized(lock) {
            if (running) return this
            val socket = ServerSocket()
            socket.reuseAddress = true
            socket.bind(InetSocketAddress(config.bindAddress, config.port), 50)
            serverSocket = socket
            running = true
            executor =
                Executors.newFixedThreadPool(config.maxConnections) { runnable ->
                    Thread(runnable, "wvc-proxy-worker").apply { isDaemon = true }
                }
            acceptThread =
                Thread({ acceptLoop(socket) }, "wvc-proxy-accept").apply {
                    isDaemon = true
                    start()
                }
            return this
        }
    }

    fun metrics(): ProxyMetrics =
        ProxyMetrics(
            requestsServed = requestsServed.get(),
            bytesRelayed = bytesRelayed.get(),
            activeConnections = activeConnections.get(),
            failedRequests = failedRequests.get(),
        )

    fun registerFile(target: ProxyUpstream): ProxyResource = register(target, ProxyResourceKind.FILE)

    fun registerHlsManifest(target: ProxyUpstream): ProxyResource = register(target, ProxyResourceKind.HLS_MANIFEST)

    fun registerDashManifest(target: ProxyUpstream): ProxyResource = register(target, ProxyResourceKind.DASH_MANIFEST)

    fun register(
        target: ProxyUpstream,
        kind: ProxyResourceKind,
    ): ProxyResource {
        check(running) { "Proxy server is not running" }
        val id = UUID.randomUUID().toString().replace("-", "")
        val routeKind =
            when (kind) {
                ProxyResourceKind.FILE -> RouteKind.FILE
                ProxyResourceKind.HLS_MANIFEST -> RouteKind.HLS_PLAYLIST
                ProxyResourceKind.DASH_MANIFEST -> RouteKind.DASH_MANIFEST
            }
        synchronized(lock) {
            routes[id] = Route(routeKind, target)
            trimRoutes()
        }
        val suffix =
            when (kind) {
                ProxyResourceKind.HLS_MANIFEST -> "/index.m3u8"
                ProxyResourceKind.DASH_MANIFEST -> "/manifest.mpd"
                ProxyResourceKind.FILE -> ""
            }
        return ProxyResource(url = "$baseUrl/s/$token/r/$id$suffix", routeId = id)
    }

    private fun registerPrefix(
        target: ProxyUpstream,
        originalBaseUrl: String,
    ): ProxyResource {
        check(running) { "Proxy server is not running" }
        val id = UUID.randomUUID().toString().replace("-", "")
        synchronized(lock) {
            routes[id] = Route(RouteKind.PREFIX, target, ensureTrailingSlash(originalBaseUrl))
            trimRoutes()
        }
        return ProxyResource(url = "$baseUrl/s/$token/b/$id/", routeId = id)
    }

    private fun trimRoutes() {
        while (routes.size > config.maxRoutes) {
            val oldest = routes.keys.firstOrNull() ?: break
            routes.remove(oldest)
        }
    }

    override fun close() {
        synchronized(lock) {
            if (!running) return
            running = false
            ignoreErrors { serverSocket?.close() }
            serverSocket = null
            executor?.shutdownNow()
            executor = null
            routes.clear()
            acceptThread?.interrupt()
            acceptThread = null
        }
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running) {
            val client =
                runCatching { socket.accept() }.getOrNull() ?: break
            val worker = executor
            if (worker == null) {
                ignoreErrors { client.close() }
                break
            }
            try {
                worker.execute { handleConnection(client) }
            } catch (_: RejectedExecutionException) {
                ignoreErrors { client.close() }
            }
        }
    }

    private fun handleConnection(client: java.net.Socket) {
        activeConnections.incrementAndGet()
        try {
            client.use { socket ->
                socket.soTimeout = 15_000
                val input = BufferedInputStream(socket.getInputStream())
                val output = socket.getOutputStream()
                val request = readRequest(input)
                if (request == null) {
                    sendError(output, 400, "Bad Request", http11 = true)
                    return
                }
                requestsServed.incrementAndGet()
                val http11 = request.version.equals("HTTP/1.1", ignoreCase = true)
                try {
                    handleRequest(request, output, http11)
                } catch (_: IOException) {
                    ignoreErrors { sendError(output, 502, "Bad Gateway", http11) }
                }
            }
        } finally {
            activeConnections.decrementAndGet()
        }
    }

    private fun handleRequest(
        request: HttpRequest,
        output: OutputStream,
        http11: Boolean,
    ) {
        val method = request.method.uppercase()
        if (method == "OPTIONS") {
            if (!hasValidToken(request.path)) {
                sendError(output, 403, "Forbidden", http11)
                return
            }
            sendOptions(output)
            return
        }
        if (method != "GET" && method != "HEAD") {
            sendError(output, 405, "Method Not Allowed", http11)
            return
        }
        val remainder = authorizedRemainder(request.path)
        if (remainder == null) {
            sendError(output, 403, "Forbidden", http11)
            return
        }
        when {
            remainder.startsWith(
                "r/",
            ) -> handleRouteRequest(remainder.removePrefix("r/").substringBefore('/'), request, output, http11)
            remainder.startsWith("b/") -> handlePrefixRequest(remainder.removePrefix("b/"), request, output, http11)
            else -> sendError(output, 404, "Not Found", http11)
        }
    }

    private fun hasValidToken(path: String): Boolean = authorizedRemainder(path) != null

    private fun authorizedRemainder(path: String): String? {
        if (!path.startsWith("/s/")) return null
        val rest = path.removePrefix("/s/")
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val suppliedToken = rest.substring(0, slash)
        if (!ProxyToken.constantTimeEquals(config.token, suppliedToken)) return null
        return rest.substring(slash + 1)
    }

    private fun handleRouteRequest(
        routeId: String,
        request: HttpRequest,
        output: OutputStream,
        http11: Boolean,
    ) {
        val route = synchronized(lock) { routes[routeId] }
        if (route == null || route.kind == RouteKind.PREFIX) {
            sendError(output, 404, "Not Found", http11)
            return
        }
        when (route.kind) {
            RouteKind.FILE -> relayFile(route.target, route.target.url, request, output, http11)
            RouteKind.HLS_PLAYLIST -> handleHlsManifest(route.target, request, output, http11)
            RouteKind.DASH_MANIFEST -> handleDashManifest(route.target, request, output, http11)
            RouteKind.PREFIX -> sendError(output, 404, "Not Found", http11)
        }
    }

    private fun handlePrefixRequest(
        remainder: String,
        request: HttpRequest,
        output: OutputStream,
        http11: Boolean,
    ) {
        val slash = remainder.indexOf('/')
        if (slash <= 0) {
            sendError(output, 404, "Not Found", http11)
            return
        }
        val routeId = remainder.substring(0, slash)
        val relativePath = remainder.substring(slash + 1)
        val route = synchronized(lock) { routes[routeId] }
        if (route == null || route.kind != RouteKind.PREFIX) {
            sendError(output, 404, "Not Found", http11)
            return
        }
        val resolved = resolveUnderBase(route.baseUrl ?: "", relativePath)
        if (resolved == null) {
            sendError(output, 403, "Forbidden", http11)
            return
        }
        val withQuery = if (request.query != null) "$resolved?${request.query}" else resolved
        relayFile(route.target, withQuery, request, output, http11)
    }

    private fun resolveUnderBase(
        baseUrl: String,
        relativePath: String,
    ): String? {
        if (relativePath.isBlank()) return null
        val decoded = runCatching { URLDecoder.decode(relativePath, "UTF-8") }.getOrDefault(relativePath)
        if (decoded.split('/').any { it == ".." }) return null
        val base = runCatching { URI(ensureTrailingSlash(baseUrl)) }.getOrNull() ?: return null
        val resolved = runCatching { base.resolve(relativePath) }.getOrNull() ?: return null
        if (resolved.scheme != base.scheme || resolved.host != base.host || resolved.port != base.port) return null
        val basePath = ensureTrailingSlash(base.path.orEmpty())
        val resolvedPath = resolved.path.orEmpty()
        if (!resolvedPath.startsWith(basePath)) return null
        return resolved.toString()
    }

    private fun relayFile(
        target: ProxyUpstream,
        url: String,
        request: HttpRequest,
        output: OutputStream,
        http11: Boolean,
    ) {
        val headers = upstreamHeaders(target)
        request.headers["if-range"]?.takeIf { it.isNotBlank() }?.let { headers["If-Range"] = it }
        val upstreamRequest =
            UpstreamRequest(
                url = url,
                method = request.method,
                headers = headers,
                range = request.headers["range"],
            )
        val response =
            runCatching { upstreamFetcher.fetch(upstreamRequest) }.getOrNull()
        if (response == null) {
            sendError(output, 502, "Bad Gateway", http11)
            return
        }
        response.use { relayResponse(output, request.method, it, http11) }
    }

    private fun handleHlsManifest(
        target: ProxyUpstream,
        request: HttpRequest,
        output: OutputStream,
        http11: Boolean,
    ) {
        val response =
            runCatching {
                upstreamFetcher.fetch(UpstreamRequest(target.url, "GET", upstreamHeaders(target)))
            }.getOrNull()
        if (response == null) {
            sendError(output, 502, "Bad Gateway", http11)
            return
        }
        response.use {
            if (it.statusCode !in 200..299) {
                relayResponse(output, request.method, it, http11)
                return
            }
            val bodyText =
                runCatching { readLimited(it.body, config.maxManifestBytes) }.getOrNull()
            if (bodyText == null) {
                sendError(output, 502, "Bad Gateway", http11)
                return
            }
            val upstreamContentType = headerIgnoreCase(it.headers, "Content-Type")
            if (bodyText.trimStart('\uFEFF', ' ', '\n', '\r').startsWith("#EXTM3U")) {
                val manifestBaseUrl = it.finalUrl.ifBlank { target.url }
                val rewritten =
                    HlsManifestRewriter.rewrite(manifestBaseUrl, bodyText) { kind, absoluteUrl ->
                        val childKind =
                            when (kind) {
                                HlsUriKind.VARIANT, HlsUriKind.RENDITION -> ProxyResourceKind.HLS_MANIFEST
                                HlsUriKind.SEGMENT, HlsUriKind.KEY, HlsUriKind.MAP -> ProxyResourceKind.FILE
                            }
                        register(target.copy(url = absoluteUrl), childKind).url
                    }
                sendBytes(
                    output = output,
                    method = request.method,
                    status = 200,
                    contentType = "application/vnd.apple.mpegurl",
                    body = rewritten.toByteArray(Charsets.UTF_8),
                    extraHeaders = mapOf("Cache-Control" to "no-cache"),
                )
            } else {
                sendBytes(
                    output = output,
                    method = request.method,
                    status = 200,
                    contentType = upstreamContentType ?: "application/octet-stream",
                    body = bodyText.toByteArray(Charsets.UTF_8),
                )
            }
        }
    }

    private fun handleDashManifest(
        target: ProxyUpstream,
        request: HttpRequest,
        output: OutputStream,
        http11: Boolean,
    ) {
        val response =
            runCatching {
                upstreamFetcher.fetch(UpstreamRequest(target.url, "GET", upstreamHeaders(target)))
            }.getOrNull()
        if (response == null) {
            sendError(output, 502, "Bad Gateway", http11)
            return
        }
        response.use {
            if (it.statusCode !in 200..299) {
                relayResponse(output, request.method, it, http11)
                return
            }
            val bodyText =
                runCatching { readLimited(it.body, config.maxManifestBytes) }.getOrNull()
            if (bodyText == null) {
                sendError(output, 502, "Bad Gateway", http11)
                return
            }
            val manifestBaseUrl = it.finalUrl.ifBlank { target.url }
            val rewritten =
                DashManifestRewriter.rewrite(manifestBaseUrl, bodyText) { originalBaseUrl ->
                    registerPrefix(target.copy(url = originalBaseUrl), originalBaseUrl).url
                }
            sendBytes(
                output = output,
                method = request.method,
                status = 200,
                contentType = "application/dash+xml",
                body = rewritten.toByteArray(Charsets.UTF_8),
                extraHeaders = mapOf("Cache-Control" to "no-cache"),
            )
        }
    }

    private fun relayResponse(
        output: OutputStream,
        method: String,
        response: UpstreamResponse,
        http11: Boolean,
    ) {
        val headers =
            response.headers.filterKeys {
                !isHopByHop(it) &&
                    !it.equals("Content-Length", true) &&
                    !it.equals("Set-Cookie", true)
            }
        val contentLength = response.contentLength
        val body = response.body
        val noBody = method.equals("HEAD", ignoreCase = true) || body == null
        val chunked = !noBody && contentLength == null && http11
        writeHead(
            output = output,
            status = response.statusCode,
            headers = headers,
            contentLength = if (chunked) null else contentLength,
            chunked = chunked,
        )
        if (method.equals("HEAD", ignoreCase = true) || body == null) {
            output.flush()
            return
        }
        if (chunked) writeChunked(body, output) else copyStream(body, output)
        output.flush()
    }

    private fun sendBytes(
        output: OutputStream,
        method: String,
        status: Int,
        contentType: String,
        body: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val headers = linkedMapOf("Content-Type" to contentType)
        headers.putAll(extraHeaders)
        writeHead(output, status, headers, contentLength = body.size.toLong(), chunked = false)
        if (!method.equals("HEAD", ignoreCase = true)) {
            output.write(body)
            bytesRelayed.addAndGet(body.size.toLong())
        }
        output.flush()
    }

    private fun sendError(
        output: OutputStream,
        status: Int,
        message: String,
        http11: Boolean,
    ) {
        if (status >= 400) failedRequests.incrementAndGet()
        val body = """{"error":"$message"}""".toByteArray(Charsets.UTF_8)
        writeHead(
            output = output,
            status = status,
            headers = mapOf("Content-Type" to "application/json"),
            contentLength = body.size.toLong(),
            chunked = false,
        )
        output.write(body)
        output.flush()
    }

    private fun sendOptions(output: OutputStream) {
        writeHead(
            output = output,
            status = 204,
            headers = mapOf("Access-Control-Max-Age" to "600"),
            contentLength = null,
            chunked = false,
        )
        output.flush()
    }

    private fun writeHead(
        output: OutputStream,
        status: Int,
        headers: Map<String, String>,
        contentLength: Long?,
        chunked: Boolean,
    ) {
        val builder = StringBuilder("HTTP/1.1 $status ${statusReason(status)}\r\n")
        headers.forEach { (name, value) ->
            if (isHopByHop(name)) return@forEach
            if (name.equals("Content-Length", true) || name.equals("Transfer-Encoding", true)) return@forEach
            builder.append(name).append(": ").append(value).append("\r\n")
        }
        if (contentLength != null && contentLength >= 0L) {
            builder.append("Content-Length: ").append(contentLength).append("\r\n")
        }
        if (chunked) builder.append("Transfer-Encoding: chunked\r\n")
        builder.append("Connection: close\r\n")
        CORS_HEADERS.forEach { (name, value) -> builder.append(name).append(": ").append(value).append("\r\n") }
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.ISO_8859_1))
    }

    private fun readRequest(input: InputStream): HttpRequest? {
        val headerBytes = readHeaderBlock(input) ?: return null
        val text = headerBytes.toString(Charsets.ISO_8859_1)
        val lines = text.split("\r\n")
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
            headers[name] = headers[name]?.let { "$it, $value" } ?: value
        }
        return HttpRequest(
            method = requestLine[0],
            target = requestLine[1],
            version = requestLine[2],
            headers = headers,
        )
    }

    private fun readHeaderBlock(input: InputStream): ByteArray? {
        val output = ByteArrayOutputStream()
        var matched = 0
        val terminator = byteArrayOf(13, 10, 13, 10)
        while (output.size() < config.maxHeaderBytes) {
            val byte = input.read()
            if (byte < 0) return null
            output.write(byte)
            if (byte.toByte() == terminator[matched]) {
                matched++
                if (matched == terminator.size) return output.toByteArray()
            } else {
                matched = if (byte.toByte() == terminator[0]) 1 else 0
            }
        }
        return null
    }

    private fun upstreamHeaders(target: ProxyUpstream): MutableMap<String, String> {
        val headers = linkedMapOf<String, String>()
        headers.putAll(target.headers)
        target.cookies?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
        target.userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        target.referer?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
        return headers
    }

    private fun readLimited(
        body: InputStream?,
        maxBytes: Int,
    ): String {
        if (body == null) throw IOException("Empty body")
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            val count = body.read(buffer)
            if (count < 0) break
            if (output.size() + count > maxBytes) throw IOException("Body exceeds limit")
            output.write(buffer, 0, count)
        }
        return output.toString(Charsets.UTF_8.name())
    }

    private fun copyStream(
        input: InputStream,
        output: OutputStream,
    ) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
            bytesRelayed.addAndGet(count.toLong())
        }
    }

    private fun writeChunked(
        input: InputStream,
        output: OutputStream,
    ) {
        val buffer = ByteArray(32 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            output.write((count.toString(16) + "\r\n").toByteArray(Charsets.ISO_8859_1))
            output.write(buffer, 0, count)
            bytesRelayed.addAndGet(count.toLong())
            output.write("\r\n".toByteArray(Charsets.ISO_8859_1))
        }
        output.write("0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
    }

    private fun headerIgnoreCase(
        headers: Map<String, String>,
        name: String,
    ): String? = headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    private fun isHopByHop(name: String): Boolean =
        name.equals("Connection", ignoreCase = true) ||
            name.equals("Keep-Alive", ignoreCase = true) ||
            name.equals("Proxy-Authenticate", ignoreCase = true) ||
            name.equals("Proxy-Authorization", ignoreCase = true) ||
            name.equals("TE", ignoreCase = true) ||
            name.equals("Trailer", ignoreCase = true) ||
            name.equals("Transfer-Encoding", ignoreCase = true) ||
            name.equals("Upgrade", ignoreCase = true)

    private fun ensureTrailingSlash(value: String): String = if (value.endsWith('/')) value else "$value/"

    private fun ignoreErrors(block: () -> Unit) {
        val result = runCatching(block)
        if (result.isFailure) return
    }

    private fun statusReason(status: Int): String =
        when (status) {
            200 -> "OK"
            204 -> "No Content"
            206 -> "Partial Content"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            416 -> "Range Not Satisfiable"
            500 -> "Internal Server Error"
            502 -> "Bad Gateway"
            else -> "OK"
        }

    companion object {
        private val CORS_HEADERS =
            mapOf(
                "Access-Control-Allow-Origin" to "*",
                "Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
                "Access-Control-Allow-Headers" to "Range, If-Range",
                "Access-Control-Expose-Headers" to "Content-Length, Content-Range, Accept-Ranges, Content-Type",
            )
    }
}
