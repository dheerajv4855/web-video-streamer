package com.zapvideostreamer.app.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zapvideostreamer.app.R
import com.zapvideostreamer.core.cast.PlaybackStatus
import java.util.Locale
import kotlin.math.roundToLong

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun RemotePlayerScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.receiverCastState.collectAsStateWithLifecycle()
    var scrubPositionMs by remember { mutableStateOf<Long?>(null) }
    BackHandler(onBack = onBack)

    val durationMs = state.playback.durationMs?.takeIf { it > 0L }
    val displayPositionMs = (scrubPositionMs ?: state.playback.positionMs).coerceAtLeast(0L)
    val sliderValue =
        if (durationMs != null) {
            displayPositionMs.coerceIn(0L, durationMs).toFloat()
        } else {
            0f
        }
    val sliderRange = 0f..(durationMs?.toFloat() ?: 1f)
    val isPlaying =
        state.playback.status == PlaybackStatus.PLAYING ||
            state.playback.status == PlaybackStatus.BUFFERING
    val progressDescription = stringResource(R.string.remote_progress)

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.back))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.remote_title),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    state.receiverName?.let { receiverName ->
                        Text(
                            text = stringResource(R.string.remote_casting_on, receiverName),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                IconButton(
                    onClick = {
                        viewModel.stopReceiverCast()
                        onBack()
                    },
                    enabled = state.active,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_stop),
                        contentDescription = stringResource(R.string.remote_stop_casting),
                    )
                }
            }
            state.errorMessage?.let { error ->
                Text(
                    text = stringResource(R.string.media_cast_tv_error, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (!state.active) {
                Text(
                    text = stringResource(R.string.remote_no_session),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    text = state.mediaTitle.orEmpty(),
                    style = MaterialTheme.typography.titleMedium,
                )
                Slider(
                    value = sliderValue,
                    onValueChange = { value -> scrubPositionMs = value.roundToLong() },
                    onValueChangeFinished = {
                        scrubPositionMs?.let(viewModel::seekReceiverTo)
                        scrubPositionMs = null
                    },
                    valueRange = sliderRange,
                    enabled = durationMs != null,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = progressDescription },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatRemoteDuration(displayPositionMs),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Text(
                        text = formatRemoteDuration(durationMs ?: 0L),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RemoteSeekButton(
                        iconRes = R.drawable.ic_replay,
                        contentDescription = stringResource(R.string.remote_back_10),
                        onClick = { viewModel.seekReceiverBy(-SEEK_STEP_MILLIS) },
                    )
                    IconButton(onClick = { viewModel.toggleReceiverPlayback() }) {
                        Icon(
                            painter =
                                painterResource(
                                    if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow,
                                ),
                            contentDescription =
                                stringResource(
                                    if (isPlaying) R.string.remote_pause else R.string.remote_play,
                                ),
                            modifier = Modifier.size(36.dp),
                        )
                    }
                    RemoteSeekButton(
                        iconRes = R.drawable.ic_forward,
                        contentDescription = stringResource(R.string.remote_forward_10),
                        onClick = { viewModel.seekReceiverBy(SEEK_STEP_MILLIS) },
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun RemoteSeekButton(
    iconRes: Int,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = contentDescription,
                modifier = Modifier.size(30.dp),
            )
            Text(
                text = "10",
                color = LocalContentColor.current,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

private fun formatRemoteDuration(millis: Long): String {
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
