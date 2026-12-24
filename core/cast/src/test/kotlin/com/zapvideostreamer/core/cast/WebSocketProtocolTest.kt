package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

class WebSocketProtocolTest {
    @Test
    fun computesRfcAcceptKey() {
        assertThat(WebSocketProtocol.acceptKey("dGhlIHNhbXBsZSBub25jZQ=="))
            .isEqualTo("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=")
    }

    @Test
    fun generatesUniqueClientKeys() {
        val first = WebSocketProtocol.newClientKey()
        val second = WebSocketProtocol.newClientKey()
        assertThat(first).isNotEmpty()
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun encodesAndDecodesMaskedAndUnmaskedFrames() {
        val masked = WebSocketProtocol.encodeFrame(WebSocketProtocol.OPCODE_TEXT, "hello".toByteArray(), masked = true)
        assertThat(masked[1].toInt() and 0x80).isNotEqualTo(0)
        val maskedFrame = WebSocketProtocol.readFrame(ByteArrayInputStream(masked))!!
        assertThat(maskedFrame.fin).isTrue()
        assertThat(maskedFrame.opcode).isEqualTo(WebSocketProtocol.OPCODE_TEXT)
        assertThat(String(maskedFrame.payload, Charsets.UTF_8)).isEqualTo("hello")

        val unmasked =
            WebSocketProtocol.encodeFrame(
                WebSocketProtocol.OPCODE_TEXT,
                ByteArray(200) {
                    65
                },
                masked = false,
            )
        assertThat(unmasked[1].toInt() and 0x80).isEqualTo(0)
        val unmaskedFrame = WebSocketProtocol.readFrame(ByteArrayInputStream(unmasked))!!
        assertThat(unmaskedFrame.payload).hasLength(200)
    }

    @Test
    fun encodesLargePayloadLengths() {
        val payload = ByteArray(70_000) { (it % 251).toByte() }
        val encoded = WebSocketProtocol.encodeFrame(WebSocketProtocol.OPCODE_BINARY, payload, masked = true)
        val decoded = WebSocketProtocol.readFrame(ByteArrayInputStream(encoded))!!
        assertThat(decoded.payload).isEqualTo(payload)
    }

    @Test
    fun rejectsOversizedPayloadAndTruncatedFrames() {
        val header = ByteArray(10)
        header[0] = 0x81.toByte()
        header[1] = 126
        header[2] = 0x10
        header[3] = 0x00
        val oversized =
            runCatching { WebSocketProtocol.readFrame(ByteArrayInputStream(header), maxPayload = 1024) }
        assertThat(oversized.exceptionOrNull()).isInstanceOf(IOException::class.java)

        val truncated =
            runCatching { WebSocketProtocol.readFrame(ByteArrayInputStream(byteArrayOf(0x81.toByte(), 0x05))) }
        assertThat(truncated.exceptionOrNull()).isInstanceOf(IOException::class.java)
    }

    @Test
    fun connectionReadsServerTextAndRespondsToPing() {
        val input = ByteArrayOutputStream()
        input.write(WebSocketProtocol.encodeFrame(WebSocketProtocol.OPCODE_PING, byteArrayOf(1), masked = false))
        input.write(WebSocketProtocol.encodeFrame(WebSocketProtocol.OPCODE_TEXT, "yo".toByteArray(), masked = false))
        input.write(WebSocketProtocol.encodeFrame(WebSocketProtocol.OPCODE_CLOSE, ByteArray(0), masked = false))
        val output = ByteArrayOutputStream()
        val connection = WebSocketConnection(ByteArrayInputStream(input.toByteArray()), output, clientSide = true)

        val text = connection.readText()

        assertThat(text).isEqualTo("yo")
        assertThat(connection.readText()).isNull()
        val responseFrames = output.toByteArray()
        assertThat(responseFrames[0].toInt() and 0x0F).isEqualTo(WebSocketProtocol.OPCODE_PONG)
        assertThat(responseFrames[1].toInt() and 0x80).isNotEqualTo(0)
    }

    @Test
    fun detectsUpgradeRequests() {
        assertThat(
            WebSocketProtocol.isUpgradeRequest(
                mapOf("upgrade" to "WebSocket", "sec-websocket-key" to "abc"),
            ),
        ).isTrue()
        assertThat(WebSocketProtocol.isUpgradeRequest(mapOf("upgrade" to "websocket"))).isFalse()
        assertThat(WebSocketProtocol.isUpgradeRequest(emptyMap())).isFalse()
    }
}
