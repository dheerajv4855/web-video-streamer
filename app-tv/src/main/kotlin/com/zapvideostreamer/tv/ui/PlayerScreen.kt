package com.zapvideostreamer.tv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.util.TypedValue
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import androidx.tv.material3.Button
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.IconButtonDefaults
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.zapvideostreamer.core.cast.PlaybackStatus
import com.zapvideostreamer.tv.R
import com.zapvideostreamer.tv.receiver.ReceiverSession
import com.zapvideostreamer.tv.receiver.TvPlaybackController
import com.zapvideostreamer.tv.receiver.TvPlaybackErrorKind
import com.zapvideostreamer.tv.receiver.TvReceiverViewModel
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(UnstableApi::class)
@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun PlayerScreen(
    viewModel: TvReceiverViewModel,
    session: ReceiverSession,
) {
    val context = LocalContext.current
    val runtime = remember(context) { viewModel.runtime() }
    val controller = remember(runtime) { TvPlaybackController(context, runtime) }
    DisposableEffect(controller) {
        controller.start()
        onDispose { controller.close() }
    }
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        activity?.let { window ->
            WindowCompat.getInsetsController(window.window, window.window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            activity?.let { window ->
                WindowCompat.getInsetsController(window.window, window.window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    val state by controller.state.collectAsStateWithLifecycle()
    var showSubtitles by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(true) }
    var interactionTick by remember { mutableIntStateOf(0) }
    val controlsAlpha by animateFloatAsState(
        targetValue = if (controlsVisible) 1f else 0f,
        label = "playerControlsAlpha",
    )
    val playPauseFocus = remember { FocusRequester() }
    val subtitleFocus = remember { FocusRequester() }

    BackHandler {
        if (showSubtitles) showSubtitles = false else controller.stopAndExit()
    }
    LaunchedEffect(Unit) {
        requestFocusQuietly(playPauseFocus)
    }
    LaunchedEffect(showSubtitles) {
        if (showSubtitles) requestFocusQuietly(subtitleFocus)
    }
    LaunchedEffect(controlsVisible, interactionTick, showSubtitles) {
        if (controlsVisible && !showSubtitles) {
            delay(CONTROLS_AUTO_HIDE_MILLIS)
            controlsVisible = false
        }
    }

    val title = state.title.ifBlank { session.request.media.title }
    val resolutionLabel =
        if (state.videoWidth != null && state.videoHeight != null) {
            stringResource(R.string.tv_player_resolution, state.videoWidth ?: 0, state.videoHeight ?: 0)
        } else {
            null
        }
    val queueLabel =
        if (state.queueSize > 1) {
            stringResource(R.string.tv_player_queue_count, state.queueSize)
        } else {
            null
        }
    val positionLabel =
        stringResource(
            R.string.tv_player_position,
            formatDuration(state.positionMs),
            formatDuration(state.durationMs ?: 0L),
        )
    val isPlaying =
        state.status == PlaybackStatus.PLAYING ||
            state.status == PlaybackStatus.BUFFERING

    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (!controlsVisible) {
                        controlsVisible = true
                        interactionTick++
                        true
                    } else {
                        interactionTick++
                        false
                    }
                },
    ) {
        AndroidView(
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    player = controller.player
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    useController = false
                    isFocusable = false
                    keepScreenOn = true
                    subtitleView?.setStyle(
                        CaptionStyleCompat(
                            android.graphics.Color.WHITE,
                            android.graphics.Color.argb(160, 0, 0, 0),
                            android.graphics.Color.TRANSPARENT,
                            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
                            android.graphics.Color.BLACK,
                            null,
                        ),
                    )
                    subtitleView?.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                }
            },
            modifier = Modifier.fillMaxSize(),
        )

        Row(
            modifier =
                Modifier
                    .align(Alignment.TopStart)
                    .fillMaxWidth()
                    .alpha(controlsAlpha)
                    .padding(24.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = Color.White,
                    style = MaterialTheme.typography.titleLarge,
                )
                val metadata = listOfNotNull(resolutionLabel, queueLabel, positionLabel).joinToString(" · ")
                Text(
                    text = metadata,
                    color = Color.White,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }

        if (state.errorMessage != null) {
            Column(
                modifier =
                    Modifier
                        .align(Alignment.Center)
                        .padding(32.dp)
                        .background(Color(0xDD000000), RoundedCornerShape(12.dp))
                        .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = state.errorMessage.orEmpty(),
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.titleLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (state.errorKind != TvPlaybackErrorKind.DRM) {
                        Button(onClick = { controller.retry() }) {
                            Text(stringResource(R.string.tv_player_retry))
                        }
                    }
                    Button(onClick = { controller.stopAndExit() }) {
                        Text(stringResource(R.string.tv_player_exit))
                    }
                }
            }
        } else if (state.isBuffering) {
            Column(
                modifier = Modifier.align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(color = Color.White)
                Text(
                    text = stringResource(R.string.tv_player_buffering),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }

        Column(
            modifier =
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .alpha(controlsAlpha)
                    .padding(24.dp)
                    .background(Color(0x99000000), RoundedCornerShape(8.dp))
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = formatDuration(state.positionMs),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                )
                TvSeekBar(
                    positionMs = state.positionMs,
                    durationMs = state.durationMs,
                    onSeekBy = { delta -> controller.seekBy(delta) },
                    contentDescription = positionLabel,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = formatDuration(state.durationMs ?: 0L),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerIconButton(
                    iconRes = R.drawable.ic_replay,
                    contentDescription = stringResource(R.string.tv_player_back_10),
                    badgeText = "10",
                    onClick = { controller.seekBy(-SEEK_STEP_MILLIS) },
                )
                PlayerIconButton(
                    iconRes = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                    contentDescription =
                        stringResource(
                            if (isPlaying) R.string.tv_player_pause else R.string.tv_player_play,
                        ),
                    onClick = { controller.togglePlayPause() },
                    modifier = Modifier.focusRequester(playPauseFocus),
                )
                PlayerIconButton(
                    iconRes = R.drawable.ic_forward,
                    contentDescription = stringResource(R.string.tv_player_forward_10),
                    badgeText = "10",
                    onClick = { controller.seekBy(SEEK_STEP_MILLIS) },
                )
                PlayerIconButton(
                    iconRes = R.drawable.ic_subtitles,
                    contentDescription = stringResource(R.string.tv_player_subtitles),
                    onClick = { showSubtitles = true },
                )
                PlayerIconButton(
                    iconRes = R.drawable.ic_stop,
                    contentDescription = stringResource(R.string.tv_player_exit),
                    onClick = { controller.stopAndExit() },
                )
            }
        }

        if (showSubtitles) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(Color(0xCC000000)),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    modifier = Modifier.width(560.dp).padding(32.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF1A1A1A),
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.tv_player_subtitles),
                            color = Color.White,
                            style = MaterialTheme.typography.titleLarge,
                        )
                        if (state.textTracks.isEmpty()) {
                            Text(
                                text = stringResource(R.string.tv_player_no_subtitles),
                                color = Color.White,
                            )
                        }
                        Button(
                            onClick = {
                                controller.disableSubtitles()
                                showSubtitles = false
                            },
                            modifier = Modifier.focusRequester(subtitleFocus),
                        ) {
                            Text(stringResource(R.string.tv_player_subtitles_off))
                        }
                        state.textTracks.forEach { track ->
                            val marker = if (track.selected) " ✓" else ""
                            Button(
                                onClick = {
                                    controller.selectTextTrack(track.groupIndex, track.trackIndex)
                                    showSubtitles = false
                                },
                            ) {
                                Text(track.label + marker)
                            }
                        }
                        Button(onClick = { showSubtitles = false }) {
                            Text(stringResource(R.string.tv_back))
                        }
                    }
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun PlayerIconButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeText: String? = null,
) {
    IconButton(
        onClick = onClick,
        modifier = modifier,
        colors =
            IconButtonDefaults.colors(
                containerColor = Color(0x33FFFFFF),
                contentColor = Color.White,
                focusedContainerColor = Color.White,
                focusedContentColor = Color.Black,
                pressedContainerColor = Color.White,
                pressedContentColor = Color.Black,
                disabledContainerColor = Color(0x22000000),
                disabledContentColor = Color(0x66FFFFFF),
            ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
            )
            if (badgeText != null) {
                Text(
                    text = badgeText,
                    color = LocalContentColor.current,
                    fontSize = 9.sp,
                )
            }
        }
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun TvSeekBar(
    positionMs: Long,
    durationMs: Long?,
    onSeekBy: (Long) -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val duration = durationMs?.takeIf { it > 0L }
    val fraction =
        if (duration != null) {
            (positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
    var focused by remember { mutableStateOf(false) }
    Box(
        modifier =
            modifier
                .height(36.dp)
                .onFocusChanged { focused = it.isFocused }
                .onKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> {
                                onSeekBy(-SEEK_STEP_MILLIS)
                                true
                            }
                            Key.DirectionRight -> {
                                onSeekBy(SEEK_STEP_MILLIS)
                                true
                            }
                            else -> false
                        }
                    } else {
                        false
                    }
                }
                .focusable()
                .border(
                    width = if (focused) 2.dp else 1.dp,
                    color = if (focused) Color.White else Color(0x44FFFFFF),
                    shape = RoundedCornerShape(8.dp),
                )
                .semantics {
                    this.contentDescription = contentDescription
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                }
                .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .background(Color(0x55FFFFFF), RoundedCornerShape(3.dp)),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(fraction)
                    .height(6.dp)
                    .background(Color.White, RoundedCornerShape(3.dp)),
        )
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context? = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

private fun requestFocusQuietly(focusRequester: FocusRequester) {
    val result = runCatching { focusRequester.requestFocus() }
    if (result.isFailure) return
}

private fun formatDuration(millis: Long): String {
    val totalSeconds = millis.coerceAtLeast(0L) / 1_000L
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

private const val SEEK_STEP_MILLIS = 10_000L
private const val CONTROLS_AUTO_HIDE_MILLIS = 5_000L
