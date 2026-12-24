package com.zapvideostreamer.core.proxy

import java.net.URI

enum class HlsUriKind {
    VARIANT,
    RENDITION,
    SEGMENT,
    KEY,
    MAP,
}

object HlsManifestRewriter {
    private val URI_ATTRIBUTE = Regex("""URI="([^"]*)"""")

    fun rewrite(
        manifestUrl: String,
        content: String,
        rewriteUri: (kind: HlsUriKind, absoluteUrl: String) -> String,
    ): String {
        val output = StringBuilder()
        var pendingVariant = false
        val lines = content.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        for (index in lines.indices) {
            val line = lines[index]
            val trimmed = line.trim()
            val rewritten =
                when {
                    trimmed.isEmpty() -> line
                    trimmed.startsWith("#EXT-X-STREAM-INF") -> {
                        pendingVariant = true
                        line
                    }
                    trimmed.startsWith(
                        "#EXT-X-MEDIA",
                    ) -> rewriteUriAttribute(line, manifestUrl, HlsUriKind.RENDITION, rewriteUri)
                    trimmed.startsWith("#EXT-X-KEY") || trimmed.startsWith("#EXT-X-SESSION-KEY") ->
                        rewriteUriAttribute(line, manifestUrl, HlsUriKind.KEY, rewriteUri)
                    trimmed.startsWith(
                        "#EXT-X-MAP",
                    ) -> rewriteUriAttribute(line, manifestUrl, HlsUriKind.MAP, rewriteUri)
                    trimmed.startsWith("#EXT-X-I-FRAME-STREAM-INF") ->
                        rewriteUriAttribute(line, manifestUrl, HlsUriKind.VARIANT, rewriteUri)
                    trimmed.startsWith("#") -> line
                    else -> {
                        val kind = if (pendingVariant) HlsUriKind.VARIANT else HlsUriKind.SEGMENT
                        pendingVariant = false
                        rewriteUri(kind, resolve(manifestUrl, trimmed))
                    }
                }
            output.append(rewritten)
            if (index < lines.lastIndex) output.append('\n')
        }
        return output.toString()
    }

    private fun rewriteUriAttribute(
        line: String,
        manifestUrl: String,
        kind: HlsUriKind,
        rewriteUri: (HlsUriKind, String) -> String,
    ): String =
        URI_ATTRIBUTE.replace(line) { match ->
            val raw = match.groupValues[1]
            if (raw.isBlank()) {
                match.value
            } else {
                val absolute = resolve(manifestUrl, raw)
                val rewritten = rewriteUri(kind, absolute)
                "URI=\"$rewritten\""
            }
        }

    private fun resolve(
        baseUrl: String,
        reference: String,
    ): String = runCatching { URI(baseUrl).resolve(reference).toString() }.getOrDefault(reference)
}
