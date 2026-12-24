package com.zapvideostreamer.app.browser

import java.util.Locale

object AddressParser {
    fun resolve(
        input: String,
        searchEngine: SearchEngine,
    ): String? {
        val trimmed = input.trim()
        return when {
            trimmed.isEmpty() -> null
            isHttpUrl(trimmed) -> trimmed
            trimmed.startsWith("about:", ignoreCase = true) -> trimmed
            trimmed.contains("://") -> resolveWithScheme(trimmed, searchEngine)
            looksLikeHost(trimmed) -> "https://$trimmed"
            else -> searchEngine.searchUrl(trimmed)
        }
    }

    private fun resolveWithScheme(
        input: String,
        searchEngine: SearchEngine,
    ): String {
        val scheme = input.substringBefore("://").lowercase(Locale.ROOT)
        return if (isHttpScheme(scheme)) input else searchEngine.searchUrl(input)
    }

    private fun isHttpUrl(input: String): Boolean =
        input.startsWith("http://", ignoreCase = true) ||
            input.startsWith("https://", ignoreCase = true)

    private fun isHttpScheme(scheme: String): Boolean = scheme == "http" || scheme == "https"

    private fun looksLikeHost(input: String): Boolean =
        input.none { it.isWhitespace() } &&
            (
                input.contains('.') ||
                    input.equals("localhost", ignoreCase = true) ||
                    input.startsWith("localhost:") ||
                    input.startsWith("127.") ||
                    input.startsWith("[")
            )
}

object DeepLinkParser {
    fun extractHttpUrl(data: String?): String? {
        val trimmed = data?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val scheme = trimmed.substringBefore(':', "").lowercase(Locale.ROOT)
        return if (scheme == "http" || scheme == "https") trimmed else null
    }
}
