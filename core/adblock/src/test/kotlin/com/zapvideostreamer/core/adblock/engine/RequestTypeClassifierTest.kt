package com.zapvideostreamer.core.adblock.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class RequestTypeClassifierTest {
    @Test
    fun mainFrameIsAlwaysDocument() {
        assertThat(
            RequestTypeClassifier.classify("https://example.com/video.mp4", "text/html", isMainFrame = true),
        ).isEqualTo(RequestTypeClassifier.DOCUMENT)
    }

    @Test
    fun mapsAcceptHeaders() {
        assertThat(RequestTypeClassifier.classify("https://example.com/a", "image/avif,image/webp", false))
            .isEqualTo(RequestTypeClassifier.IMAGE)
        assertThat(RequestTypeClassifier.classify("https://example.com/a", "text/css,*/*;q=0.1", false))
            .isEqualTo(RequestTypeClassifier.STYLESHEET)
        assertThat(RequestTypeClassifier.classify("https://example.com/a", "text/html", false))
            .isEqualTo(RequestTypeClassifier.SUBDOCUMENT)
        assertThat(RequestTypeClassifier.classify("https://example.com/a", "application/json", false))
            .isEqualTo(RequestTypeClassifier.XMLHTTPREQUEST)
    }

    @Test
    fun fallsBackToFileExtension() {
        assertThat(RequestTypeClassifier.classify("https://cdn.example/app.js?v=2"))
            .isEqualTo(RequestTypeClassifier.SCRIPT)
        assertThat(RequestTypeClassifier.classify("https://cdn.example/stream.m3u8"))
            .isEqualTo(RequestTypeClassifier.MEDIA)
        assertThat(RequestTypeClassifier.classify("https://cdn.example/font.woff2"))
            .isEqualTo(RequestTypeClassifier.FONT)
        assertThat(RequestTypeClassifier.classify("https://cdn.example/pixel.gif"))
            .isEqualTo(RequestTypeClassifier.IMAGE)
        assertThat(RequestTypeClassifier.classify("https://cdn.example/page"))
            .isEqualTo(RequestTypeClassifier.OTHER)
    }

    @Test
    fun mapsHeaderMapCaseInsensitively() {
        val type =
            RequestTypeClassifier.classify(
                "https://example.com/a",
                headers = mapOf("ACCEPT" to "image/webp,*/*"),
                isMainFrame = false,
            )
        assertThat(type).isEqualTo(RequestTypeClassifier.IMAGE)
    }

    @Test
    fun acceptsDirectAdblockRequestTypes() {
        assertThat(RequestTypeClassifier.classify("https://example.com/", "main_frame"))
            .isEqualTo(RequestTypeClassifier.DOCUMENT)
        assertThat(RequestTypeClassifier.classify("https://example.com/", "xmlhttprequest"))
            .isEqualTo(RequestTypeClassifier.XMLHTTPREQUEST)
    }
}
