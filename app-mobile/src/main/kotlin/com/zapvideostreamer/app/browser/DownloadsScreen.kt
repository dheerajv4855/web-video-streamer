package com.zapvideostreamer.app.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zapvideostreamer.app.R

@Suppress("FunctionNaming")
@Composable
fun DownloadsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val downloads by viewModel.downloads.collectAsStateWithLifecycle()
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
                    text = stringResource(R.string.downloads_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            if (downloads.isEmpty()) {
                Text(stringResource(R.string.downloads_empty))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(downloads, key = { it.id }) { item ->
                        DownloadRow(item = item, onCancel = { viewModel.cancelDownload(item.id) })
                    }
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DownloadRow(
    item: DownloadItem,
    onCancel: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.fileName.ifBlank { item.url },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        text = item.url,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                    )
                }
                if (item.state == DownloadState.ENQUEUED || item.state == DownloadState.RUNNING) {
                    TextButton(onClick = onCancel) {
                        Text(stringResource(R.string.downloads_cancel))
                    }
                }
            }
            DownloadStatus(item = item)
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DownloadStatus(item: DownloadItem) {
    Text(
        text =
            when (item.state) {
                DownloadState.ENQUEUED -> stringResource(R.string.downloads_queued)
                DownloadState.RUNNING -> stringResource(R.string.downloads_running)
                DownloadState.SUCCEEDED -> stringResource(R.string.downloads_done)
                DownloadState.FAILED -> stringResource(R.string.downloads_failed)
                DownloadState.CANCELLED -> stringResource(R.string.downloads_cancelled)
                DownloadState.BLOCKED -> stringResource(R.string.downloads_queued)
            },
        style = MaterialTheme.typography.bodySmall,
    )
    val percent = item.progressPercent
    if (item.state == DownloadState.RUNNING) {
        if (percent != null) {
            LinearProgressIndicator(
                progress = { percent / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
    }
    item.savedPath?.let { path ->
        Text(
            text = stringResource(R.string.downloads_saved, path),
            style = MaterialTheme.typography.bodySmall,
        )
    }
    item.error?.let { error ->
        Text(
            text = stringResource(R.string.downloads_error, error),
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
