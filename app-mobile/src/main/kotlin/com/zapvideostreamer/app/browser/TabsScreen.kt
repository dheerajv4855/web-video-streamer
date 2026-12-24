package com.zapvideostreamer.app.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
fun TabsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.browserState.collectAsStateWithLifecycle()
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
            TabsHeader(
                onBack = onBack,
                onNewTab = {
                    viewModel.openNewTab()
                    onBack()
                },
                onNewPrivateTab = {
                    viewModel.openNewTab(isPrivate = true)
                    onBack()
                },
            )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.tabs, key = { it.id }) { tab ->
                    TabCard(
                        tab = tab,
                        onSelect = {
                            viewModel.selectTab(tab.id)
                            onBack()
                        },
                        onClose = { viewModel.closeTab(tab.id) },
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun TabsHeader(
    onBack: () -> Unit,
    onNewTab: () -> Unit,
    onNewPrivateTab: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) {
            Text(stringResource(R.string.back))
        }
        Text(
            text = stringResource(R.string.tabs_title),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onNewTab) {
            Text(stringResource(R.string.tabs_new_tab))
        }
        TextButton(onClick = onNewPrivateTab) {
            Text(stringResource(R.string.tabs_new_private_tab))
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun TabCard(
    tab: BrowserTab,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tab.title.ifBlank { stringResource(R.string.browser_new_tab) },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = tab.url,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                )
                if (tab.isPrivate) {
                    Text(
                        text = stringResource(R.string.tabs_private),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            IconButton(onClick = onClose) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.tabs_close))
            }
        }
    }
}
