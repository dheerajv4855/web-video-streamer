package com.zapvideostreamer.core.adblock.shields

import java.net.URI
import java.util.Locale

object SiteHost {
    fun fromUrl(url: String?): String {
        if (url.isNullOrBlank()) return ""
        val host =
            runCatching {
                val uri = URI(url)
                if (uri.host != null) {
                    uri.host
                } else if (uri.scheme == null) {
                    URI("https://$url").host
                } else {
                    null
                }
            }.getOrNull()
        return normalize(host ?: fallbackHost(url))
    }

    fun normalize(host: String): String {
        val trimmed = host.trim().lowercase(Locale.ROOT).trimEnd('.')
        return trimmed.removePrefix("www.")
    }

    fun key(hostOrUrl: String?): String {
        if (hostOrUrl.isNullOrBlank()) return ""
        val trimmed = hostOrUrl.trim()
        return if (trimmed.contains("://")) fromUrl(trimmed) else normalize(trimmed)
    }

    private fun fallbackHost(url: String): String {
        val withoutScheme = url.substringAfter("://", url)
        val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        return authority.substringAfterLast('@').substringBefore(':')
    }
}
