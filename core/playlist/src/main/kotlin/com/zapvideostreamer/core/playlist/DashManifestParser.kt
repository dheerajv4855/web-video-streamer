package com.zapvideostreamer.core.playlist

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory

@Suppress("TooManyFunctions")
object DashManifestParser {
    fun parse(
        xml: String,
        baseUrl: String? = null,
    ): DashManifestInfo {
        val root = parseDocument(xml)?.documentElement ?: return DashManifestInfo()
        val protectionSchemes = collectProtectionSchemes(root)
        val playlists =
            root.descendants("Period").flatMap { period ->
                period.descendants("AdaptationSet").flatMap { adaptation ->
                    parseAdaptation(adaptation, baseUrl)
                }
            }
        val type = root.attr("type")
        return DashManifestInfo(
            type = type,
            isDynamic = type.equals("dynamic", ignoreCase = true),
            durationSeconds = parseIsoDuration(root.attr("mediaPresentationDuration")),
            minBufferTimeSeconds = parseIsoDuration(root.attr("minBufferTime")),
            representations = playlists,
            protectionSchemes = protectionSchemes,
        )
    }

    fun parseIsoDuration(raw: String?): Double? {
        val match = raw?.trim()?.takeIf { it.isNotEmpty() }?.let(ISO_DURATION::matchEntire) ?: return null
        val days = match.groupValues[1].toDoubleOrNull() ?: 0.0
        val hours = match.groupValues[2].toDoubleOrNull() ?: 0.0
        val minutes = match.groupValues[3].toDoubleOrNull() ?: 0.0
        val seconds = match.groupValues[4].toDoubleOrNull() ?: 0.0
        return days * 86_400.0 + hours * 3_600.0 + minutes * 60.0 + seconds
    }

    private val ISO_DURATION =
        Regex("""P(?:(\d+(?:\.\d+)?)D)?(?:T(?:(\d+(?:\.\d+)?)H)?(?:(\d+(?:\.\d+)?)M)?(?:(\d+(?:\.\d+)?)S)?)?""")

    private fun parseDocument(xml: String): Document? =
        runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            factory.setFeatureQuietly("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeatureQuietly("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeatureQuietly("http://xml.org/sax/features/external-parameter-entities", false)
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        }.getOrNull()

    private fun parseAdaptation(
        adaptation: Element,
        baseUrl: String?,
    ): List<DashRepresentation> {
        val protectionSchemes =
            adaptation
                .children("ContentProtection")
                .mapNotNull { it.attr("schemeIdUri") }
                .distinct()
        return adaptation.children("Representation").map { representation ->
            parseRepresentation(representation, adaptation, protectionSchemes, baseUrl)
        }
    }

    private fun parseRepresentation(
        representation: Element,
        adaptation: Element,
        adaptationProtections: List<String>,
        baseUrl: String?,
    ): DashRepresentation {
        val segmentTemplate =
            representation.children("SegmentTemplate").firstOrNull()
                ?: adaptation.children("SegmentTemplate").firstOrNull()
        val protections =
            (
                adaptationProtections +
                    representation
                        .children("ContentProtection")
                        .mapNotNull { it.attr("schemeIdUri") }
            ).distinct()
        val resolvedBase =
            resolveBaseUrl(
                baseUrl = baseUrl,
                representationBase = representation.children("BaseURL").firstOrNull()?.textContent?.trim(),
                adaptationBase = adaptation.children("BaseURL").firstOrNull()?.textContent?.trim(),
            )
        val mimeType =
            representation.attr("mimeType")
                ?: adaptation.attr("mimeType")
                ?: contentTypeToMime(adaptation.attr("contentType"))
        return DashRepresentation(
            id = representation.attr("id"),
            mimeType = mimeType,
            codecs = representation.attr("codecs") ?: adaptation.attr("codecs"),
            bandwidth = representation.attr("bandwidth")?.toLongOrNull(),
            width = representation.attr("width")?.toIntOrNull(),
            height = representation.attr("height")?.toIntOrNull(),
            language = representation.attr("lang") ?: adaptation.attr("lang"),
            baseUrl = resolvedBase,
            segmentTemplateMedia = segmentTemplate?.attr("media"),
            segmentTemplateInitialization = segmentTemplate?.attr("initialization"),
            segmentTemplateStartNumber = segmentTemplate?.attr("startNumber")?.toLongOrNull(),
            segmentTemplateDuration = segmentTemplate?.attr("duration")?.toLongOrNull(),
            segmentTemplateTimescale = segmentTemplate?.attr("timescale")?.toLongOrNull(),
            contentProtections = protections,
        )
    }

    private fun contentTypeToMime(contentType: String?): String? =
        when (contentType?.lowercase()) {
            "video" -> "video/mp4"
            "audio" -> "audio/mp4"
            "text" -> "text/vtt"
            else -> null
        }

    private fun resolveBaseUrl(
        baseUrl: String?,
        representationBase: String?,
        adaptationBase: String?,
    ): String? {
        val relative = representationBase?.takeIf { it.isNotBlank() } ?: adaptationBase?.takeIf { it.isNotBlank() }
        return when {
            relative == null -> baseUrl
            baseUrl == null -> relative
            else -> runCatching { URI(baseUrl).resolve(relative).toString() }.getOrDefault(relative)
        }
    }

    private fun collectProtectionSchemes(root: Element): List<String> =
        root
            .descendants("ContentProtection")
            .mapNotNull { it.attr("schemeIdUri") }
            .distinct()

    private fun DocumentBuilderFactory.setFeatureQuietly(
        name: String,
        enabled: Boolean,
    ) {
        if (runCatching { setFeature(name, enabled) }.isFailure) return
    }

    private fun Element.attr(name: String): String? = getAttribute(name).takeIf { it.isNotBlank() }

    private fun Element.children(tagName: String): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && node.matchesTag(tagName)) result += node
        }
        return result
    }

    private fun Element.descendants(tagName: String): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = getElementsByTagNameNS("*", tagName)
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element) result += node
        }
        return result
    }

    private fun Node.matchesTag(tagName: String): Boolean = (localName ?: nodeName) == tagName
}
