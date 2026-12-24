package com.zapvideostreamer.core.proxy

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.io.StringWriter
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import javax.xml.transform.OutputKeys
import javax.xml.transform.TransformerFactory
import javax.xml.transform.dom.DOMSource
import javax.xml.transform.stream.StreamResult

@Suppress("TooManyFunctions", "ReturnCount", "LoopWithTooManyJumpStatements")
object DashManifestRewriter {
    fun rewrite(
        manifestUrl: String,
        xml: String,
        proxyBaseFor: (originalBaseUrl: String) -> String,
    ): String {
        val document = parseDocument(xml) ?: return xml
        val root = document.documentElement ?: return xml
        val rootBaseElement = root.children("BaseURL").firstOrNull()
        val originalRootBase =
            resolveBase(
                manifestUrl,
                rootBaseElement?.textContent?.trim()?.takeIf { it.isNotBlank() } ?: ".",
            )
        val proxyRoot = ensureTrailingSlash(proxyBaseFor(originalRootBase))
        setRootBase(document, root, rootBaseElement, proxyRoot)
        rewriteNestedBaseUrls(root, originalRootBase, proxyBaseFor)
        rewriteSegmentAttributes(root, originalRootBase, proxyBaseFor)
        return serialize(document) ?: xml
    }

    private fun setRootBase(
        document: Document,
        root: Element,
        existing: Element?,
        proxyRoot: String,
    ) {
        if (existing != null) {
            existing.textContent = proxyRoot
            return
        }
        val element = createBaseUrlElement(document, root)
        element.textContent = proxyRoot
        root.insertBefore(element, root.firstChild)
    }

    private fun createBaseUrlElement(
        document: Document,
        root: Element,
    ): Element {
        val namespace = root.namespaceURI
        val qualifiedName = if (!root.prefix.isNullOrBlank()) "${root.prefix}:BaseURL" else "BaseURL"
        return if (namespace != null) {
            document.createElementNS(namespace, qualifiedName)
        } else {
            document.createElement(qualifiedName)
        }
    }

    private fun rewriteNestedBaseUrls(
        root: Element,
        originalRootBase: String,
        proxyBaseFor: (String) -> String,
    ) {
        val nodes = root.getElementsByTagNameNS("*", "BaseURL")
        for (index in 0 until nodes.length) {
            val element = nodes.item(index) as? Element ?: continue
            if (element.parentNode === root) continue
            val value = element.textContent.trim()
            if (value.isBlank()) continue
            val absolute = absoluteIfNeeded(value, originalRootBase) ?: continue
            element.textContent = ensureTrailingSlash(proxyBaseFor(absolute))
        }
    }

    private fun rewriteSegmentAttributes(
        root: Element,
        originalRootBase: String,
        proxyBaseFor: (String) -> String,
    ) {
        val templates = root.getElementsByTagNameNS("*", "SegmentTemplate")
        for (index in 0 until templates.length) {
            val element = templates.item(index) as? Element ?: continue
            rewriteAttribute(element, "media", originalRootBase, proxyBaseFor)
            rewriteAttribute(element, "initialization", originalRootBase, proxyBaseFor)
        }
        val segmentUrls = root.getElementsByTagNameNS("*", "SegmentURL")
        for (index in 0 until segmentUrls.length) {
            val element = segmentUrls.item(index) as? Element ?: continue
            rewriteAttribute(element, "media", originalRootBase, proxyBaseFor)
        }
    }

    private fun rewriteAttribute(
        element: Element,
        name: String,
        originalRootBase: String,
        proxyBaseFor: (String) -> String,
    ) {
        val value = element.getAttribute(name).takeIf { it.isNotBlank() } ?: return
        val slash = value.lastIndexOf('/')
        if (slash < 0) return
        val directory = value.substring(0, slash + 1)
        val absoluteDirectory = absoluteIfNeeded(directory, originalRootBase) ?: return
        val filename = value.substring(slash + 1)
        element.setAttribute(name, ensureTrailingSlash(proxyBaseFor(absoluteDirectory)) + filename)
    }

    private fun absoluteIfNeeded(
        value: String,
        originalRootBase: String,
    ): String? =
        when {
            value.startsWith("http://", ignoreCase = true) || value.startsWith("https://", ignoreCase = true) -> value
            value.startsWith("/") -> resolveBase(originalRootBase, value)
            else -> null
        }

    private fun resolveBase(
        baseUrl: String,
        reference: String,
    ): String = runCatching { URI(baseUrl).resolve(reference).toString() }.getOrDefault(reference)

    private fun ensureTrailingSlash(value: String): String = if (value.endsWith('/')) value else "$value/"

    private fun parseDocument(xml: String): Document? =
        runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            factory.setFeatureQuietly("http://apache.org/xml/features/disallow-doctype-decl", true)
            factory.setFeatureQuietly("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeatureQuietly("http://xml.org/sax/features/external-parameter-entities", false)
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        }.getOrNull()

    private fun serialize(document: Document): String? =
        runCatching {
            val transformer =
                TransformerFactory.newInstance().newTransformer().apply {
                    setOutputProperty(OutputKeys.ENCODING, "UTF-8")
                    setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no")
                }
            val writer = StringWriter()
            transformer.transform(DOMSource(document), StreamResult(writer))
            writer.toString()
        }.getOrNull()

    private fun DocumentBuilderFactory.setFeatureQuietly(
        name: String,
        enabled: Boolean,
    ) {
        if (runCatching { setFeature(name, enabled) }.isFailure) return
    }

    private fun Element.children(tagName: String): List<Element> {
        val result = mutableListOf<Element>()
        val nodes = childNodes
        for (index in 0 until nodes.length) {
            val node = nodes.item(index)
            if (node is Element && (node.localName ?: node.nodeName) == tagName) result += node
        }
        return result
    }
}
