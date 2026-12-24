package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

@Suppress("LongMethod")
class CastControlServerClientTest {
    private class RecordingListener : CastControlServer.Listener {
        val started = CopyOnWriteArrayList<CastSessionRequest>()
        val commands = CopyOnWriteArrayList<CastCommandEnvelope>()
        val ended = CopyOnWriteArrayList<String>()
        val eventConnections = CopyOnWriteArrayList<String>()

        override fun onSessionStarted(request: CastSessionRequest) {
            started += request
        }

        override fun onCommand(envelope: CastCommandEnvelope) {
            commands += envelope
        }

        override fun onSessionEnded(
            sessionId: String,
            reason: String?,
        ) {
            ended += sessionId
        }

        override fun onEventConnectionOpened(sessionId: String) {
            eventConnections += sessionId
        }
    }

    private fun request(
        sessionId: String = "session-1",
        url: String = "https://cdn.example/live/master.m3u8",
    ) = CastSessionRequest(
        sessionId = sessionId,
        media =
            CastQueueItem(
                id = "item-1",
                title = "Example Stream",
                url = url,
                type = "HLS",
                headers = mapOf("Referer" to "https://page.example/"),
                mimeType = "application/vnd.apple.mpegurl",
                durationMs = 60_000L,
            ),
        handoffMode = HandoffMode.DIRECT,
        queue = listOf(CastQueueItem("item-1", "Example Stream", url, "HLS")),
    )

    @Test
    fun createsSessionStreamsCommandsAndPublishesPlaybackEvents() {
        val listener = RecordingListener()
        val server =
            CastControlServer(
                authToken = "cast-secret",
                bindAddress = "127.0.0.1",
                listener = listener,
            ).start()
        val client = CastControlClient(server.baseUrl, "cast-secret")
        try {
            val accepted = client.createSession(request())
            assertThat(accepted.sessionId).isEqualTo("session-1")
            assertThat(accepted.protocolVersion).isEqualTo(CastProtocol.VERSION)
            assertThat(accepted.eventsPath).isEqualTo("/api/v1/sessions/session-1/events")
            assertThat(listener.started).hasSize(1)
            assertThat(listener.started.first().media.url).isEqualTo("https://cdn.example/live/master.m3u8")

            val snapshot = server.sessionSnapshot("session-1")
            assertThat(snapshot).isNotNull()
            assertThat(snapshot!!.media.headers["Referer"]).isEqualTo("https://page.example/")
            assertThat(snapshot.playback.status).isEqualTo(PlaybackStatus.BUFFERING)
            assertThat(client.sessionSnapshot()?.sessionId).isEqualTo("session-1")

            val events = CopyOnWriteArrayList<CastEvent>()
            assertThat(
                client.connectEvents { event ->
                    events += event
                },
            ).isTrue()
            assertThat(
                waitUntil {
                    events.any { it is CastEvent.SessionReady }
                },
            ).isTrue()
            assertThat(listener.eventConnections).containsExactly("session-1")

            assertThat(client.sendCommand(CastCommand.Play(1_000L))).isTrue()
            assertThat(
                waitUntil {
                    events.any { it is CastEvent.CommandAck && it.sequence == 1L && it.success }
                },
            ).isTrue()
            assertThat(listener.commands.map { it.command }).containsExactly(CastCommand.Play(1_000L))

            assertThat(
                server.publishPlayback(
                    "session-1",
                    PlaybackState(
                        status = PlaybackStatus.PLAYING,
                        positionMs = 1_500L,
                        durationMs = 60_000L,
                    ),
                ),
            ).isTrue()
            assertThat(
                waitUntil {
                    events.any { it is CastEvent.PlaybackUpdate && it.state.positionMs == 1_500L }
                },
            ).isTrue()
            assertThat(server.sessionSnapshot("session-1")?.playback?.status).isEqualTo(PlaybackStatus.PLAYING)
            assertThat(client.sessionSnapshot()?.playback?.positionMs).isEqualTo(1_500L)

            assertThat(client.sendCommandViaWebSocket(CastCommand.Pause)).isTrue()
            assertThat(
                waitUntil {
                    listener.commands.any { it.command == CastCommand.Pause }
                },
            ).isTrue()
            assertThat(
                waitUntil {
                    events.any { it is CastEvent.CommandAck && it.sequence == 2L && it.success }
                },
            ).isTrue()

            assertThat(client.endSession()).isTrue()
            assertThat(
                waitUntil {
                    events.any { it is CastEvent.SessionEnded }
                },
            ).isTrue()
            assertThat(server.sessionSnapshot("session-1")).isNull()
            assertThat(listener.ended).containsExactly("session-1")
        } finally {
            client.close()
            server.close()
        }
    }

    @Test
    fun rejectsUnauthorizedToken() {
        val server = CastControlServer(authToken = "good", bindAddress = "127.0.0.1").start()
        val client = CastControlClient(server.baseUrl, "bad")
        try {
            val result = runCatching { client.createSession(request()) }
            assertThat(result.exceptionOrNull()).isInstanceOf(IOException::class.java)
            assertThat(result.exceptionOrNull()?.message).contains("HTTP 401")
            assertThat(server.activeSessions()).isEmpty()
        } finally {
            client.close()
            server.close()
        }
    }

    @Test
    fun supportsMultipleSessionsAndEndsesIndividually() {
        val server = CastControlServer(authToken = "token", bindAddress = "127.0.0.1").start()
        val first = CastControlClient(server.baseUrl, "token")
        val second = CastControlClient(server.baseUrl, "token")
        try {
            first.createSession(request(sessionId = "one"))
            second.createSession(request(sessionId = "two"))
            assertThat(server.activeSessions().map { it.sessionId }).containsExactly("one", "two")
            assertThat(server.publishPlayback("missing", PlaybackState())).isFalse()
            assertThat(server.endSession("missing")).isFalse()
            assertThat(first.endSession()).isTrue()
            assertThat(server.activeSessions().map { it.sessionId }).containsExactly("two")
            assertThat(server.endSession("two")).isTrue()
            assertThat(server.activeSessions()).isEmpty()
        } finally {
            first.close()
            second.close()
            server.close()
        }
    }

    private fun waitUntil(
        timeoutMillis: Long = 3_000L,
        condition: () -> Boolean,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(20L)
        }
        return condition()
    }
}
