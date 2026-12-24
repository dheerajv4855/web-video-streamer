package com.zapvideostreamer.core.proxy

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HlsManifestRewriterTest {
    @Test
    fun rewritesVariantsRenditionsKeysMapsAndSegments() {
        val manifest =
            """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="aud",NAME="English",URI="audio/en.m3u8"
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=100000,URI="iframe/index.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=1000000,RESOLUTION=1280x720,AUDIO="aud"
            video/720p/index.m3u8
            #EXT-X-KEY:METHOD=AES-128,URI="keys/key.bin",IV=0x1
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            seg-1.ts
            #EXT-X-ENDLIST
            """.trimIndent()
        val calls = mutableListOf<Pair<HlsUriKind, String>>()

        val rewritten =
            HlsManifestRewriter.rewrite(
                manifestUrl = "https://cdn.example/hls/master.m3u8",
                content = manifest,
                rewriteUri = { kind, absoluteUrl ->
                    calls += kind to absoluteUrl
                    "http://proxy/r/${calls.size}"
                },
            )

        assertThat(calls).containsExactly(
            HlsUriKind.RENDITION to "https://cdn.example/hls/audio/en.m3u8",
            HlsUriKind.VARIANT to "https://cdn.example/hls/iframe/index.m3u8",
            HlsUriKind.VARIANT to "https://cdn.example/hls/video/720p/index.m3u8",
            HlsUriKind.KEY to "https://cdn.example/hls/keys/key.bin",
            HlsUriKind.MAP to "https://cdn.example/hls/init.mp4",
            HlsUriKind.SEGMENT to "https://cdn.example/hls/seg-1.ts",
        )
        assertThat(rewritten).contains("""URI="http://proxy/r/1"""")
        assertThat(rewritten).contains("""URI="http://proxy/r/2"""")
        assertThat(rewritten).contains("http://proxy/r/3")
        assertThat(rewritten).contains("""URI="http://proxy/r/4",IV=0x1""")
        assertThat(rewritten).contains("""URI="http://proxy/r/5"""")
        assertThat(rewritten).contains("http://proxy/r/6")
        assertThat(rewritten).contains("#EXTM3U")
        assertThat(rewritten).contains("#EXT-X-ENDLIST")
        assertThat(rewritten).doesNotContain("video/720p/index.m3u8")
    }

    @Test
    fun resolvesRelativeSegmentsInMediaPlaylist() {
        val media =
            """
            #EXTM3U
            #EXTINF:4.0,
            ../segments/a.ts?token=1
            #EXTINF:2.0,
            /absolute/b.ts
            """.trimIndent()
        val urls = mutableListOf<String>()
        HlsManifestRewriter.rewrite("https://cdn.example/a/b/index.m3u8", media) { _, url ->
            urls += url
            url
        }
        assertThat(urls).containsExactly(
            "https://cdn.example/a/segments/a.ts?token=1",
            "https://cdn.example/absolute/b.ts",
        ).inOrder()
    }
}
