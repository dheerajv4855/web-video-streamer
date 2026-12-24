package com.zapvideostreamer.core.common.logging

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StructuredLogTest {
    @Test
    fun redactsSensitiveFieldsCaseInsensitively() {
        val redacted =
            LogRedaction.redact(
                mapOf(
                    "Authorization" to "Bearer secret",
                    "Cookie" to "sid=abc",
                    "x-api-token" to "tok",
                    "password" to "pw",
                    "Url" to "https://example.com/video.m3u8",
                ),
            )
        assertThat(redacted["Authorization"]).isEqualTo("***")
        assertThat(redacted["Cookie"]).isEqualTo("***")
        assertThat(redacted["x-api-token"]).isEqualTo("***")
        assertThat(redacted["password"]).isEqualTo("***")
        assertThat(redacted["Url"]).isEqualTo("https://example.com/video.m3u8")
    }

    @Test
    fun recordsEntriesInBoundedRingBufferAndForwardsToSink() {
        var now = 1_000L
        val sinkEntries = mutableListOf<LogEntry>()
        val logger = StructuredLogger(clock = { now }, sink = { sinkEntries += it }, maxEntries = 2)

        now = 1_001L
        logger.info("Browser", "loaded", mapOf("url" to "https://example.com", "token" to "secret"))
        now = 1_002L
        logger.warn("Proxy", "relay failed")
        now = 1_003L
        logger.error("Cast", "load failed", mapOf("code" to "500"))

        val recent = logger.recent()
        assertThat(recent).hasSize(2)
        assertThat(recent.map { it.message }).containsExactly("relay failed", "load failed").inOrder()
        assertThat(recent.first().level).isEqualTo(LogLevel.WARN)
        assertThat(recent.last().level).isEqualTo(LogLevel.ERROR)
        assertThat(sinkEntries).hasSize(3)
        assertThat(sinkEntries.first().fields["token"]).isEqualTo("***")
        assertThat(sinkEntries.first().timestampMillis).isEqualTo(1_001L)
        assertThat(logger.format(sinkEntries.last())).contains("ERROR/Cast: load failed code=500")
    }

    @Test
    fun clearRemovesBufferedEntries() {
        val logger = StructuredLogger(clock = { 1L })
        logger.debug("T", "msg")
        assertThat(logger.recent()).hasSize(1)
        logger.clear()
        assertThat(logger.recent()).isEmpty()
    }
}
