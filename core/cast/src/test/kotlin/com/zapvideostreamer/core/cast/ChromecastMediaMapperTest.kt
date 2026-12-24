package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.playlist.HlsPlaylistInfo
import com.zapvideostreamer.core.playlist.MediaOrigin
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.playlist.PlaylistKind
import org.junit.Test

class ChromecastMediaMapperTest {
    private fun stream(
        url: String = "https://cdn.example/video/movie.mp4",
        type: MediaStreamType = MediaStreamType.PROGRESSIVE,
        headers: Map<String, String> = emptyMap(),
        cookies: String? = null,
        userAgent: String? = null,
        referer: String? = null,
        mimeType: String? = null,
        title: String? = "Example",
        poster: String? = null,
        hls: HlsPlaylistInfo? = null,
    ) = MediaStream(
        id = "media-1",
        url = url,
        pageUrl = "https://page.example/",
        type = type,
        origin = MediaOrigin.NETWORK,
        title = title,
        mimeType = mimeType,
        posterUrl = poster,
        headers = headers,
        cookies = cookies,
        userAgent = userAgent,
        referer = referer,
        hls = hls,
    )

    @Test
    fun mapsPublicProgressiveStreamToDefaultMediaReceiver() {
        val plan =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/video/movie.mp4",
                    poster = "https://cdn.example/poster.jpg",
                ),
            )

        assertThat(plan.isSupported).isTrue()
        assertThat(plan.receiverKind).isEqualTo(ChromecastReceiverKind.DEFAULT_MEDIA_RECEIVER)
        assertThat(plan.appId).isEqualTo(ChromecastMediaMapper.DEFAULT_MEDIA_RECEIVER_APP_ID)
        assertThat(plan.contentUrl).isEqualTo("https://cdn.example/video/movie.mp4")
        assertThat(plan.contentType).isEqualTo("video/mp4")
        assertThat(plan.streamType).isEqualTo(CastStreamType.BUFFERED)
        assertThat(plan.title).isEqualTo("Example")
        assertThat(plan.posterUrl).isEqualTo("https://cdn.example/poster.jpg")
        assertThat(plan.usesProxy).isFalse()
    }

    @Test
    fun mapsHlsAndLiveStreamsAndAudioTypes() {
        val hls =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/live/channel.m3u8",
                    type = MediaStreamType.HLS,
                    hls = HlsPlaylistInfo(kind = PlaylistKind.MEDIA, isLive = true),
                ),
            )
        assertThat(hls.contentType).isEqualTo("application/vnd.apple.mpegurl")
        assertThat(hls.streamType).isEqualTo(CastStreamType.LIVE)

        val audio =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/audio/song.mp3",
                    type = MediaStreamType.AUDIO,
                ),
            )
        assertThat(audio.contentType).isEqualTo("audio/mpeg")

        val webm =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/video/clip.webm",
                    type = MediaStreamType.PROGRESSIVE,
                ),
            )
        assertThat(webm.contentType).isEqualTo("video/webm")
    }

    @Test
    fun usesProxyWhenHeadersCookiesOrRefererArePresent() {
        val registrations = mutableListOf<String>()
        val proxyUrl = "http://192.168.1.10:8080/s/token/r/route"
        val plan =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/live/stream.m3u8",
                    type = MediaStreamType.HLS,
                    headers = mapOf("X-Test" to "1"),
                    cookies = "sid=abc",
                    userAgent = "UA",
                    referer = "https://page.example/",
                ),
                proxyRegistrar = { media ->
                    registrations += media.url
                    proxyUrl
                },
            )
        assertThat(plan.isSupported).isTrue()
        assertThat(plan.usesProxy).isTrue()
        assertThat(plan.contentUrl).isEqualTo(proxyUrl)
        assertThat(registrations).containsExactly("https://cdn.example/live/stream.m3u8")

        val noProxy =
            ChromecastMediaMapper.plan(
                stream(cookies = "sid=abc"),
                proxyRegistrar = { null },
            )
        assertThat(noProxy.isSupported).isFalse()
        assertThat(noProxy.unsupportedReason).contains("Proxy")
    }

    @Test
    fun dashRequiresCustomReceiverUnlessCastConnect() {
        val dash = stream(url = "https://cdn.example/dash/manifest.mpd", type = MediaStreamType.DASH)
        val defaultPlan = ChromecastMediaMapper.plan(dash)
        assertThat(defaultPlan.isSupported).isFalse()
        assertThat(defaultPlan.unsupportedReason).contains("DASH")

        val customPlan =
            ChromecastMediaMapper.plan(
                dash,
                ChromecastOptions(
                    receiverApplicationId = "CUSTOM_APP_ID",
                ),
            )
        assertThat(customPlan.isSupported).isTrue()
        assertThat(customPlan.receiverKind).isEqualTo(ChromecastReceiverKind.CUSTOM_CAF_RECEIVER)
        assertThat(customPlan.appId).isEqualTo("CUSTOM_APP_ID")
        assertThat(customPlan.contentType).isEqualTo("application/dash+xml")
    }

    @Test
    fun castConnectPlanSendsHeadersInCustomRequestDataWithoutProxy() {
        val plan =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/dash/manifest.mpd",
                    type = MediaStreamType.DASH,
                    headers = mapOf("X-Custom" to "1"),
                    cookies = "sid=abc",
                    userAgent = "TestUA",
                    referer = "https://page.example/",
                ),
                ChromecastOptions(
                    receiverApplicationId = "CAST_CONNECT_ID",
                    castConnectAppId = "CAST_CONNECT_ID",
                ),
            )

        assertThat(plan.isSupported).isTrue()
        assertThat(plan.receiverKind).isEqualTo(ChromecastReceiverKind.CAST_CONNECT)
        assertThat(plan.contentUrl).isEqualTo("https://cdn.example/dash/manifest.mpd")
        assertThat(plan.usesProxy).isFalse()
        assertThat(plan.requestHeaders).containsEntry("X-Custom", "1")
        assertThat(plan.requestHeaders).containsEntry("Cookie", "sid=abc")
        assertThat(plan.requestHeaders).containsEntry("User-Agent", "TestUA")
        assertThat(plan.requestHeaders).containsEntry("Referer", "https://page.example/")
    }

    @Test
    fun rejectsUnplayableAndUnsupportedTypes() {
        assertThat(ChromecastMediaMapper.plan(stream(url = "blob:https://page.example/1")).isSupported).isFalse()
        assertThat(ChromecastMediaMapper.plan(stream(url = "")).isSupported).isFalse()
        assertThat(
            ChromecastMediaMapper.plan(
                stream(url = "https://cdn.example/subs/en.vtt", type = MediaStreamType.SUBTITLE),
            ).isSupported,
        ).isFalse()
    }

    @Test
    fun infersContentTypeForUnknownStreamTypes() {
        val plan =
            ChromecastMediaMapper.plan(
                stream(
                    url = "https://cdn.example/stream/manifest.m3u8",
                    type = MediaStreamType.UNKNOWN,
                ),
            )
        assertThat(plan.isSupported).isTrue()
        assertThat(plan.contentType).isEqualTo("application/vnd.apple.mpegurl")
    }
}
