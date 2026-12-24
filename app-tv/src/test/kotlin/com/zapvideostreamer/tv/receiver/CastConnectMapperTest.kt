package com.zapvideostreamer.tv.receiver

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.cast.CastCommand
import com.zapvideostreamer.core.cast.CastSubtitleTrack
import com.zapvideostreamer.core.playlist.MediaStreamType
import org.json.JSONObject
import org.junit.Test

class CastConnectMapperTest {
    @Test
    fun classifiesMediaTypesFromContentTypeAndUrl() {
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/live.m3u8", null))
            .isEqualTo(MediaStreamType.HLS)
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/play", "application/x-mpegURL"))
            .isEqualTo(MediaStreamType.HLS)
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/manifest.mpd", null))
            .isEqualTo(MediaStreamType.DASH)
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/play", "application/dash+xml"))
            .isEqualTo(MediaStreamType.DASH)
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/stream", "audio/mpeg"))
            .isEqualTo(MediaStreamType.AUDIO)
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/movie.mp4", null))
            .isEqualTo(MediaStreamType.PROGRESSIVE)
        assertThat(CastConnectMapper.classifyMediaType("https://cdn.example/unknown", "application/octet-stream"))
            .isEqualTo(MediaStreamType.UNKNOWN)
    }

    @Test
    fun parsesNestedAndFlatHeaderCustomData() {
        val nested = JSONObject().put("headers", JSONObject().put("Referer", "https://page/").put("X-Test", "1"))
        assertThat(CastConnectMapper.parseHeaders(nested))
            .containsExactly("Referer", "https://page/", "X-Test", "1")

        val flat = JSONObject().put("Cookie", "sid=abc").put("User-Agent", "UA").put("ignored", 5)
        assertThat(CastConnectMapper.parseHeaders(flat))
            .containsExactly("Cookie", "sid=abc", "User-Agent", "UA")
        assertThat(CastConnectMapper.parseHeaders(null)).isEmpty()
    }

    @Test
    fun buildsSessionRequestWithHeadersAndSubtitles() {
        val request =
            CastConnectMapper.buildSessionRequest(
                contentUrl = "https://cdn.example/dash/manifest.mpd",
                contentType = "application/dash+xml",
                title = "TV Stream",
                headers = mapOf("X-Test" to "1"),
                subtitles =
                    listOf(
                        CastSubtitleTrack(
                            url = "https://cdn.example/subs/en.vtt",
                            label = "English",
                            language = "en",
                            mimeType = "text/vtt",
                        ),
                    ),
                durationMs = 60_000L,
                startPositionMs = 5_000L,
                autoplay = false,
                sessionId = "session-1",
                itemId = "item-1",
            )

        assertThat(request.sessionId).isEqualTo("session-1")
        assertThat(request.autoplay).isFalse()
        assertThat(request.startPositionMs).isEqualTo(5_000L)
        assertThat(request.media.id).isEqualTo("item-1")
        assertThat(request.media.url).isEqualTo("https://cdn.example/dash/manifest.mpd")
        assertThat(request.media.title).isEqualTo("TV Stream")
        assertThat(request.media.headers).containsEntry("X-Test", "1")
        assertThat(request.media.durationMs).isEqualTo(60_000L)
        assertThat(request.media.subtitles).hasSize(1)
        assertThat(request.queue).containsExactly(request.media)
    }

    @Test
    fun mapsSeekAndPlaybackRateCommands() {
        assertThat(CastConnectMapper.seekCommand(1_500L)).isEqualTo(CastCommand.Seek(1_500L))
        assertThat(CastConnectMapper.seekCommand(-5L)).isEqualTo(CastCommand.Seek(0L))
        assertThat(CastConnectMapper.seekCommand(null)).isNull()
        assertThat(CastConnectMapper.playbackRateCommand(1.5)).isEqualTo(CastCommand.SetPlaybackRate(1.5f))
        assertThat(CastConnectMapper.playbackRateCommand(9.0)).isEqualTo(CastCommand.SetPlaybackRate(4f))
        assertThat(CastConnectMapper.playbackRateCommand(null)).isNull()
    }
}
