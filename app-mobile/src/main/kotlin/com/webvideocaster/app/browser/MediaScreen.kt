package com.webvideocaster.app.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.webvideocaster.app.R
import com.webvideocaster.core.cast.PairedReceiver
import com.webvideocaster.core.playlist.MediaStream

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun MediaScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val streams by viewModel.mediaStreams.collectAsStateWithLifecycle()
    val favoriteMedia by viewModel.favoriteMedia.collectAsStateWithLifecycle()
    val chromecastState by viewModel.chromecast.state.collectAsStateWithLifecycle()
    val pairedReceivers by viewModel.pairedReceivers.collectAsStateWithLifecycle()
    val receiverCastState by viewModel.receiverCastState.collectAsStateWithLifecycle()
    var selectedReceiverId by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedReceiver =
        pairedReceivers.firstOrNull { it.id == selectedReceiverId } ?: pairedReceivers.firstOrNull()
    val starredUrls = favoriteMedia.map { it.url }.toSet()
    val displayedFavorites = favoriteMedia.filterNot { favorite -> streams.any { it.url == favorite.url } }
    BackHandler(onBack = onBack)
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
                Text(
                    text = stringResource(R.string.media_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.refreshMedia() }) {
                    Text(stringResource(R.string.media_refresh))
                }
                TextButton(onClick = { viewModel.clearMediaStreams() }) {
                    Text(stringResource(R.string.media_clear))
                }
            }
            Text(
                text = stringResource(R.string.media_filter_note),
                style = MaterialTheme.typography.bodySmall,
            )
            if (chromecastState.connected) {
                Text(
                    text =
                        stringResource(
                            R.string.media_chromecast_casting,
                            chromecastState.deviceName ?: "Chromecast",
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            chromecastState.errorMessage?.let { error ->
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (pairedReceivers.isEmpty()) {
                Text(
                    text = stringResource(R.string.media_cast_tv_none),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else if (pairedReceivers.size > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.media_cast_tv_choose),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    pairedReceivers.forEach { receiver ->
                        val selected = receiver.id == selectedReceiver?.id
                        TextButton(onClick = { selectedReceiverId = receiver.id }) {
                            Text(
                                text = receiver.name,
                                color =
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                            )
                        }
                    }
                }
            }
            if (receiverCastState.active && receiverCastState.receiverName != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text =
                            stringResource(
                                R.string.media_cast_tv_casting,
                                receiverCastState.receiverName.orEmpty(),
                            ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.stopReceiverCast() }) {
                        Text(stringResource(R.string.media_cast_tv_stop))
                    }
                }
            }
            receiverCastState.errorMessage?.let { error ->
                Text(
                    text = stringResource(R.string.media_cast_tv_error, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (streams.isEmpty() && favoriteMedia.isEmpty()) {
                Text(stringResource(R.string.media_empty))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (displayedFavorites.isNotEmpty()) {
                        item(key = "favorites_header") {
                            Text(
                                text = stringResource(R.string.media_favorites_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        items(displayedFavorites, key = { "favorite-${it.url}" }) { stream ->
                            MediaCard(
                                stream = stream,
                                starred = true,
                                onOpen = {
                                    viewModel.openNewTab(stream.url)
                                    onBack()
                                },
                                onRemove = { viewModel.toggleMediaFavorite(stream) },
                                onToggleStar = { viewModel.toggleMediaFavorite(stream) },
                                onCastChromecast = { viewModel.castToChromecast(stream) },
                                onCastTv =
                                    selectedReceiver?.let { receiver ->
                                        { viewModel.castToReceiver(receiver, stream) }
                                    },
                                selectedReceiver = selectedReceiver,
                            )
                        }
                    }
                    if (streams.isNotEmpty()) {
                        if (displayedFavorites.isNotEmpty()) {
                            item(key = "detected_header") {
                                Text(
                                    text = stringResource(R.string.media_detected_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            }
                        }
                        items(streams, key = { it.id }) { stream ->
                            MediaCard(
                                stream = stream,
                                starred = stream.url in starredUrls,
                                onOpen = {
                                    viewModel.openNewTab(stream.url)
                                    onBack()
                                },
                                onRemove = { viewModel.removeMediaStream(stream.id) },
                                onToggleStar = { viewModel.toggleMediaFavorite(stream) },
                                onCastChromecast = { viewModel.castToChromecast(stream) },
                                onCastTv =
                                    selectedReceiver?.let { receiver ->
                                        { viewModel.castToReceiver(receiver, stream) }
                                    },
                                selectedReceiver = selectedReceiver,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun MediaCard(
    stream: MediaStream,
    starred: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    onToggleStar: () -> Unit,
    onCastChromecast: () -> Unit,
    onCastTv: (() -> Unit)?,
    selectedReceiver: PairedReceiver?,
) {
    val title =
        stream.title?.takeIf { it.isNotBlank() }
            ?: stream.url
                .substringAfterLast('/')
                .substringBefore('?')
                .ifBlank { stringResource(R.string.media_unknown_title) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                if (stream.encryption.isEncrypted) {
                    Text(
                        text = encryptionLabel(stream),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
                IconButton(onClick = onToggleStar) {
                    Icon(
                        imageVector = Icons.Default.Star,
                        contentDescription =
                            stringResource(
                                if (starred) R.string.media_unstar else R.string.media_star,
                            ),
                        tint =
                            if (starred) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                    )
                }
            }
            val sourceLabel = stream.origin.name.lowercase().replace('_', ' ')
            val playerSuffix = stream.player?.let { " · $it" }.orEmpty()
            Text(
                text = "${stream.type.displayName} · $sourceLabel$playerSuffix",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stream.url,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            stream.hls?.let { hls ->
                val liveSuffix = if (hls.isLive) " · ${stringResource(R.string.media_live)}" else ""
                Text(
                    text =
                        stringResource(R.string.media_hls_details, hls.variants.size, hls.subtitleRenditions.size) +
                            liveSuffix,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            stream.dash?.let { dash ->
                Text(
                    text =
                        stringResource(
                            R.string.media_dash_details,
                            dash.videoRepresentations.size,
                            dash.audioRepresentations.size,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (stream.url.startsWith("http")) {
                    MediaActionButton(
                        label = stringResource(R.string.media_open),
                        onClick = onOpen,
                    )
                }
                if (onCastTv != null && selectedReceiver != null) {
                    MediaActionButton(
                        label = stringResource(R.string.media_cast_tv, selectedReceiver.name),
                        onClick = onCastTv,
                    )
                }
                MediaActionButton(
                    label = stringResource(R.string.media_cast_chromecast),
                    onClick = onCastChromecast,
                )
                MediaActionButton(
                    label = stringResource(R.string.media_remove),
                    onClick = onRemove,
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun MediaActionButton(
    label: String,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun encryptionLabel(stream: MediaStream): String =
    when {
        stream.encryption.drm -> stringResource(R.string.media_drm)
        stream.encryption.aes128 -> stringResource(R.string.media_aes128)
        else -> stringResource(R.string.media_encrypted)
    }
