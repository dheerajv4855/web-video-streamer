package com.zapvideostreamer.core.cast

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.playlist.MediaOrigin
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.playlist.MediaStreamType
import com.zapvideostreamer.core.proxy.LocalProxyServer
import com.zapvideostreamer.core.proxy.ProxyServerConfig
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CastSessionManagerTest {
    private fun stream(
        url: String = "https://cdn.example/live/master.m3u8",
        title: String = "Example Stream",
        type: MediaStreamType = MediaStreamType.HLS,
        headers: Map<String, String> = emptyMap(),
        cookies: String? = null,
    ) = MediaStream(
        id = "media-${title.hashCode()}",
        url = url,
        pageUrl = "https://page.example/watch",
        type = type,
        origin = MediaOrigin.NETWORK,
        title = title,
        headers = headers,
        cookies = cookies,
    )

    @Test
    fun directSessionUsesRawUrlAndHeaders() {
        val manager = CastSessionManager(clock = { 1234L }, idGenerator = { "session-1" })
        val session =
            manager.startSession(
                stream(headers = mapOf("Referer" to "https://page.example/")),
                receiverLabel = "Living Room TV",
            )

        assertThat(session.id).isEqualTo("session-1")
        assertThat(session.handoffMode).isEqualTo(HandoffMode.DIRECT)
        assertThat(session.media.url).isEqualTo("https://cdn.example/live/master.m3u8")
        assertThat(session.media.headers).containsEntry("Referer", "https://page.example/")
        assertThat(session.receiverLabel).isEqualTo("Living Room TV")
        assertThat(session.createdAtMillis).isEqualTo(1234L)
        assertThat(session.playback.status).isEqualTo(PlaybackStatus.BUFFERING)
        assertThat(manager.state.value?.id).isEqualTo("session-1")

        val request = manager.sessionRequest()!!
        assertThat(request.sessionId).isEqualTo("session-1")
        assertThat(request.handoffMode).isEqualTo(HandoffMode.DIRECT)
        assertThat(request.media.url).isEqualTo("https://cdn.example/live/master.m3u8")
        assertThat(request.queue).hasSize(1)
        assertThat(request.autoplay).isTrue()
    }

    @Test
    fun proxySessionRegistersStreamOnLocalProxyServer() {
        val proxy =
            LocalProxyServer(
                config =
                    ProxyServerConfig(
                        bindAddress = "127.0.0.1",
                        advertisedHost = "127.0.0.1",
                        token = "proxy-token",
                    ),
            ).start()
        try {
            val manager = CastSessionManager(proxyServerProvider = { proxy })
            val session = manager.startSession(stream(headers = mapOf("X-Auth" to "1"), cookies = "sid=abc"))

            assertThat(session.handoffMode).isEqualTo(HandoffMode.PROXY)
            assertThat(session.media.url).startsWith("http://127.0.0.1:${proxy.port}/s/proxy-token/r/")
            assertThat(session.media.headers).isEmpty()
            assertThat(manager.sessionRequest()?.handoffMode).isEqualTo(HandoffMode.PROXY)
        } finally {
            proxy.close()
        }
    }

    @Test
    fun startSessionRejectsUnplayableOrMissingProxy() {
        val manager = CastSessionManager()
        val blobFailure = runCatching { manager.startSession(stream(url = "blob:https://page.example/1")) }
        assertThat(blobFailure.exceptionOrNull()).isInstanceOf(IllegalArgumentException::class.java)

        val proxyFailure = runCatching { manager.startSession(stream(cookies = "sid=1")) }
        assertThat(proxyFailure.exceptionOrNull()).isInstanceOf(IllegalStateException::class.java)
        assertThat(manager.state.value).isNull()
    }

    @Test
    fun emitsTransportCommandsAndUpdatesPlaybackState() =
        runTest {
            val manager = CastSessionManager(idGenerator = { "session-1" })
            manager.startSession(stream())

            manager.commands.test {
                assertThat(manager.play()).isTrue()
                val play = awaitItem()
                assertThat(play.sessionId).isEqualTo("session-1")
                assertThat(play.sequence).isEqualTo(1L)
                assertThat(play.command).isEqualTo(CastCommand.Play(null))
                assertThat(manager.state.value?.playback?.status).isEqualTo(PlaybackStatus.PLAYING)

                assertThat(manager.seekTo(-10L)).isTrue()
                val seek = awaitItem()
                assertThat(seek.command).isEqualTo(CastCommand.Seek(0L))
                assertThat(seek.sequence).isEqualTo(2L)
                assertThat(manager.state.value?.playback?.positionMs).isEqualTo(0L)

                assertThat(manager.setVolume(2.5f)).isTrue()
                assertThat(awaitItem().command).isEqualTo(CastCommand.SetVolume(1f))
                assertThat(manager.state.value?.playback?.volume).isEqualTo(1f)

                assertThat(manager.setPlaybackRate(10f)).isTrue()
                assertThat(awaitItem().command).isEqualTo(CastCommand.SetPlaybackRate(4f))

                assertThat(manager.pause()).isTrue()
                assertThat(awaitItem().command).isEqualTo(CastCommand.Pause)
                assertThat(manager.state.value?.playback?.status).isEqualTo(PlaybackStatus.PAUSED)

                manager.updatePlayback(
                    PlaybackState(status = PlaybackStatus.PLAYING, positionMs = 5_000L, durationMs = 9_000L),
                )
                assertThat(manager.state.value?.playback?.positionMs).isEqualTo(5_000L)

                assertThat(manager.stopSession()).isTrue()
                assertThat(awaitItem().command).isEqualTo(CastCommand.Stop)
                assertThat(manager.state.value).isNull()
                assertThat(manager.stopSession()).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun queueEnqueueSelectNextPreviousAndRemove() =
        runTest {
            val manager = CastSessionManager()
            assertThat(manager.enqueue(stream(title = "No session"))).isNull()
            val first = manager.startSession(stream(url = "https://cdn.example/one.m3u8", title = "One"))
            val initialItem = first.queue.single()

            manager.commands.test {
                val second =
                    manager.enqueue(
                        stream(url = "https://cdn.example/two.mp4", title = "Two", type = MediaStreamType.PROGRESSIVE),
                    )!!
                val enqueueSecond = awaitItem()
                assertThat(enqueueSecond.command).isEqualTo(CastCommand.EnqueueMedia(second))
                val third = manager.enqueue(stream(url = "https://cdn.example/three.m3u8", title = "Three"))!!
                assertThat(awaitItem().command).isEqualTo(CastCommand.EnqueueMedia(third))
                assertThat(manager.state.value?.queue).hasSize(3)

                assertThat(manager.selectQueueItem(second.id)).isTrue()
                val loadSecond = awaitItem()
                assertThat(loadSecond.command)
                    .isEqualTo(CastCommand.LoadMedia(second, autoplay = true, startPositionMs = 0L))
                assertThat(manager.state.value?.currentItem?.id).isEqualTo(second.id)
                assertThat(manager.state.value?.queueIndex).isEqualTo(1)

                assertThat(manager.next()).isTrue()
                assertThat(awaitItem().command)
                    .isEqualTo(CastCommand.LoadMedia(third, autoplay = true, startPositionMs = 0L))
                assertThat(manager.currentItemId()).isEqualTo(third.id)
                assertThat(manager.next()).isFalse()

                assertThat(manager.previous()).isTrue()
                assertThat(awaitItem().command)
                    .isEqualTo(CastCommand.LoadMedia(second, autoplay = true, startPositionMs = 0L))

                assertThat(manager.removeFromQueue(second.id)).isFalse()
                assertThat(manager.removeFromQueue(third.id)).isTrue()
                assertThat(awaitItem().command).isEqualTo(CastCommand.RemoveQueueItem(third.id))
                assertThat(manager.state.value?.queue?.map { it.id }).containsExactly(initialItem.id, second.id)

                assertThat(manager.selectQueueItem("missing")).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun clearingSessionFromReceiverDoesNotEmitStop() =
        runTest {
            val manager = CastSessionManager(idGenerator = { "session-1" })
            manager.startSession(stream())
            manager.clearSessionFromReceiver("other-session")
            assertThat(manager.state.value).isNotNull()
            manager.clearSessionFromReceiver("session-1")
            assertThat(manager.state.value).isNull()
        }

    private fun CastSessionManager.currentItemId(): String? = state.value?.currentItem?.id
}
