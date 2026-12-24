package com.zapvideostreamer.core.cast

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

internal fun ignoreCastFailure(block: () -> Unit) {
    val result = runCatching(block)
    if (result.isFailure) return
}

internal object WebSocketProtocol {
    const val OPCODE_CONTINUATION = 0x0
    const val OPCODE_TEXT = 0x1
    const val OPCODE_BINARY = 0x2
    const val OPCODE_CLOSE = 0x8
    const val OPCODE_PING = 0x9
    const val OPCODE_PONG = 0xA
    const val MAX_PAYLOAD_BYTES = 1024 * 1024

    private const val HANDSHAKE_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    private val random = SecureRandom()

    data class Frame(
        val fin: Boolean,
        val opcode: Int,
        val payload: ByteArray,
    )

    fun acceptKey(clientKey: String): String {
        val digest =
            MessageDigest
                .getInstance("SHA-1")
                .digest((clientKey.trim() + HANDSHAKE_GUID).toByteArray(Charsets.US_ASCII))
        return Base64.getEncoder().encodeToString(digest)
    }

    fun newClientKey(): String {
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        return Base64.getEncoder().encodeToString(bytes)
    }

    fun isUpgradeRequest(headers: Map<String, String>): Boolean =
        headers["upgrade"]?.equals("websocket", ignoreCase = true) == true &&
            !headers["sec-websocket-key"].isNullOrBlank()

    @Suppress("ReturnCount")
    fun encodeFrame(
        opcode: Int,
        payload: ByteArray,
        masked: Boolean,
    ): ByteArray {
        val output = ByteArrayOutputStream(payload.size + 14)
        output.write(0x80 or (opcode and 0x0F))
        val maskBit = if (masked) 0x80 else 0
        val length = payload.size.toLong()
        when {
            length < 126L -> output.write(maskBit or length.toInt())
            length <= 0xFFFFL -> {
                output.write(maskBit or 126)
                output.write(((length ushr 8) and 0xFF).toInt())
                output.write((length and 0xFF).toInt())
            }
            else -> {
                output.write(maskBit or 127)
                for (shift in 56 downTo 0 step 8) {
                    output.write(((length ushr shift) and 0xFF).toInt())
                }
            }
        }
        if (masked) {
            val mask = ByteArray(4)
            random.nextBytes(mask)
            output.write(mask)
            val maskedPayload = ByteArray(payload.size)
            for (index in payload.indices) {
                maskedPayload[index] = (payload[index].toInt() xor mask[index % 4].toInt()).toByte()
            }
            output.write(maskedPayload)
        } else {
            output.write(payload)
        }
        return output.toByteArray()
    }

    @Suppress("ReturnCount", "ComplexCondition")
    fun readFrame(
        input: InputStream,
        maxPayload: Int = MAX_PAYLOAD_BYTES,
    ): Frame? {
        val first = input.read()
        if (first < 0) return null
        val second = input.read()
        if (second < 0) return null
        val fin = (first and 0x80) != 0
        val opcode = first and 0x0F
        val masked = (second and 0x80) != 0
        var length = (second and 0x7F).toLong()
        if (length == 126L) {
            val extended = readExact(input, 2)
            length = (((extended[0].toInt() and 0xFF) shl 8) or (extended[1].toInt() and 0xFF)).toLong()
        } else if (length == 127L) {
            val extended = readExact(input, 8)
            length = 0L
            for (byte in extended) {
                length = (length shl 8) or (byte.toLong() and 0xFF)
            }
        }
        if (length < 0L || length > maxPayload.toLong()) throw IOException("WebSocket payload too large")
        val mask = if (masked) readExact(input, 4) else null
        val payload = readExact(input, length.toInt())
        if (mask != null) {
            for (index in payload.indices) {
                payload[index] = (payload[index].toInt() xor mask[index % 4].toInt()).toByte()
            }
        }
        return Frame(fin = fin, opcode = opcode, payload = payload)
    }

    private fun readExact(
        input: InputStream,
        count: Int,
    ): ByteArray {
        val result = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(result, offset, count - offset)
            if (read < 0) throw EOFException("Unexpected end of WebSocket stream")
            offset += read
        }
        return result
    }
}

@Suppress("LoopWithTooManyJumpStatements", "ReturnCount")
class WebSocketConnection(
    private val input: InputStream,
    private val output: OutputStream,
    private val clientSide: Boolean,
    private val maxPayload: Int = WebSocketProtocol.MAX_PAYLOAD_BYTES,
) : Closeable {
    private val writeLock = Any()

    @Volatile
    private var closeSent = false

    fun sendText(text: String) {
        sendFrame(WebSocketProtocol.OPCODE_TEXT, text.toByteArray(Charsets.UTF_8))
    }

    fun sendPing(payload: ByteArray = ByteArray(0)) {
        sendFrame(WebSocketProtocol.OPCODE_PING, payload)
    }

    fun sendPong(payload: ByteArray = ByteArray(0)) {
        sendFrame(WebSocketProtocol.OPCODE_PONG, payload)
    }

    fun sendClose(
        code: Int = 1000,
        reason: String = "",
    ) {
        if (closeSent) return
        closeSent = true
        val reasonBytes = reason.toByteArray(Charsets.UTF_8)
        val payload = ByteArray(2 + reasonBytes.size)
        payload[0] = ((code ushr 8) and 0xFF).toByte()
        payload[1] = (code and 0xFF).toByte()
        reasonBytes.copyInto(payload, destinationOffset = 2)
        ignoreCastFailure { sendFrame(WebSocketProtocol.OPCODE_CLOSE, payload) }
    }

    fun readText(): String? {
        while (true) {
            val frame = WebSocketProtocol.readFrame(input, maxPayload) ?: return null
            when (frame.opcode) {
                WebSocketProtocol.OPCODE_PING -> sendPong(frame.payload)
                WebSocketProtocol.OPCODE_PONG -> Unit
                WebSocketProtocol.OPCODE_CLOSE -> {
                    sendClose()
                    return null
                }
                WebSocketProtocol.OPCODE_TEXT -> if (frame.fin) return frame.payload.toString(Charsets.UTF_8)
                WebSocketProtocol.OPCODE_BINARY, WebSocketProtocol.OPCODE_CONTINUATION -> Unit
                else -> return null
            }
        }
    }

    private fun sendFrame(
        opcode: Int,
        payload: ByteArray,
    ) {
        val frame = WebSocketProtocol.encodeFrame(opcode, payload, masked = clientSide)
        synchronized(writeLock) {
            output.write(frame)
            output.flush()
        }
    }

    override fun close() {
        sendClose()
    }
}
