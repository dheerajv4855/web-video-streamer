package com.zapvideostreamer.core.sniff

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.playlist.MediaOrigin
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.playlist.PlaylistKind
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MediaSnifferTest {
    private var now = 1_000L

    private fun newSniffer(
        fetcher: ManifestFetcher? = null,
        requestFilter: (String, String) -> Boolean = { _, _ -> true },
    ): MediaSniffer =
        MediaSniffer(
            manifestFetcher = fetcher,
            requestFilter = requestFilter,
            cookieProvider = { url -> "sid=abc; theme=dark".takeIf { url.contains("cdn.example") } },
            userAgentProvider = { "TestUA/1.0" },
            clock = { now },
        )

    @Test
    fun networkRequestCreatesStreamWithCapturedContext() {
        val sniffer = newSniffer()
        val stream =
            sniffer.onNetworkRequest(
                MediaRequestInfo(
                    url = "https://cdn.example/video/master.m3u8?token=1",
                    pageUrl = "https://news.example/watch",
                    headers =
                        mapOf(
                            "Referer" to "https://news.example/watch?episode=1",
                            "User-Agent" to "Mozilla/5.0",
                            "X-Custom" to "yes",
                        ),
                ),
            )

        assertThat(stream).isNotNull()
        assertThat(stream!!.url).isEqualTo("https://cdn.example/video/master.m3u8?token=1")
        assertThat(stream.type).isEqualTo(MediaStreamType.HLS)
        assertThat(stream.origin).isEqualTo(MediaOrigin.NETWORK)
        assertThat(stream.headers["X-Custom"]).isEqualTo("yes")
        assertThat(stream.cookies).isEqualTo("sid=abc; theme=dark")
        assertThat(stream.userAgent).isEqualTo("Mozilla/5.0")
        assertThat(stream.referer).isEqualTo("https://news.example/watch?episode=1")
        assertThat(stream.detectedAtMillis).isEqualTo(1_000L)
        assertThat(sniffer.streams.value).hasSize(1)
    }

    @Test
    fun filtersSegmentsNonMediaAndAdTrackerRequests() {
        val sniffer =
            newSniffer(
                requestFilter = { url, _ -> !url.contains("ads.example") },
            )
        assertThat(
            sniffer.onNetworkRequest(
                MediaRequestInfo("https://cdn.example/hls/seg-1.ts", "https://news.example/"),
            ),
        ).isNull()
        assertThat(
            sniffer.onNetworkRequest(
                MediaRequestInfo("https://cdn.example/dash/seg-1.m4s", "https://news.example/"),
            ),
        ).isNull()
        assertThat(
            sniffer.onNetworkRequest(
                MediaRequestInfo("https://cdn.example/app.js", "https://news.example/"),
            ),
        ).isNull()
        assertThat(
            sniffer.onNetworkRequest(
                MediaRequestInfo("https://ads.example/tracker.m3u8", "https://news.example/"),
            ),
        ).isNull()
        assertThat(sniffer.streams.value).isEmpty()
    }

    @Test
    fun usesContentTypeWhenExtensionIsUnknown() {
        val sniffer = newSniffer()
        val stream =
            sniffer.onNetworkRequest(
                MediaRequestInfo(
                    url = "https://cdn.example/player/play?id=1",
                    pageUrl = "https://news.example/",
                    contentType = "application/dash+xml",
                ),
            )
        assertThat(stream?.type).isEqualTo(MediaStreamType.DASH)
        assertThat(stream?.mimeType).isEqualTo("application/dash+xml")
    }

    @Test
    fun mergesDuplicateUrlsAcrossNetworkAndJsReports() {
        val sniffer = newSniffer()
        sniffer.onNetworkRequest(
            MediaRequestInfo(
                url = "https://cdn.example/video/stream.m3u8",
                pageUrl = "https://news.example/watch",
                headers = mapOf("X-Token" to "abc"),
            ),
        )
        val jsStream =
            sniffer.onJsReport(
                """
                {
                  "kind": "fetch",
                  "url": "https://cdn.example/video/stream.m3u8",
                  "method": "GET",
                  "headers": { "X-Playback": "1" },
                  "contentType": "application/vnd.apple.mpegurl",
                  "title": "Example News Stream"
                }
                """.trimIndent(),
                "https://news.example/watch",
            ).single()

        assertThat(sniffer.streams.value).hasSize(1)
        assertThat(jsStream.title).isEqualTo("Example News Stream")
        assertThat(jsStream.mimeType).isEqualTo("application/vnd.apple.mpegurl")
        assertThat(jsStream.headers).containsEntry("X-Token", "abc")
        assertThat(jsStream.headers).containsEntry("X-Playback", "1")
    }

    @Test
    fun jsVideoElementAndTrackReportsAddStreams() {
        val sniffer = newSniffer()
        now = 2_000L
        sniffer.onJsReport(
            """
            {
              "kind": "video",
              "src": "https://cdn.example/movie.mp4",
              "poster": "https://cdn.example/poster.jpg",
              "duration": 125.5,
              "title": "Big Buck Bunny"
            }
            """.trimIndent(),
            "https://news.example/watch",
        )
        now = 3_000L
        sniffer.onJsReport(
            """
            {
              "kind": "track",
              "src": "https://cdn.example/subs/en.vtt",
              "label": "English",
              "language": "en"
            }
            """.trimIndent(),
            "https://news.example/watch",
        )

        val streams = sniffer.streams.value
        assertThat(streams).hasSize(2)
        val video = streams.first { it.type == MediaStreamType.PROGRESSIVE }
        assertThat(video.origin).isEqualTo(MediaOrigin.VIDEO_ELEMENT)
        assertThat(video.title).isEqualTo("Big Buck Bunny")
        assertThat(video.posterUrl).isEqualTo("https://cdn.example/poster.jpg")
        assertThat(video.durationMs).isEqualTo(125_500L)
        val subtitle = streams.first { it.type == MediaStreamType.SUBTITLE }
        assertThat(subtitle.origin).isEqualTo(MediaOrigin.SUBTITLE_TRACK)
        assertThat(subtitle.title).isEqualTo("English")
    }

    @Test
    fun recoversUnderlyingManifestForBlobMediaSourceAndPlayer() {
        val sniffer = newSniffer()
        now = 10_000L
        sniffer.onJsReport(
            """
            {
              "kind": "video",
              "src": "blob:https://news.example/abc-123",
              "poster": "https://cdn.example/poster.jpg",
              "duration": 90.0,
              "title": "Live Channel"
            }
            """.trimIndent(),
            "https://news.example/watch",
        )
        now = 11_000L
        sniffer.onJsReport(
            """
            {
              "kind": "mediaSource",
              "blobUrl": "blob:https://news.example/abc-123",
              "mime": "video/mp4; codecs=\"avc1.42E01E\""
            }
            """.trimIndent(),
            "https://news.example/watch",
        )
        assertThat(sniffer.streams.value).isEmpty()

        now = 12_000L
        sniffer.onJsReport(
            """
            {
              "kind": "player",
              "player": "hls.js",
              "url": "https://cdn.example/live/channel.m3u8",
              "title": "Live Channel"
            }
            """.trimIndent(),
            "https://news.example/watch",
        )

        val streams = sniffer.streams.value
        assertThat(streams).hasSize(1)
        val stream = streams.single()
        assertThat(stream.url).isEqualTo("https://cdn.example/live/channel.m3u8")
        assertThat(stream.type).isEqualTo(MediaStreamType.HLS)
        assertThat(stream.origin).isEqualTo(MediaOrigin.PLAYER)
        assertThat(stream.player).isEqualTo("hls.js")
        assertThat(stream.blobUrl).isEqualTo("blob:https://news.example/abc-123")
        assertThat(stream.mimeType).contains("video/mp4")
        assertThat(stream.posterUrl).isEqualTo("https://cdn.example/poster.jpg")
        assertThat(stream.durationMs).isEqualTo(90_000L)
        assertThat(stream.title).isEqualTo("Live Channel")
    }

    @Test
    fun blobAfterManifestMergesIntoExistingStream() {
        val sniffer = newSniffer()
        sniffer.onJsReport(
            """
            {
              "kind": "xhr",
              "url": "https://cdn.example/dash/manifest.mpd",
              "title": "Dash Stream"
            }
            """.trimIndent(),
            "https://news.example/watch",
        )
        val stream =
            sniffer.onJsReport(
                """
                {
                  "kind": "mediaSource",
                  "blobUrl": "blob:https://news.example/dash-1",
                  "mime": "video/mp4; codecs=\"avc1.640028\"",
                  "player": "dash.js"
                }
                """.trimIndent(),
                "https://news.example/watch",
            ).single()

        assertThat(sniffer.streams.value).hasSize(1)
        assertThat(stream.type).isEqualTo(MediaStreamType.DASH)
        assertThat(stream.blobUrl).isEqualTo("blob:https://news.example/dash-1")
        assertThat(stream.player).isEqualTo("dash.js")
        assertThat(stream.mimeType).contains("avc1.640028")
    }

    @Test
    fun playerTypeInferenceForUnknownExtension() {
        val sniffer = newSniffer()
        val stream =
            sniffer.onJsReport(
                """
                {
                  "kind": "player",
                  "player": "dashjs",
                  "url": "https://cdn.example/stream/manifest"
                }
                """.trimIndent(),
                "https://news.example/watch",
            ).single()
        assertThat(stream.type).isEqualTo(MediaStreamType.DASH)
        assertThat(stream.origin).isEqualTo(MediaOrigin.PLAYER)
    }

    @Test
    fun jsReportsAreFilteredForAdsAndTrackers() {
        val sniffer = newSniffer(requestFilter = { url, _ -> !url.contains("ads.example") })
        val result =
            sniffer.onJsReport(
                """
                {
                  "kind": "fetch",
                  "url": "https://ads.example/tracker.m3u8",
                  "contentType": "application/vnd.apple.mpegurl"
                }
                """.trimIndent(),
                "https://news.example/watch",
            )
        assertThat(result).isEmpty()
        assertThat(sniffer.streams.value).isEmpty()
    }

    @Test
    fun inspectManifestParsesHlsMasterAndFlagsDrm() =
        runTest {
            val fetcher = FakeManifestFetcher()
            fetcher.handler = { url, _, _, _, _ ->
                ManifestFetchResult(
                    url = url,
                    contentType = "application/vnd.apple.mpegurl",
                    body =
                        """
                        #EXTM3U
                        #EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://key",KEYFORMAT="com.apple.streamingkeydelivery"
                        #EXT-X-STREAM-INF:BANDWIDTH=1500000,RESOLUTION=1280x720
                        video/720p.m3u8
                        """.trimIndent(),
                )
            }
            val sniffer = newSniffer(fetcher = fetcher)
            val stream =
                sniffer.onNetworkRequest(
                    MediaRequestInfo(
                        url = "https://cdn.example/master.m3u8",
                        pageUrl = "https://news.example/watch",
                        headers = mapOf("Referer" to "https://news.example/watch"),
                    ),
                )!!

            val inspected = sniffer.inspectManifest(stream.id)

            assertThat(inspected).isNotNull()
            assertThat(inspected!!.hls?.kind).isEqualTo(PlaylistKind.MASTER)
            assertThat(inspected.hls?.variants).hasSize(1)
            assertThat(inspected.hls?.variants?.first()?.uri)
                .isEqualTo("https://cdn.example/video/720p.m3u8")
            assertThat(inspected.encryption.isEncrypted).isTrue()
            assertThat(inspected.encryption.drm).isTrue()
            assertThat(inspected.encryption.sampleAes).isTrue()
            val call = fetcher.calls.single()
            assertThat(call.url).isEqualTo("https://cdn.example/master.m3u8")
            assertThat(call.cookies).isEqualTo("sid=abc; theme=dark")
            assertThat(call.userAgent).isEqualTo("TestUA/1.0")
            assertThat(call.referer).isEqualTo("https://news.example/watch")
            assertThat(call.headers["Referer"]).isEqualTo("https://news.example/watch")
        }

    @Test
    fun inspectManifestParsesDashAndFlagsProtection() =
        runTest {
            val fetcher = FakeManifestFetcher()
            fetcher.handler = { url, _, _, _, _ ->
                ManifestFetchResult(
                    url = url,
                    contentType = "application/dash+xml",
                    body =
                        """
                        <MPD type="static" mediaPresentationDuration="PT10M5S">
                          <Period>
                            <AdaptationSet mimeType="video/mp4">
                              <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/>
                              <Representation id="v1" bandwidth="2500000" width="1920" height="1080">
                                <SegmentTemplate media="seg-${'$'}Number${'$'}.m4s" initialization="init.mp4"/>
                              </Representation>
                            </AdaptationSet>
                          </Period>
                        </MPD>
                        """.trimIndent(),
                )
            }
            val sniffer = newSniffer(fetcher = fetcher)
            val stream =
                sniffer.onNetworkRequest(
                    MediaRequestInfo("https://cdn.example/manifest.mpd", "https://news.example/watch"),
                )!!

            val inspected = sniffer.inspectManifest(stream.id)

            assertThat(inspected).isNotNull()
            assertThat(inspected!!.type).isEqualTo(MediaStreamType.DASH)
            assertThat(inspected.dash?.representations).hasSize(1)
            assertThat(inspected.dash?.durationSeconds).isEqualTo(605.0)
            assertThat(inspected.durationMs).isEqualTo(605_000L)
            assertThat(inspected.encryption.isEncrypted).isTrue()
            assertThat(inspected.encryption.drm).isTrue()
        }

    @Test
    fun inspectManifestParsesHlsMediaPlaylistDurationAndAesKey() =
        runTest {
            val fetcher = FakeManifestFetcher()
            fetcher.handler = { url, _, _, _, _ ->
                ManifestFetchResult(
                    url = url,
                    contentType = "application/vnd.apple.mpegurl",
                    body =
                        """
                        #EXTM3U
                        #EXT-X-TARGETDURATION:6
                        #EXT-X-PLAYLIST-TYPE:VOD
                        #EXT-X-KEY:METHOD=AES-128,URI="https://keys.example/key.bin"
                        #EXTINF:6.0,
                        seg-1.ts
                        #EXTINF:4.0,
                        seg-2.ts
                        #EXT-X-ENDLIST
                        """.trimIndent(),
                )
            }
            val sniffer = newSniffer(fetcher = fetcher)
            val stream =
                sniffer.onJsReport(
                    """
                    {
                      "kind": "fetch",
                      "url": "https://cdn.example/stream",
                      "contentType": "application/vnd.apple.mpegurl"
                    }
                    """.trimIndent(),
                    "https://news.example/watch",
                ).single()

            val inspected = sniffer.inspectManifest(stream.id)

            assertThat(inspected!!.type).isEqualTo(MediaStreamType.HLS)
            assertThat(inspected.hls?.segments).hasSize(2)
            assertThat(inspected.durationMs).isEqualTo(10_000L)
            assertThat(inspected.encryption.aes128).isTrue()
            assertThat(inspected.encryption.drm).isFalse()
        }

    @Test
    fun inspectManifestReturnsNullWhenFetcherFails() =
        runTest {
            val fetcher = FakeManifestFetcher()
            fetcher.error = java.io.IOException("network down")
            val sniffer = newSniffer(fetcher = fetcher)
            val stream =
                sniffer.onNetworkRequest(
                    MediaRequestInfo("https://cdn.example/master.m3u8", "https://news.example/"),
                )!!

            assertThat(sniffer.inspectManifest(stream.id)).isNull()
            assertThat(sniffer.streams.value).hasSize(1)
        }

    @Test
    fun extractsAndConvertsSubtitleTracksToWebVtt() =
        runTest {
            val fetcher = FakeManifestFetcher()
            fetcher.handler = { url, _, _, _, _ ->
                ManifestFetchResult(
                    url = url,
                    contentType = "application/x-subrip",
                    body =
                        """
                        1
                        00:00:01,000 --> 00:00:02,000
                        Hello
                        """.trimIndent(),
                )
            }
            val sniffer = newSniffer(fetcher = fetcher)
            val subtitle =
                sniffer.onJsReport(
                    """
                    {
                      "kind": "track",
                      "src": "https://cdn.example/subs/en.srt",
                      "label": "English",
                      "language": "en"
                    }
                    """.trimIndent(),
                    "https://news.example/watch",
                ).single()

            val vtt = sniffer.extractSubtitleAsWebVtt(subtitle.id)

            assertThat(vtt).startsWith("WEBVTT")
            assertThat(vtt).contains("00:00:01.000 --> 00:00:02.000")
            assertThat(vtt).contains("Hello")
        }

    @Test
    fun removeAndClearStreams() {
        val sniffer = newSniffer()
        val first =
            sniffer.onNetworkRequest(
                MediaRequestInfo("https://cdn.example/one.m3u8", "https://news.example/"),
            )!!
        sniffer.onNetworkRequest(
            MediaRequestInfo("https://cdn.example/two.mp4", "https://news.example/"),
        )
        sniffer.removeStream(first.id)
        assertThat(sniffer.streams.value.map { it.url })
            .containsExactly("https://cdn.example/two.mp4")
        sniffer.clear()
        assertThat(sniffer.streams.value).isEmpty()
    }

    private class FakeManifestFetcher : ManifestFetcher {
        data class Call(
            val url: String,
            val headers: Map<String, String>,
            val cookies: String?,
            val userAgent: String?,
            val referer: String?,
        )

        val calls = mutableListOf<Call>()
        var error: Exception? = null
        var handler: (String, Map<String, String>, String?, String?, String?) -> ManifestFetchResult =
            { url, _, _, _, _ -> ManifestFetchResult(url, "", null) }

        override suspend fun fetch(
            url: String,
            headers: Map<String, String>,
            cookies: String?,
            userAgent: String?,
            referer: String?,
        ): ManifestFetchResult {
            calls += Call(url, headers, cookies, userAgent, referer)
            error?.let { throw it }
            return handler(url, headers, cookies, userAgent, referer)
        }
    }
}
