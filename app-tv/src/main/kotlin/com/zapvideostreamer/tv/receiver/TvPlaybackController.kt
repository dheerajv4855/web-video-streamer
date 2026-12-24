package com.zapvideostreamer.tv.receiver

import android.content.Context
import android.media.MediaDrmException
import android.media.UnsupportedSchemeException
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSession
import androidx.media3.exoplayer.drm.UnsupportedDrmException
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.zapvideostreamer.core.cast.CastCommand
import com.zapvideostreamer.core.cast.CastQueueItem
import com.zapvideostreamer.core.cast.PlaybackState
import com.zapvideostreamer.core.cast.PlaybackStatus
import com.zapvideostreamer.tv.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

enum class TvPlaybackErrorKind {
    NETWORK,
    AUTH,
    DRM,
    GENERIC,
}

data class TvTextTrackOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val label: String,
    val language: String?,
    val selected: Boolean,
)

data class TvPlaybackState(
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val title: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long? = null,
    val bufferedMs: Long = 0L,
    val volume: Float = 1f,
    val playbackRate: Float = 1f,
    val isBuffering: Boolean = false,
    val videoWidth: Int? = null,
    val videoHeight: Int? = null,
    val queueSize: Int = 0,
    val textTracks: List<TvTextTrackOption> = emptyList(),
    val errorKind: TvPlaybackErrorKind? = null,
    val errorMessage: String? = null,
)

@OptIn(UnstableApi::class)
object TvPlaybackErrorClassifier {
    private val DRM_ERROR_CODES =
        setOf(
            PlaybackException.ERROR_CODE_DRM_UNSPECIFIED,
            PlaybackException.ERROR_CODE_DRM_SCHEME_UNSUPPORTED,
            PlaybackException.ERROR_CODE_DRM_PROVISIONING_FAILED,
            PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR,
            PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED,
            PlaybackException.ERROR_CODE_DRM_DISALLOWED_OPERATION,
            PlaybackException.ERROR_CODE_DRM_SYSTEM_ERROR,
            PlaybackException.ERROR_CODE_DRM_DEVICE_REVOKED,
            PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED,
        )

    @Suppress("ReturnCount")
    fun classify(
        errorCode: Int,
        causes: List<Throwable>,
    ): TvPlaybackErrorKind {
        val drmCode = errorCode in DRM_ERROR_CODES
        val drmCause =
            causes.any { cause ->
                cause is DrmSession.DrmSessionException ||
                    cause is UnsupportedDrmException ||
                    cause is MediaDrmException ||
                    cause is UnsupportedSchemeException
            }
        if (drmCode || drmCause) return TvPlaybackErrorKind.DRM
        val httpError = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        if (httpError?.responseCode == 401 || httpError?.responseCode == 403) {
            return TvPlaybackErrorKind.AUTH
        }
        val networkCode =
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
        val networkCause =
            causes.any { cause ->
                cause is UnknownHostException ||
                    cause is ConnectException ||
                    cause is NoRouteToHostException ||
                    cause is SocketTimeoutException
            }
        return if (networkCode || networkCause) TvPlaybackErrorKind.NETWORK else TvPlaybackErrorKind.GENERIC
    }
}

@OptIn(UnstableApi::class)
@Suppress("TooManyFunctions", "LongMethod", "CyclomaticComplexMethod")
class TvPlaybackController(
    private val context: Context,
    private val runtime: TvReceiverRuntime,
) : AutoCloseable {
    private val httpDataSourceFactory =
        DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(30_000)
    private val dataSourceFactory = DefaultDataSource.Factory(context, httpDataSourceFactory)
    private val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
    private val trackSelector = DefaultTrackSelector(context)
    private val loadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MILLIS,
                MAX_BUFFER_MILLIS,
                BUFFER_FOR_PLAYBACK_MILLIS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MILLIS,
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    private val liveConfiguration =
        MediaItem.LiveConfiguration.Builder()
            .setTargetOffsetMs(LIVE_TARGET_OFFSET_MILLIS)
            .build()
    val player: ExoPlayer =
        ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val subtitleLoader = SubtitleSidecarLoader(context)
    private val _state = MutableStateFlow(TvPlaybackState())
    val state: StateFlow<TvPlaybackState> = _state.asStateFlow()
    private val queue = mutableListOf<CastQueueItem>()
    private var currentItem: CastQueueItem? = null
    private var started = false

    private val listener =
        object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                updateStateFromPlayer()
                publishPlaybackNow()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updateStateFromPlayer()
                publishPlaybackNow()
            }

            override fun onTracksChanged(tracks: Tracks) {
                updateTextTracks(tracks)
                updateStateFromPlayer()
            }

            override fun onPlayerError(error: PlaybackException) {
                handlePlayerError(error)
            }
        }

    fun start() {
        if (started) return
        started = true
        player.addListener(listener)
        updateStateFromPlayer()
        scope.launch {
            runtime.session.filterNotNull().collect { session -> onSession(session) }
        }
        scope.launch {
            runtime.commands.collect { envelope -> handleCommand(envelope.command) }
        }
        scope.launch {
            while (isActive) {
                publishProgress()
                delay(PROGRESS_INTERVAL_MILLIS)
            }
        }
    }

    fun togglePlayPause() {
        if (player.isPlaying || player.playWhenReady) player.pause() else player.play()
    }

    fun seekBy(deltaMillis: Long) {
        seekTo(player.currentPosition + deltaMillis)
    }

    fun seekTo(positionMs: Long) {
        val duration = player.duration.takeIf { it > 0L && it != C.TIME_UNSET }
        val target = positionMs.coerceAtLeast(0L)
        player.seekTo(if (duration != null) target.coerceAtMost(duration) else target)
    }

    fun selectTextTrack(
        groupIndex: Int,
        trackIndex: Int,
    ) {
        val group = player.currentTracks.groups.getOrNull(groupIndex) ?: return
        if (group.type != C.TRACK_TYPE_TEXT) return
        val parameters =
            player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .addOverride(TrackSelectionOverride(group.mediaTrackGroup, trackIndex))
                .build()
        player.trackSelectionParameters = parameters
        updateTextTracks(player.currentTracks)
    }

    fun disableSubtitles() {
        val parameters =
            player.trackSelectionParameters
                .buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                .build()
        player.trackSelectionParameters = parameters
        updateTextTracks(player.currentTracks)
    }

    fun retry() {
        val item = currentItem ?: return
        val position = player.currentPosition.coerceAtLeast(0L)
        _state.value = _state.value.copy(errorKind = null, errorMessage = null)
        scope.launch { prepareItem(item, autoplay = true, startPositionMs = position) }
    }

    fun stopAndExit() {
        player.stop()
        runtime.endCurrentSession()
    }

    override fun close() {
        started = false
        scope.cancel()
        player.removeListener(listener)
        player.release()
    }

    private suspend fun onSession(session: ReceiverSession) {
        queue.clear()
        queue += session.request.queue
        prepareItem(
            item = session.request.media,
            autoplay = session.request.autoplay,
            startPositionMs = session.request.startPositionMs,
        )
    }

    private suspend fun prepareItem(
        item: CastQueueItem,
        autoplay: Boolean,
        startPositionMs: Long,
    ) {
        currentItem = item
        if (queue.none { it.id == item.id }) queue += item
        val start = startPositionMs.coerceAtLeast(0L)
        _state.value =
            _state.value.copy(
                status = PlaybackStatus.BUFFERING,
                title = item.title,
                positionMs = start,
                durationMs = item.durationMs,
                isBuffering = true,
                queueSize = queue.size,
                errorKind = null,
                errorMessage = null,
            )
        val subtitleConfigurations = subtitleLoader.load(item)
        httpDataSourceFactory.setDefaultRequestProperties(item.headers)
        val builder =
            MediaItem.Builder()
                .setUri(item.url)
                .setMediaId(item.id)
                .setMimeType(item.mimeType)
                .setLiveConfiguration(liveConfiguration)
        if (subtitleConfigurations.isNotEmpty()) {
            builder.setSubtitleConfigurations(subtitleConfigurations)
        }
        player.setMediaItem(builder.build(), start)
        player.playWhenReady = autoplay
        player.prepare()
    }

    private fun handleCommand(command: CastCommand) {
        when (command) {
            is CastCommand.Play -> {
                command.positionMs?.let { player.seekTo(it.coerceAtLeast(0L)) }
                player.play()
            }
            CastCommand.Pause -> player.pause()
            is CastCommand.Seek -> player.seekTo(command.positionMs.coerceAtLeast(0L))
            is CastCommand.SetVolume -> player.volume = command.volume.coerceIn(0f, 1f)
            is CastCommand.SetPlaybackRate -> player.setPlaybackSpeed(command.playbackRate.coerceIn(0.25f, 4f))
            CastCommand.Stop -> stopAndExit()
            is CastCommand.LoadMedia ->
                scope.launch {
                    queue.removeAll { it.id == command.item.id }
                    queue += command.item
                    prepareItem(command.item, command.autoplay, command.startPositionMs)
                }
            is CastCommand.EnqueueMedia -> {
                if (queue.none { it.id == command.item.id }) queue += command.item
                _state.value = _state.value.copy(queueSize = queue.size)
            }
            is CastCommand.RemoveQueueItem -> {
                queue.removeAll { it.id == command.itemId }
                _state.value = _state.value.copy(queueSize = queue.size)
            }
        }
    }

    private fun updateStateFromPlayer() {
        val status = mapStatus()
        val duration = player.duration.takeIf { it > 0L && it != C.TIME_UNSET }
        val videoFormat = player.videoFormat
        _state.update { current ->
            current.copy(
                status = if (current.errorKind != null) PlaybackStatus.ERROR else status,
                positionMs = player.currentPosition.coerceAtLeast(0L),
                durationMs = duration,
                bufferedMs = player.bufferedPosition.coerceAtLeast(0L),
                volume = player.volume,
                playbackRate = player.playbackParameters.speed,
                isBuffering = status == PlaybackStatus.BUFFERING,
                videoWidth = videoFormat?.width?.takeIf { it > 0 },
                videoHeight = videoFormat?.height?.takeIf { it > 0 },
                queueSize = queue.size,
            )
        }
    }

    private fun updateTextTracks(tracks: Tracks) {
        val options = mutableListOf<TvTextTrackOption>()
        tracks.groups.forEachIndexed { groupIndex, group ->
            if (group.type == C.TRACK_TYPE_TEXT) {
                for (trackIndex in 0 until group.length) {
                    val format = group.getTrackFormat(trackIndex)
                    val label =
                        format.label?.takeIf { it.isNotBlank() }
                            ?: format.language?.takeIf { it.isNotBlank() }
                            ?: format.id?.takeIf { it.isNotBlank() }
                            ?: "Track ${options.size + 1}"
                    options +=
                        TvTextTrackOption(
                            groupIndex = groupIndex,
                            trackIndex = trackIndex,
                            label = label,
                            language = format.language,
                            selected = group.isTrackSelected(trackIndex),
                        )
                }
            }
        }
        _state.value = _state.value.copy(textTracks = options)
    }

    private fun mapStatus(): PlaybackStatus =
        when (player.playbackState) {
            Player.STATE_BUFFERING -> PlaybackStatus.BUFFERING
            Player.STATE_READY -> if (player.playWhenReady) PlaybackStatus.PLAYING else PlaybackStatus.PAUSED
            Player.STATE_ENDED -> PlaybackStatus.ENDED
            else -> PlaybackStatus.IDLE
        }

    private fun publishProgress() {
        updateStateFromPlayer()
        publishPlaybackNow()
    }

    private fun publishPlaybackNow() {
        if (!started) return
        val snapshot = _state.value
        val playback =
            PlaybackState(
                status = if (snapshot.errorKind != null) PlaybackStatus.ERROR else snapshot.status,
                positionMs = snapshot.positionMs,
                durationMs = snapshot.durationMs,
                bufferedMs = snapshot.bufferedMs,
                volume = snapshot.volume,
                playbackRate = snapshot.playbackRate,
            )
        scope.launch(Dispatchers.IO) { runtime.publishPlayback(playback) }
    }

    private fun handlePlayerError(error: PlaybackException) {
        val kind = classifyError(error)
        _state.value =
            _state.value.copy(
                status = PlaybackStatus.ERROR,
                isBuffering = false,
                errorKind = kind,
                errorMessage = errorMessageFor(kind),
            )
        publishPlaybackNow()
    }

    private fun classifyError(error: PlaybackException): TvPlaybackErrorKind {
        val causes = generateSequence<Throwable>(error) { it.cause }.take(MAX_CAUSE_DEPTH).toList()
        return TvPlaybackErrorClassifier.classify(error.errorCode, causes)
    }

    private fun errorMessageFor(kind: TvPlaybackErrorKind): String =
        context.getString(
            when (kind) {
                TvPlaybackErrorKind.NETWORK -> R.string.tv_error_network
                TvPlaybackErrorKind.AUTH -> R.string.tv_error_auth
                TvPlaybackErrorKind.DRM -> R.string.tv_error_drm
                TvPlaybackErrorKind.GENERIC -> R.string.tv_error_generic
            },
        )

    companion object {
        private const val PROGRESS_INTERVAL_MILLIS = 500L
        private const val MAX_CAUSE_DEPTH = 8
        private const val MIN_BUFFER_MILLIS = 45_000
        private const val MAX_BUFFER_MILLIS = 90_000
        private const val BUFFER_FOR_PLAYBACK_MILLIS = 2_000
        private const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MILLIS = 3_000
        private const val LIVE_TARGET_OFFSET_MILLIS = 30_000L
    }
}
