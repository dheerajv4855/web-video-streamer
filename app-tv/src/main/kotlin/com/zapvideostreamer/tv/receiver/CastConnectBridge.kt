package com.zapvideostreamer.tv.receiver

import android.content.Context
import android.content.Intent
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.MediaTrack
import com.google.android.gms.cast.RequestData
import com.google.android.gms.cast.tv.CastReceiverContext
import com.google.android.gms.cast.tv.media.MediaCommandCallback
import com.google.android.gms.cast.tv.media.MediaLoadCommandCallback
import com.google.android.gms.cast.tv.media.MediaManager
import com.google.android.gms.cast.tv.media.SeekRequestData
import com.google.android.gms.cast.tv.media.SetPlaybackRateRequestData
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.zapvideostreamer.core.cast.CastCommand
import com.zapvideostreamer.core.cast.CastSubtitleTrack
import com.zapvideostreamer.core.cast.PlaybackState
import com.zapvideostreamer.core.cast.PlaybackStatus
import com.zapvideostreamer.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

private fun ignoreErrors(block: () -> Unit) {
    val result = runCatching(block)
    if (result.isFailure) return
}

@Suppress("TooManyFunctions", "LongMethod", "ReturnCount")
class CastConnectBridge private constructor(
    context: Context,
    private val runtime: TvReceiverRuntime,
) : AutoCloseable {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var receiverContext: CastReceiverContext? = null
    private var mediaManager: MediaManager? = null
    private var started = false

    init {
        start()
    }

    fun start() {
        if (started) return
        val appId = appContext.getString(R.string.cast_connect_app_id)
        if (appId.isBlank() || appId.startsWith(PLACEHOLDER_PREFIX)) return
        val context =
            runCatching {
                CastReceiverContext.initInstance(appContext)
                CastReceiverContext.getInstance()
            }.getOrNull() ?: return
        receiverContext = context
        val manager = context.mediaManager
        mediaManager = manager
        manager.setMediaLoadCommandCallback(loadCallback)
        manager.setMediaCommandCallback(commandCallback)
        context.start()
        started = true
        scope.launch {
            runtime.playback.collect { state -> updateMediaStatus(state) }
        }
    }

    fun handleIntent(intent: Intent?): Boolean {
        val manager = mediaManager ?: return false
        if (intent == null) return false
        return runCatching { manager.onNewIntent(intent) }.getOrDefault(false)
    }

    override fun close() {
        scope.cancel()
        ignoreErrors { receiverContext?.stop() }
        receiverContext = null
        mediaManager = null
        started = false
    }

    private val loadCallback =
        object : MediaLoadCommandCallback() {
            override fun onLoad(
                senderId: String?,
                request: MediaLoadRequestData,
            ): Task<MediaLoadRequestData> =
                runCatching {
                    val mediaInfo = request.mediaInfo ?: throw IllegalArgumentException("Missing media info")
                    val contentUrl =
                        mediaInfo.contentId?.takeIf { it.isNotBlank() }
                            ?: throw IllegalArgumentException("Missing content URL")
                    val headers = CastConnectMapper.parseHeaders(mediaInfo.customData)
                    val subtitles =
                        mediaInfo.mediaTracks.orEmpty()
                            .filter { it.type == MediaTrack.TYPE_TEXT }
                            .mapNotNull { track ->
                                val url =
                                    track.contentId?.takeIf { it.isNotBlank() }
                                        ?: return@mapNotNull null
                                CastSubtitleTrack(
                                    url = url,
                                    label = track.name,
                                    language = track.language,
                                    mimeType = track.contentType,
                                )
                            }
                    val title =
                        mediaInfo.metadata?.getString(MediaMetadata.KEY_TITLE)?.takeIf { it.isNotBlank() }
                            ?: mediaInfo.contentId
                    val sessionRequest =
                        CastConnectMapper.buildSessionRequest(
                            contentUrl = contentUrl,
                            contentType = mediaInfo.contentType,
                            title = title,
                            headers = headers,
                            subtitles = subtitles,
                            durationMs = mediaInfo.streamDuration.takeIf { it > 0L },
                            startPositionMs = request.currentTime.takeIf { it > 0L } ?: 0L,
                            autoplay = request.autoplay ?: true,
                            sessionId = "cast-connect-${UUID.randomUUID()}",
                            itemId = "cast-connect-${UUID.randomUUID()}",
                        )
                    mediaManager?.setDataFromLoad(request)
                    runtime.startExternalSession(sessionRequest)
                    request
                }.fold(
                    onSuccess = { Tasks.forResult(it) },
                    onFailure = { Tasks.forException(it as? Exception ?: Exception(it)) },
                )
        }

    private val commandCallback =
        object : MediaCommandCallback() {
            override fun onPlay(
                senderId: String?,
                request: RequestData,
            ): Task<Void> {
                runtime.dispatchCommand(CastCommand.Play())
                return Tasks.forResult(null)
            }

            override fun onPause(
                senderId: String?,
                request: RequestData,
            ): Task<Void> {
                runtime.dispatchCommand(CastCommand.Pause)
                return Tasks.forResult(null)
            }

            override fun onStop(
                senderId: String?,
                request: RequestData,
            ): Task<Void> {
                runtime.dispatchCommand(CastCommand.Stop)
                return Tasks.forResult(null)
            }

            override fun onPlayAgain(
                senderId: String?,
                request: RequestData,
            ): Task<Void> {
                runtime.dispatchCommand(CastCommand.Play())
                return Tasks.forResult(null)
            }

            override fun onSeek(
                senderId: String?,
                data: SeekRequestData,
            ): Task<Void> {
                CastConnectMapper.seekCommand(data.currentTime)?.let(runtime::dispatchCommand)
                return Tasks.forResult(null)
            }

            override fun onSetPlaybackRate(
                senderId: String?,
                data: SetPlaybackRateRequestData,
            ): Task<Void> {
                CastConnectMapper.playbackRateCommand(data.playbackRate)?.let(runtime::dispatchCommand)
                return Tasks.forResult(null)
            }
        }

    private fun updateMediaStatus(state: PlaybackState) {
        val manager = mediaManager ?: return
        val modifier = manager.mediaStatusModifier
        modifier.setPlayerState(mapPlayerState(state.status))
        modifier.setStreamPosition(state.positionMs)
        modifier.setPlaybackRate(state.playbackRate.toDouble())
        ignoreErrors { manager.broadcastMediaStatus() }
    }

    private fun mapPlayerState(status: PlaybackStatus): Int =
        when (status) {
            PlaybackStatus.PLAYING -> MediaStatus.PLAYER_STATE_PLAYING
            PlaybackStatus.PAUSED -> MediaStatus.PLAYER_STATE_PAUSED
            PlaybackStatus.BUFFERING -> MediaStatus.PLAYER_STATE_BUFFERING
            PlaybackStatus.IDLE, PlaybackStatus.ENDED, PlaybackStatus.ERROR -> MediaStatus.PLAYER_STATE_IDLE
        }

    companion object {
        private const val PLACEHOLDER_PREFIX = "REPLACE"

        @Volatile
        private var instance: CastConnectBridge? = null

        fun get(context: Context): CastConnectBridge =
            instance ?: synchronized(this) {
                instance
                    ?: CastConnectBridge(context, TvReceiverRuntime.get(context)).also { instance = it }
            }
    }
}
