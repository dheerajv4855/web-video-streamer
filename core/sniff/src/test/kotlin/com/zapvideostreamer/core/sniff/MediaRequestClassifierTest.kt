package com.zapvideostreamer.core.sniff

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.playlist.MediaStreamType
import org.junit.Test

class MediaRequestClassifierTest {
    @Test
    fun classifiesByExtension() {
        assertThat(MediaRequestClassifier.classify("https://cdn.example/live/master.m3u8?token=1")?.type)
            .isEqualTo(MediaStreamType.HLS)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/vod/playlist.m3u")?.type)
            .isEqualTo(MediaStreamType.HLS)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/dash/manifest.mpd")?.type)
            .isEqualTo(MediaStreamType.DASH)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/video/movie.mp4")?.type)
            .isEqualTo(MediaStreamType.PROGRESSIVE)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/video/clip.webm")?.type)
            .isEqualTo(MediaStreamType.PROGRESSIVE)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/audio/song.mp3")?.type)
            .isEqualTo(MediaStreamType.AUDIO)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/audio/track.m4a")?.type)
            .isEqualTo(MediaStreamType.AUDIO)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/subs/en.vtt")?.type)
            .isEqualTo(MediaStreamType.SUBTITLE)
        assertThat(MediaRequestClassifier.classify("https://cdn.example/subs/en.srt")?.type)
            .isEqualTo(MediaStreamType.SUBTITLE)
    }

    @Test
    fun classifiesByContentType() {
        assertThat(
            MediaRequestClassifier.classify("https://cdn.example/play", "application/vnd.apple.mpegurl")?.type,
        ).isEqualTo(MediaStreamType.HLS)
        assertThat(
            MediaRequestClassifier.classify("https://cdn.example/play", "application/x-mpegURL; charset=utf-8")?.type,
        ).isEqualTo(MediaStreamType.HLS)
        assertThat(
            MediaRequestClassifier.classify("https://cdn.example/play", "application/dash+xml")?.type,
        ).isEqualTo(MediaStreamType.DASH)
        assertThat(
            MediaRequestClassifier.classify("https://cdn.example/play", "video/mp4")?.type,
        ).isEqualTo(MediaStreamType.PROGRESSIVE)
        assertThat(
            MediaRequestClassifier.classify("https://cdn.example/play", "audio/mpeg")?.type,
        ).isEqualTo(MediaStreamType.AUDIO)
        assertThat(
            MediaRequestClassifier.classify("https://cdn.example/play", "text/vtt")?.type,
        ).isEqualTo(MediaStreamType.SUBTITLE)
    }

    @Test
    fun ignoresSegmentsAndNonMediaRequests() {
        val ts = MediaRequestClassifier.classify("https://cdn.example/hls/seg-001.ts")
        assertThat(ts?.isSegment).isTrue()
        assertThat(ts?.type).isEqualTo(MediaStreamType.HLS)
        val m4s = MediaRequestClassifier.classify("https://cdn.example/dash/seg-001.m4s")
        assertThat(m4s?.isSegment).isTrue()
        assertThat(m4s?.type).isEqualTo(MediaStreamType.DASH)

        assertThat(MediaRequestClassifier.classify("https://cdn.example/app.js")).isNull()
        assertThat(MediaRequestClassifier.classify("https://cdn.example/page.html")).isNull()
        assertThat(MediaRequestClassifier.classify("https://cdn.example/style.css")).isNull()
        assertThat(MediaRequestClassifier.classify("https://cdn.example/data.bin", "application/octet-stream")).isNull()
    }

    @Test
    fun fallsBackToAcceptHeaderAndExtensionOrder() {
        val accept = "application/vnd.apple.mpegurl,application/x-mpegURL,*/*"
        assertThat(MediaRequestClassifier.classify("https://cdn.example/stream", accept = accept)?.type)
            .isEqualTo(MediaStreamType.HLS)
        assertThat(
            MediaRequestClassifier.classify(
                "https://cdn.example/stream.m3u8",
                contentType = "application/octet-stream",
            )?.type,
        ).isEqualTo(MediaStreamType.HLS)
    }

    @Test
    fun detectsLikelyMediaUrls() {
        assertThat(MediaRequestClassifier.isLikelyMediaUrl("https://cdn.example/a.m3u8?x=1")).isTrue()
        assertThat(MediaRequestClassifier.isLikelyMediaUrl("https://cdn.example/a.mp4")).isTrue()
        assertThat(MediaRequestClassifier.isLikelyMediaUrl("https://cdn.example/a.vtt")).isTrue()
        assertThat(MediaRequestClassifier.isLikelyMediaUrl("https://cdn.example/a.json")).isFalse()
        assertThat(MediaRequestClassifier.isLikelyMediaUrl("https://cdn.example/noextension")).isFalse()
    }
}
