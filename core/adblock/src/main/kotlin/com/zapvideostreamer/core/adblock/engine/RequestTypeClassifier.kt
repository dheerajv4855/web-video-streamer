package com.zapvideostreamer.core.adblock.engine

import java.net.URI

object RequestTypeClassifier {
    const val DOCUMENT = "document"
    const val SUBDOCUMENT = "subdocument"
    const val SCRIPT = "script"
    const val IMAGE = "image"
    const val STYLESHEET = "stylesheet"
    const val XMLHTTPREQUEST = "xmlhttprequest"
    const val MEDIA = "media"
    const val FONT = "font"
    const val WEBSOCKET = "websocket"
    const val OTHER = "other"

    private val SCRIPT_EXTENSIONS = setOf(".js", ".mjs")
    private val IMAGE_EXTENSIONS =
        setOf(".png", ".jpg", ".jpeg", ".webp", ".gif", ".svg", ".bmp", ".avif", ".ico")
    private val FONT_EXTENSIONS = setOf(".woff", ".woff2", ".ttf", ".otf", ".eot")
    private val MEDIA_EXTENSIONS = setOf(".mp4", ".webm", ".m3u8", ".mpd", ".mp3", ".ogg", ".wav", ".m4a", ".m4s")

    private val DIRECT_TYPES =
        mapOf(
            DOCUMENT to DOCUMENT,
            "main_frame" to DOCUMENT,
            SUBDOCUMENT to SUBDOCUMENT,
            "sub_frame" to SUBDOCUMENT,
            "iframe" to SUBDOCUMENT,
            SCRIPT to SCRIPT,
            IMAGE to IMAGE,
            "imageset" to IMAGE,
            STYLESHEET to STYLESHEET,
            XMLHTTPREQUEST to XMLHTTPREQUEST,
            "xhr" to XMLHTTPREQUEST,
            "fetch" to XMLHTTPREQUEST,
            "beacon" to XMLHTTPREQUEST,
            "ping" to XMLHTTPREQUEST,
            MEDIA to MEDIA,
            FONT to FONT,
            WEBSOCKET to WEBSOCKET,
            OTHER to OTHER,
        )

    private val ACCEPT_TYPES: List<Pair<(String) -> Boolean, String>> =
        listOf(
            { hint: String -> hint.contains("text/css") || hint.contains("/css") } to STYLESHEET,
            { hint: String -> hint.contains("javascript") || hint.contains("ecmascript") } to SCRIPT,
            { hint: String -> hint.contains("image/") || hint == "image" } to IMAGE,
            { hint: String -> hint.contains("font/") || hint.contains("woff") || hint.contains("/opentype") } to FONT,
            { hint: String -> hint.contains("video/") || hint.contains("audio/") } to MEDIA,
            { hint: String -> hint.contains("text/html") } to SUBDOCUMENT,
            { hint: String ->
                hint.contains("json") || hint.contains("xml") || hint.contains("form-urlencoded")
            } to XMLHTTPREQUEST,
        )

    fun classify(
        url: String,
        acceptOrType: String? = null,
        isMainFrame: Boolean? = null,
    ): String {
        if (isMainFrame == true) return DOCUMENT
        val hint = acceptOrType?.trim()?.lowercase().orEmpty()
        return DIRECT_TYPES[hint] ?: acceptType(hint) ?: extensionType(url)
    }

    fun classify(
        url: String,
        headers: Map<String, String>?,
        isMainFrame: Boolean?,
    ): String {
        val accept =
            headers
                ?.entries
                ?.firstOrNull { it.key.equals("accept", ignoreCase = true) }
                ?.value
        return classify(url, accept, isMainFrame)
    }

    private fun acceptType(hint: String): String? =
        ACCEPT_TYPES.firstOrNull { (matches, _) -> hint.isNotEmpty() && matches(hint) }?.second

    private fun extensionType(url: String): String {
        val path = extractPath(url).lowercase()
        return when {
            path.endsWithAny(SCRIPT_EXTENSIONS) -> SCRIPT
            path.endsWithAny(IMAGE_EXTENSIONS) -> IMAGE
            path.endsWithAny(FONT_EXTENSIONS) -> FONT
            path.endsWithAny(MEDIA_EXTENSIONS) -> MEDIA
            else -> OTHER
        }
    }

    private fun String.endsWithAny(suffixes: Set<String>): Boolean = suffixes.any { endsWith(it) }

    private fun extractPath(url: String): String =
        runCatching { URI(url).path.orEmpty() }.getOrElse {
            url
                .substringBefore('#')
                .substringBefore('?')
                .substringAfter("://")
                .substringAfter('/', "")
        }
}
