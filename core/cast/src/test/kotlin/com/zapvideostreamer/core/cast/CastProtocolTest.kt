package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CastProtocolTest {
    private val item =
        CastQueueItem(
            id = "item-1",
            title = "Example Stream",
            url = "https://cdn.example/live/master.m3u8",
            type = "HLS",
            headers = mapOf("Referer" to "https://page.example/", "X-Token" to "abc"),
            mimeType = "application/vnd.apple.mpegurl",
            thumbnailUrl = "https://cdn.example/poster.jpg",
            durationMs = 120_000L,
            subtitles =
                listOf(
                    CastSubtitleTrack(
                        url = "https://cdn.example/subs/en.vtt",
                        label = "English",
                        language = "en",
                        mimeType = "text/vtt",
                        isDefault = true,
                    ),
                ),
        )

    @Test
    fun roundTripsSessionRequestAndSnapshot() {
        val request =
            CastSessionRequest(
                sessionId = "session-1",
                media = item,
                handoffMode = HandoffMode.DIRECT,
                queue = listOf(item, item.copy(id = "item-2")),
                startPositionMs = 1500L,
                autoplay = false,
            )

        val decoded = CastJson.decodeSessionRequest(CastJson.encodeSessionRequest(request))

        assertThat(decoded).isEqualTo(request)
        assertThat(decoded.queue).hasSize(2)

        val snapshot =
            CastSessionSnapshot(
                sessionId = "session-1",
                media = item,
                handoffMode = HandoffMode.PROXY,
                queue = listOf(item),
                playback =
                    PlaybackState(
                        status = PlaybackStatus.PLAYING,
                        positionMs = 4200L,
                        durationMs = 9000L,
                        volume = 0.5f,
                    ),
                startPositionMs = 100L,
                autoplay = true,
                createdAtMillis = 999L,
            )
        val decodedSnapshot = CastJson.decodeSessionSnapshot(CastJson.encodeSessionSnapshot(snapshot))
        assertThat(decodedSnapshot).isEqualTo(snapshot)
    }

    @Test
    fun roundTripsAllCommandsAndEnvelopes() {
        val commands =
            listOf<CastCommand>(
                CastCommand.Play(),
                CastCommand.Play(500L),
                CastCommand.Pause,
                CastCommand.Seek(1234L),
                CastCommand.SetVolume(0.25f),
                CastCommand.SetPlaybackRate(1.5f),
                CastCommand.Stop,
                CastCommand.LoadMedia(item, autoplay = false, startPositionMs = 10L),
                CastCommand.EnqueueMedia(item),
                CastCommand.RemoveQueueItem("item-2"),
            )
        commands.forEach { command ->
            val decoded = CastJson.decodeCommand(CastJson.encodeCommand(command))
            assertThat(decoded).isEqualTo(command)
        }

        val envelope = CastCommandEnvelope("session-1", 7L, CastCommand.Seek(900L))
        assertThat(CastJson.decodeEnvelope(CastJson.encodeEnvelope(envelope))).isEqualTo(envelope)
    }

    @Test
    fun roundTripsAllEvents() {
        val events =
            listOf<CastEvent>(
                CastEvent.SessionReady("session-1", CastProtocol.VERSION),
                CastEvent.PlaybackUpdate("session-1", PlaybackState(status = PlaybackStatus.PAUSED, positionMs = 10L)),
                CastEvent.CommandAck("session-1", 3L, success = true),
                CastEvent.CommandAck("session-1", 4L, success = false, error = "boom"),
                CastEvent.SessionEnded("session-1", "done"),
                CastEvent.Error("bad event"),
            )
        events.forEach { event ->
            assertThat(CastJson.decodeEvent(CastJson.encodeEvent(event))).isEqualTo(event)
        }
    }

    @Test
    fun buildsProtocolPathsAndAuthChecks() {
        assertThat(CastProtocol.SESSIONS_PATH).isEqualTo("/api/v1/sessions")
        assertThat(CastProtocol.sessionPath("abc")).isEqualTo("/api/v1/sessions/abc")
        assertThat(CastProtocol.commandsPath("abc")).isEqualTo("/api/v1/sessions/abc/commands")
        assertThat(CastProtocol.eventsPath("abc")).isEqualTo("/api/v1/sessions/abc/events")
        assertThat(CastProtocol.isAuthorized("Bearer secret", "secret")).isTrue()
        assertThat(CastProtocol.isAuthorized("Bearer wrong", "secret")).isFalse()
        assertThat(CastProtocol.isAuthorized(null, "secret")).isFalse()
    }

    @Test
    fun rejectsUnknownJsonTypes() {
        assertThat(runCatching { CastJson.decodeCommand("""{"type":"unknown"}""") }.isFailure).isTrue()
        assertThat(runCatching { CastJson.decodeEvent("""{"type":"unknown"}""") }.isFailure).isTrue()
    }
}
