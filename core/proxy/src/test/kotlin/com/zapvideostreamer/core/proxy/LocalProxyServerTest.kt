package com.zapvideostreamer.core.proxy

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

@Suppress("LongMethod", "StringShouldBeRawString", "ReturnCount")
class LocalProxyServerTest {
    private val masterPlaylist =
        """
        #EXTM3U
        #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",URI="subs/en.vtt"
        #EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=1280x720
        video/720p/index.m3u8
        """.trimIndent()
    private val mediaPlaylist =
        """
        #EXTM3U
        #EXT-X-KEY:METHOD=AES-128,URI="../keys/key.bin"
        #EXTINF:4.0,
        seg-1.ts
        #EXT-X-ENDLIST
        """.trimIndent()
    private val segmentBytes = "SEGMENT-DATA-0123456789".toByteArray()

    @Test
    fun servesRewrittenHlsPlaylistsAndRelaysSegmentsWithContext() {
        FakeUpstreamServer().use { upstream ->
            upstream.handler = { request ->
                when (request.path) {
                    "/hls/master.m3u8" ->
                        FakeResponse(
                            headers = mapOf("Content-Type" to "application/vnd.apple.mpegurl"),
                            body = masterPlaylist.toByteArray(),
                        )
                    "/hls/video/720p/index.m3u8" ->
                        FakeResponse(
                            headers = mapOf("Content-Type" to "application/vnd.apple.mpegurl"),
                            body = mediaPlaylist.toByteArray(),
                        )
                    "/hls/subs/en.vtt" ->
                        FakeResponse(
                            headers = mapOf("Content-Type" to "text/vtt"),
                            body = "WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi\n".toByteArray(),
                        )
                    "/hls/keys/key.bin" ->
                        FakeResponse(
                            headers = mapOf("Content-Type" to "application/octet-stream"),
                            body = byteArrayOf(1, 2, 3),
                        )
                    "/hls/video/720p/seg-1.ts" -> segmentResponse(request)
                    else -> FakeResponse(status = 404, body = "missing".toByteArray())
                }
            }
            val proxy =
                LocalProxyServer(
                    config =
                        ProxyServerConfig(
                            bindAddress = "127.0.0.1",
                            advertisedHost = "127.0.0.1",
                            token = "test-token",
                        ),
                ).start()
            try {
                val target =
                    ProxyUpstream(
                        url = "${upstream.baseUrl}/hls/master.m3u8",
                        headers = mapOf("X-Test" to "yes"),
                        cookies = "sid=abc",
                        userAgent = "TestUA/1.0",
                        referer = "https://page.example/watch",
                    )
                val manifest = proxy.registerHlsManifest(target)

                val masterResponse = request(manifest.url)
                assertThat(masterResponse.status).isEqualTo(200)
                assertThat(masterResponse.headers["content-type"]).contains("mpegurl")
                val masterBody = masterResponse.text
                assertThat(masterBody).contains("/s/test-token/r/")
                assertThat(masterBody).doesNotContain("video/720p/index.m3u8")
                val subtitleLine = masterBody.lines().first { it.contains("#EXT-X-MEDIA") }
                val subtitleUrl = Regex("""URI="([^"]+)"""").find(subtitleLine)!!.groupValues[1]
                val variantUrl =
                    masterBody.lines()[
                        masterBody.lines().indexOfFirst { it.contains("#EXT-X-STREAM-INF") } +
                            1,
                    ]

                val subtitleResponse = request(subtitleUrl)
                assertThat(subtitleResponse.status).isEqualTo(200)
                assertThat(subtitleResponse.text).startsWith("WEBVTT")

                val mediaResponse = request(variantUrl)
                assertThat(mediaResponse.status).isEqualTo(200)
                val mediaBody = mediaResponse.text
                assertThat(mediaBody).contains("#EXT-X-KEY")
                assertThat(mediaBody).contains("/s/test-token/r/")
                val segmentUrl = mediaBody.lines()[mediaBody.lines().indexOfFirst { it.startsWith("#EXTINF") } + 1]

                val segmentResponse = request(segmentUrl)
                assertThat(segmentResponse.status).isEqualTo(200)
                assertThat(segmentResponse.body).isEqualTo(segmentBytes)
                assertThat(segmentResponse.headers["access-control-allow-origin"]).isEqualTo("*")

                val rangeResponse = request(segmentUrl, headers = mapOf("Range" to "bytes=0-3"))
                assertThat(rangeResponse.status).isEqualTo(206)
                assertThat(rangeResponse.headers["content-range"]).isEqualTo("bytes 0-3/${segmentBytes.size}")
                assertThat(rangeResponse.body).isEqualTo("SEGM".toByteArray())

                val metrics = proxy.metrics()
                assertThat(metrics.requestsServed).isAtLeast(4L)
                assertThat(metrics.bytesRelayed).isAtLeast(segmentBytes.size.toLong())
                assertThat(metrics.activeConnections).isEqualTo(0)
                assertThat(metrics.failedRequests).isEqualTo(0L)

                val relayed = upstream.requests.filter { it.path.startsWith("/hls/") }
                assertThat(relayed).isNotEmpty()
                relayed.forEach { captured ->
                    assertThat(captured.headers["x-test"]).isEqualTo("yes")
                    assertThat(captured.headers["cookie"]).isEqualTo("sid=abc")
                    assertThat(captured.headers["user-agent"]).isEqualTo("TestUA/1.0")
                    assertThat(captured.headers["referer"]).isEqualTo("https://page.example/watch")
                }
                assertThat(
                    relayed.first {
                        it.path == "/hls/video/720p/seg-1.ts" && it.headers["range"] != null
                    }.headers["range"],
                )
                    .isEqualTo("bytes=0-3")
            } finally {
                proxy.close()
            }
        }
    }

    @Test
    fun rewritesDashBaseUrlAndRelaysTemplatedSegmentsThroughPrefixRoute() {
        FakeUpstreamServer().use { upstream ->
            upstream.handler = { request ->
                when (request.path) {
                    "/dash/manifest.mpd" ->
                        FakeResponse(
                            headers = mapOf("Content-Type" to "application/dash+xml"),
                            body =
                                """
                                <MPD type="static" mediaPresentationDuration="PT10S">
                                  <Period>
                                    <AdaptationSet mimeType="video/mp4">
                                      <Representation id="v1" bandwidth="1000">
                                        <SegmentTemplate media="seg-${'$'}Number${'$'}.m4s" initialization="init.mp4"/>
                                      </Representation>
                                    </AdaptationSet>
                                  </Period>
                                </MPD>
                                """.trimIndent().toByteArray(),
                        )
                    "/dash/seg-1.m4s" -> FakeResponse(body = "dash-segment".toByteArray())
                    else -> FakeResponse(status = 404, body = byteArrayOf())
                }
            }
            val proxy =
                LocalProxyServer(
                    config =
                        ProxyServerConfig(
                            bindAddress = "127.0.0.1",
                            advertisedHost = "127.0.0.1",
                            token = "dash-token",
                        ),
                ).start()
            try {
                val manifest =
                    proxy.registerDashManifest(
                        ProxyUpstream(
                            url = "${upstream.baseUrl}/dash/manifest.mpd",
                            headers = mapOf("X-Token" to "dash"),
                            cookies = "session=xyz",
                        ),
                    )
                val manifestResponse = request(manifest.url)
                assertThat(manifestResponse.status).isEqualTo(200)
                assertThat(manifestResponse.text).contains("<BaseURL>http://127.0.0.1:")
                val baseUrl = Regex("<BaseURL>([^<]+)</BaseURL>").find(manifestResponse.text)!!.groupValues[1]
                assertThat(baseUrl).contains("/s/dash-token/b/")

                val segmentResponse = request(baseUrl + "seg-1.m4s")
                assertThat(segmentResponse.status).isEqualTo(200)
                assertThat(segmentResponse.text).isEqualTo("dash-segment")
                val captured = upstream.requests.first { it.path == "/dash/seg-1.m4s" }
                assertThat(captured.headers["x-token"]).isEqualTo("dash")
                assertThat(captured.headers["cookie"]).isEqualTo("session=xyz")

                val traversal = request(baseUrl + "%2e%2e/secret")
                assertThat(traversal.status).isEqualTo(403)
            } finally {
                proxy.close()
            }
        }
    }

    @Test
    fun enforcesTokenMethodsAndCorsPreflight() {
        val proxy =
            LocalProxyServer(
                config =
                    ProxyServerConfig(
                        bindAddress = "127.0.0.1",
                        advertisedHost = "127.0.0.1",
                        token = "secret-token",
                    ),
            ).start()
        try {
            val base = proxy.baseUrl
            assertThat(request("$base/s/wrong-token/r/abc").status).isEqualTo(403)
            assertThat(request("$base/s/secret-token/r/missing").status).isEqualTo(404)
            assertThat(request("$base/s/secret-token/r/missing", method = "POST").status).isEqualTo(405)
            val options = request("$base/s/secret-token/r/missing", method = "OPTIONS")
            assertThat(options.status).isEqualTo(204)
            assertThat(options.headers["access-control-allow-origin"]).isEqualTo("*")
            val badOptions = request("$base/s/wrong/r/missing", method = "OPTIONS")
            assertThat(badOptions.status).isEqualTo(403)
        } finally {
            proxy.close()
        }
    }

    @Test
    fun generatesUnguessableTokens() {
        val first = ProxyToken.generate()
        val second = ProxyToken.generate()
        assertThat(first).hasLength(64)
        assertThat(first).isNotEqualTo(second)
        assertThat(ProxyToken.constantTimeEquals(first, first)).isTrue()
        assertThat(ProxyToken.constantTimeEquals(first, second)).isFalse()
    }

    private fun segmentResponse(request: CapturedRequest): FakeResponse {
        val range = request.headers["range"]
        return if (range != null) {
            FakeResponse(
                status = 206,
                headers =
                    mapOf(
                        "Content-Type" to "video/mp2t",
                        "Content-Range" to "bytes 0-3/${segmentBytes.size}",
                        "Accept-Ranges" to "bytes",
                    ),
                body = segmentBytes.copyOfRange(0, 4),
            )
        } else {
            FakeResponse(
                headers = mapOf("Content-Type" to "video/mp2t", "Accept-Ranges" to "bytes"),
                body = segmentBytes,
            )
        }
    }

    private fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
    ): ProxyResponse {
        val connection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = method
                instanceFollowRedirects = false
                connectTimeout = 5_000
                readTimeout = 5_000
                headers.forEach { (key, value) -> setRequestProperty(key, value) }
            }
        val status = connection.responseCode
        val body =
            (if (status >= 400) connection.errorStream else connection.inputStream)
                ?.use { it.readBytes() }
                ?: ByteArray(0)
        val responseHeaders = linkedMapOf<String, String>()
        connection.headerFields.forEach { (name, values) ->
            if (!name.isNullOrBlank() && !values.isNullOrEmpty()) {
                responseHeaders[name.lowercase()] = values.joinToString(", ")
            }
        }
        connection.disconnect()
        return ProxyResponse(status, responseHeaders, body)
    }

    private data class ProxyResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: ByteArray,
    ) {
        val text: String
            get() = String(body, Charsets.UTF_8)
    }

    private data class CapturedRequest(
        val method: String,
        val target: String,
        val headers: Map<String, String>,
    ) {
        val path: String
            get() = target.substringBefore('?')
    }

    private data class FakeResponse(
        val status: Int = 200,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray = ByteArray(0),
    )

    private class FakeUpstreamServer : AutoCloseable {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val executor = Executors.newFixedThreadPool(8)
        private val acceptThread =
            thread(isDaemon = true, name = "fake-upstream-accept") {
                while (true) {
                    val client = runCatching { socket.accept() }.getOrNull() ?: break
                    runCatching { executor.execute { handleClient(client) } }.getOrNull()
                }
            }
        val baseUrl: String = "http://127.0.0.1:${socket.localPort}"
        val requests = CopyOnWriteArrayList<CapturedRequest>()
        var handler: (CapturedRequest) -> FakeResponse = { FakeResponse() }

        private fun handleClient(client: Socket) {
            client.use { connection ->
                val input = BufferedInputStream(connection.getInputStream())
                val output = connection.getOutputStream()
                val headerText = readHeaderBlock(input) ?: return
                val lines = headerText.split("\r\n")
                val requestLine = lines.first().split(' ')
                if (requestLine.size < 2) return
                val headers = linkedMapOf<String, String>()
                lines.drop(1).forEach { line ->
                    val colon = line.indexOf(':')
                    if (colon >
                        0
                    ) {
                        headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                    }
                }
                val request = CapturedRequest(requestLine[0], requestLine[1], headers)
                requests += request
                val response = runCatching { handler(request) }.getOrElse { FakeResponse(500, body = ByteArray(0)) }
                val responseHeaders = linkedMapOf<String, String>()
                responseHeaders.putAll(response.headers)
                responseHeaders["Content-Length"] = response.body.size.toString()
                responseHeaders["Connection"] = "close"
                val head =
                    "HTTP/1.1 ${response.status} OK\r\n" +
                        responseHeaders.entries.joinToString("") { "${it.key}: ${it.value}\r\n" } +
                        "\r\n"
                output.write(head.toByteArray(Charsets.ISO_8859_1))
                if (!request.method.equals("HEAD", ignoreCase = true)) output.write(response.body)
                output.flush()
            }
        }

        private fun readHeaderBlock(input: InputStream): String? {
            val output = ByteArrayOutputStream()
            var matched = 0
            val terminator = byteArrayOf(13, 10, 13, 10)
            while (output.size() < 16 * 1024) {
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

        override fun close() {
            runCatching { socket.close() }.getOrNull()
            executor.shutdownNow()
            acceptThread.interrupt()
        }
    }
}
