package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.playlist.MediaOrigin
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import org.junit.Test

class HandoffPlannerTest {
    private fun stream(
        url: String = "https://cdn.example/live/master.m3u8",
        headers: Map<String, String> = emptyMap(),
        cookies: String? = null,
        userAgent: String? = null,
        referer: String? = null,
    ) = MediaStream(
        id = "media-1",
        url = url,
        pageUrl = "https://page.example/watch",
        type = MediaStreamType.HLS,
        origin = MediaOrigin.NETWORK,
        headers = headers,
        cookies = cookies,
        userAgent = userAgent,
        referer = referer,
    )

    @Test
    fun directHandoffForPublicUrlsWithSafeHeaders() {
        val decision =
            HandoffPlanner.plan(
                stream(
                    headers = mapOf("Accept" to "*/*", "Accept-Language" to "en"),
                    userAgent = "Mozilla/5.0",
                    referer = "https://page.example/",
                ),
            )
        assertThat(decision).isInstanceOf(HandoffDecision.Direct::class.java)
        val direct = decision as HandoffDecision.Direct
        assertThat(direct.url).isEqualTo("https://cdn.example/live/master.m3u8")
        assertThat(direct.headers)
            .containsExactly(
                "Accept",
                "*/*",
                "Accept-Language",
                "en",
                "User-Agent",
                "Mozilla/5.0",
                "Referer",
                "https://page.example/",
            )
    }

    @Test
    fun browserNoiseHeadersDoNotForceProxy() {
        val decision =
            HandoffPlanner.plan(
                stream(
                    headers =
                        mapOf(
                            "Accept" to "*/*",
                            "Upgrade-Insecure-Requests" to "1",
                            "Accept-Encoding" to "gzip, deflate",
                            "Sec-Fetch-Mode" to "navigate",
                            "Sec-Fetch-Dest" to "document",
                            "Range" to "bytes=0-",
                        ),
                    userAgent = "Mozilla/5.0",
                ),
            )
        assertThat(decision).isInstanceOf(HandoffDecision.Direct::class.java)
        val direct = decision as HandoffDecision.Direct
        assertThat(direct.headers).containsExactly("Accept", "*/*", "User-Agent", "Mozilla/5.0")
    }

    @Test
    fun proxyRequiredForCookiesAndSensitiveHeaders() {
        assertThat(HandoffPlanner.plan(stream(cookies = "sid=abc")))
            .isEqualTo(HandoffDecision.Proxy(ProxyReason.COOKIES_REQUIRED))
        assertThat(HandoffPlanner.plan(stream(headers = mapOf("Authorization" to "Bearer x"))))
            .isEqualTo(HandoffDecision.Proxy(ProxyReason.SENSITIVE_HEADERS))
        assertThat(HandoffPlanner.plan(stream(headers = mapOf("X-Custom" to "1"))))
            .isEqualTo(HandoffDecision.Proxy(ProxyReason.SENSITIVE_HEADERS))
    }

    @Test
    fun directCredentialsAllowCookiesAndSensitiveHeadersForNativeReceiver() {
        val decision =
            HandoffPlanner.plan(
                stream(
                    headers =
                        mapOf(
                            "Authorization" to "Bearer x",
                            "Cookie" to "sid=abc",
                            "Origin" to "https://page.example",
                        ),
                    cookies = "sid=abc",
                    userAgent = "Mozilla/5.0",
                    referer = "https://page.example/",
                ),
                HandoffOptions(allowDirectCredentials = true),
            )
        assertThat(decision).isInstanceOf(HandoffDecision.Direct::class.java)
        val direct = decision as HandoffDecision.Direct
        assertThat(direct.headers).containsEntry("Cookie", "sid=abc")
        assertThat(direct.headers).containsEntry("Authorization", "Bearer x")
        assertThat(direct.headers).containsEntry("Origin", "https://page.example")
        assertThat(direct.headers).containsEntry("Referer", "https://page.example/")
    }

    @Test
    fun proxyUpstreamSanitizesBrowserOnlyHeaders() {
        val upstream =
            HandoffPlanner.proxyUpstream(
                stream(
                    headers =
                        mapOf(
                            "Origin" to "https://page.example",
                            "X-Custom" to "1",
                            "Range" to "bytes=0-",
                            "Accept-Encoding" to "gzip",
                            "Sec-Fetch-Mode" to "cors",
                            "Cookie" to "sid=abc",
                        ),
                    cookies = "sid=abc",
                    userAgent = "Mozilla/5.0",
                    referer = "https://page.example/",
                ),
            )
        assertThat(upstream.headers).containsEntry("Origin", "https://page.example")
        assertThat(upstream.headers).containsEntry("X-Custom", "1")
        assertThat(upstream.headers).doesNotContainKey("Range")
        assertThat(upstream.headers).doesNotContainKey("Accept-Encoding")
        assertThat(upstream.headers).doesNotContainKey("Sec-Fetch-Mode")
        assertThat(upstream.headers).doesNotContainKey("Cookie")
        assertThat(upstream.cookies).isEqualTo("sid=abc")
        assertThat(upstream.userAgent).isEqualTo("Mozilla/5.0")
        assertThat(upstream.referer).isEqualTo("https://page.example/")
    }

    @Test
    fun proxyRequiredWhenReceiverCannotSetHeaders() {
        val decision =
            HandoffPlanner.plan(
                stream(userAgent = "Mozilla/5.0"),
                HandoffOptions(receiverSupportsHeaders = false),
            )
        assertThat(decision).isEqualTo(HandoffDecision.Proxy(ProxyReason.RECEIVER_LACKS_HEADER_SUPPORT))
        val noHeaders =
            HandoffPlanner.plan(
                stream(),
                HandoffOptions(receiverSupportsHeaders = false),
            )
        assertThat(noHeaders).isEqualTo(HandoffDecision.Direct("https://cdn.example/live/master.m3u8", emptyMap()))
    }

    @Test
    fun forceProxyAndDirectDisabled() {
        assertThat(HandoffPlanner.plan(stream(), HandoffOptions(forceProxy = true)))
            .isEqualTo(HandoffDecision.Proxy(ProxyReason.FORCE_PROXY))
        assertThat(HandoffPlanner.plan(stream(), HandoffOptions(allowDirect = false)))
            .isEqualTo(HandoffDecision.Proxy(ProxyReason.DIRECT_DISABLED))
    }

    @Test
    fun rejectsUnplayableUrls() {
        assertThat(HandoffPlanner.plan(stream(url = "blob:https://page.example/123")))
            .isInstanceOf(HandoffDecision.Unsupported::class.java)
        assertThat(HandoffPlanner.plan(stream(url = ""))).isInstanceOf(HandoffDecision.Unsupported::class.java)
        assertThat(HandoffPlanner.plan(stream(url = "file:///tmp/video.mp4")))
            .isInstanceOf(HandoffDecision.Unsupported::class.java)
    }
}
