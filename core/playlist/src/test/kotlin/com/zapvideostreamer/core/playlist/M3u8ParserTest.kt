package com.zapvideostreamer.core.playlist

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class M3u8ParserTest {
    @Test
    fun parsesMasterPlaylistVariantsAndRenditions() {
        val content =
            """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,URI="audio/en.m3u8"
            #EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID="subs",NAME="English",LANGUAGE="en",DEFAULT=YES,AUTOSELECT=YES,URI="subs/en.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1280000,AVERAGE-BANDWIDTH=1000000,RESOLUTION=1280x720,FRAME-RATE=30.000,CODECS="avc1.4d401f,mp4a.40.2",AUDIO="aud",SUBTITLES="subs"
            video/720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2560000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2",AUDIO="aud"
            video/1080p/index.m3u8
            """.trimIndent()

        val playlist = M3u8Parser.parse(content, "https://cdn.example/stream/master.m3u8")

        assertThat(playlist.kind).isEqualTo(PlaylistKind.MASTER)
        assertThat(playlist.version).isEqualTo(3)
        assertThat(playlist.variants).hasSize(2)
        val low = playlist.variants.first()
        assertThat(low.uri).isEqualTo("https://cdn.example/stream/video/720p/index.m3u8")
        assertThat(low.bandwidth).isEqualTo(1_280_000L)
        assertThat(low.averageBandwidth).isEqualTo(1_000_000L)
        assertThat(low.width).isEqualTo(1280)
        assertThat(low.height).isEqualTo(720)
        assertThat(low.frameRate).isEqualTo(30.0)
        assertThat(low.codecs).isEqualTo("avc1.4d401f,mp4a.40.2")
        assertThat(low.audioGroup).isEqualTo("aud")
        assertThat(low.subtitleGroup).isEqualTo("subs")
        assertThat(playlist.bestVariant()?.height).isEqualTo(1080)
        assertThat(playlist.audioRenditions).hasSize(1)
        assertThat(playlist.audioRenditions.first().uri).isEqualTo("https://cdn.example/stream/audio/en.m3u8")
        assertThat(playlist.subtitleRenditions).hasSize(1)
        assertThat(playlist.subtitleRenditions.first().language).isEqualTo("en")
        assertThat(playlist.isLive).isFalse()
    }

    @Test
    fun parsesMediaPlaylistSegmentsKeysAndDuration() {
        val content =
            """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-TARGETDURATION:6
            #EXT-X-MEDIA-SEQUENCE:42
            #EXT-X-PLAYLIST-TYPE:VOD
            #EXT-X-INDEPENDENT-SEGMENTS
            #EXT-X-KEY:METHOD=AES-128,URI="https://keys.example/key.bin",IV=0x1234
            #EXTINF:6.0,Segment 1
            seg-1.ts?sig=abc
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:4.5,
            seg-2.ts
            #EXT-X-ENDLIST
            """.trimIndent()

        val playlist = M3u8Parser.parse(content, "https://cdn.example/vod/index.m3u8")

        assertThat(playlist.kind).isEqualTo(PlaylistKind.MEDIA)
        assertThat(playlist.ended).isTrue()
        assertThat(playlist.isLive).isFalse()
        assertThat(playlist.targetDurationSeconds).isEqualTo(6)
        assertThat(playlist.mediaSequence).isEqualTo(42L)
        assertThat(playlist.playlistType).isEqualTo("VOD")
        assertThat(playlist.independentSegments).isTrue()
        assertThat(playlist.segments).hasSize(2)
        val first = playlist.segments[0]
        assertThat(first.uri).isEqualTo("https://cdn.example/vod/seg-1.ts?sig=abc")
        assertThat(first.durationSeconds).isEqualTo(6.0)
        assertThat(first.title).isEqualTo("Segment 1")
        assertThat(first.sequence).isEqualTo(42L)
        assertThat(first.key?.method).isEqualTo("AES-128")
        assertThat(first.key?.uri).isEqualTo("https://keys.example/key.bin")
        assertThat(first.key?.iv).isEqualTo("0x1234")
        val second = playlist.segments[1]
        assertThat(second.sequence).isEqualTo(43L)
        assertThat(second.key).isNull()
        assertThat(playlist.totalDurationSeconds).isEqualTo(10.5)
        assertThat(playlist.encryption.aes128).isTrue()
        assertThat(playlist.encryption.drm).isFalse()
        assertThat(playlist.encryption.isEncrypted).isTrue()
    }

    @Test
    fun detectsLiveMediaPlaylist() {
        val content =
            """
            #EXTM3U
            #EXT-X-TARGETDURATION:4
            #EXTINF:4.0,
            live-1.ts
            """.trimIndent()
        val playlist = M3u8Parser.parse(content, "https://live.example/channel/index.m3u8")
        assertThat(playlist.kind).isEqualTo(PlaylistKind.MEDIA)
        assertThat(playlist.isLive).isTrue()
        assertThat(playlist.segments).hasSize(1)
    }

    @Test
    fun flagsSampleAesAndFairplayAsDrm() {
        val content =
            """
            #EXTM3U
            #EXT-X-SESSION-KEY:METHOD=SAMPLE-AES,URI="skd://key",KEYFORMAT="com.apple.streamingkeydelivery",KEYFORMATVERSIONS="1"
            #EXT-X-STREAM-INF:BANDWIDTH=1000000
            low.m3u8
            """.trimIndent()
        val playlist = M3u8Parser.parse(content, "https://drm.example/master.m3u8")
        assertThat(playlist.encryption.isEncrypted).isTrue()
        assertThat(playlist.encryption.sampleAes).isTrue()
        assertThat(playlist.encryption.drm).isTrue()
        assertThat(playlist.encryption.keyFormats).containsExactly("com.apple.streamingkeydelivery")
        assertThat(playlist.encryption.keyUris).containsExactly("skd://key")
    }

    @Test
    fun parsesQuotedAttributesContainingCommas() {
        val attributes =
            M3u8Parser.parseAttributes(
                """BANDWIDTH=1280000,CODECS="avc1.4d401f,mp4a.40.2",RESOLUTION=1280x720""",
            )
        assertThat(attributes["BANDWIDTH"]).isEqualTo("1280000")
        assertThat(attributes["CODECS"]).isEqualTo("avc1.4d401f,mp4a.40.2")
        assertThat(attributes["RESOLUTION"]).isEqualTo("1280x720")
    }

    @Test
    fun resolvesRelativeUrisAndReturnsUnknownForEmptyPlaylist() {
        val media =
            """
            #EXTM3U
            #EXTINF:2.0,
            ../segments/a.ts
            """.trimIndent()
        val parsed = M3u8Parser.parse(media, "https://cdn.example/a/b/index.m3u8")
        assertThat(parsed.segments.first().uri).isEqualTo("https://cdn.example/a/segments/a.ts")
        assertThat(M3u8Parser.parse("#EXTM3U\n", "https://x.example/a.m3u8").kind)
            .isEqualTo(PlaylistKind.UNKNOWN)
    }
}
