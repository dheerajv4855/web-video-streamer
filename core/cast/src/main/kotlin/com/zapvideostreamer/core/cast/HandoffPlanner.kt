package com.zapvideostreamer.core.cast

import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.proxy.ProxyUpstream

data class HandoffOptions(
    val forceProxy: Boolean = false,
    val allowDirect: Boolean = true,
    val receiverSupportsHeaders: Boolean = true,
    val allowDirectCredentials: Boolean = false,
)

enum class ProxyReason {
    FORCE_PROXY,
    DIRECT_DISABLED,
    COOKIES_REQUIRED,
    SENSITIVE_HEADERS,
    RECEIVER_LACKS_HEADER_SUPPORT,
}

sealed interface HandoffDecision {
    data class Direct(
        val url: String,
        val headers: Map<String, String>,
    ) : HandoffDecision

    data class Proxy(
        val reason: ProxyReason,
    ) : HandoffDecision

    data class Unsupported(
        val reason: String,
    ) : HandoffDecision
}

object HandoffPlanner {
    private val SAFE_DIRECT_HEADERS = setOf("accept", "accept-language", "user-agent", "referer")
    private val IGNORED_BROWSER_HEADERS =
        setOf(
            "accept-encoding",
            "cache-control",
            "connection",
            "dnt",
            "keep-alive",
            "if-modified-since",
            "if-none-match",
            "if-range",
            "pragma",
            "range",
            "te",
            "upgrade-insecure-requests",
        )

    @Suppress("ReturnCount")
    fun plan(
        stream: MediaStream,
        options: HandoffOptions = HandoffOptions(),
    ): HandoffDecision {
        val url = stream.url.trim()
        if (!isPlayableHttpUrl(url)) {
            return HandoffDecision.Unsupported("Stream URL is not directly playable")
        }
        if (options.forceProxy) return HandoffDecision.Proxy(ProxyReason.FORCE_PROXY)
        if (!options.allowDirect) return HandoffDecision.Proxy(ProxyReason.DIRECT_DISABLED)
        if (!options.allowDirectCredentials) {
            if (!stream.cookies.isNullOrBlank()) return HandoffDecision.Proxy(ProxyReason.COOKIES_REQUIRED)
            if (hasSensitiveHeaders(stream)) return HandoffDecision.Proxy(ProxyReason.SENSITIVE_HEADERS)
        }
        val headers = directHeaders(stream, options.allowDirectCredentials)
        if (!options.receiverSupportsHeaders && headers.isNotEmpty()) {
            return HandoffDecision.Proxy(ProxyReason.RECEIVER_LACKS_HEADER_SUPPORT)
        }
        return HandoffDecision.Direct(
            url = url,
            headers = if (options.receiverSupportsHeaders) headers else emptyMap(),
        )
    }

    fun proxyUpstream(stream: MediaStream): ProxyUpstream {
        val headers =
            stream.headers.filterKeys { key ->
                val normalized = key.lowercase()
                normalized !in NON_DIRECT_HEADERS &&
                    !isIgnoredBrowserHeader(normalized) &&
                    !normalized.startsWith("if-")
            }
        return ProxyUpstream(
            url = stream.url,
            headers = headers,
            cookies = stream.cookies,
            userAgent = stream.userAgent,
            referer = stream.referer,
        )
    }

    private fun isPlayableHttpUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    private fun isIgnoredBrowserHeader(key: String): Boolean =
        key in IGNORED_BROWSER_HEADERS ||
            key.startsWith("sec-fetch-") ||
            key.startsWith("sec-ch-")

    private val NON_DIRECT_HEADERS =
        setOf(
            "connection",
            "content-length",
            "content-type",
            "cookie",
            "host",
            "keep-alive",
            "proxy-authenticate",
            "proxy-authorization",
            "te",
            "trailer",
            "transfer-encoding",
            "upgrade",
        )

    private fun hasSensitiveHeaders(stream: MediaStream): Boolean =
        stream.headers.keys.any { key ->
            val normalized = key.lowercase()
            normalized !in SAFE_DIRECT_HEADERS && !isIgnoredBrowserHeader(normalized)
        }

    private fun directHeaders(
        stream: MediaStream,
        allowCredentials: Boolean,
    ): Map<String, String> {
        val headers = linkedMapOf<String, String>()
        stream.headers.forEach { (key, value) ->
            val normalized = key.lowercase()
            val allowed =
                normalized in SAFE_DIRECT_HEADERS ||
                    (
                        allowCredentials &&
                            normalized !in NON_DIRECT_HEADERS &&
                            !isIgnoredBrowserHeader(normalized)
                    )
            if (allowed && value.isNotBlank()) {
                headers[key] = value
            }
        }
        if (allowCredentials) {
            stream.cookies?.takeIf { it.isNotBlank() }?.let { headers["Cookie"] = it }
        }
        stream.userAgent?.takeIf { it.isNotBlank() }?.let { headers["User-Agent"] = it }
        stream.referer?.takeIf { it.isNotBlank() }?.let { headers["Referer"] = it }
        return headers
    }
}
