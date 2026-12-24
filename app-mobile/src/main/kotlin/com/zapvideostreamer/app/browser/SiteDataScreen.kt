package com.zapvideostreamer.app.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zapvideostreamer.app.R
import com.zapvideostreamer.core.adblock.shields.SiteHost

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun SiteDataScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
) {
    val shieldsSettings by viewModel.adBlockController.siteSettings.collectAsStateWithLifecycle()
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()
    val currentHost = remember(browserState.activeTab.url) { SiteHost.key(browserState.activeTab.url) }
    val hosts =
        remember(shieldsSettings.keys, currentHost) {
            buildList {
                if (currentHost.isNotBlank()) add(currentHost)
                shieldsSettings.keys
                    .filter { it != currentHost && it.isNotBlank() }
                    .sorted()
                    .forEach { add(it) }
            }
        }
    var refreshToken by remember { mutableIntStateOf(0) }
    val clearedMessage = stringResource(R.string.site_data_cleared)
    var message by remember { mutableStateOf<String?>(null) }
    val cookieCounts =
        remember(hosts, refreshToken) {
            hosts.associateWith { host -> viewModel.cookieNames(host).size }
        }
    BackHandler(onBack = onBack)

    Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) {
                    Text(stringResource(R.string.back))
                }
                Text(
                    text = stringResource(R.string.site_data_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            message?.let { text ->
                Text(text = text, color = MaterialTheme.colorScheme.primary)
            }
            if (hosts.isEmpty()) {
                Text(stringResource(R.string.site_data_empty))
            } else {
                hosts.forEach { host ->
                    SiteDataCard(
                        host = host,
                        isCurrent = host == currentHost,
                        cookieCount = cookieCounts[host] ?: 0,
                        onClear = {
                            viewModel.clearSiteData(host)
                            refreshToken++
                            message = clearedMessage
                        },
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = {
                    viewModel.clearAllSiteData()
                    refreshToken++
                    message = clearedMessage
                },
            ) {
                Text(stringResource(R.string.site_data_clear_all))
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SiteDataCard(
    host: String,
    isCurrent: Boolean,
    cookieCount: Int,
    onClear: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = host,
                    style = MaterialTheme.typography.titleSmall,
                )
                if (isCurrent) {
                    Text(
                        text = stringResource(R.string.site_data_current),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text =
                        if (cookieCount > 0) {
                            stringResource(R.string.site_data_cookies, cookieCount)
                        } else {
                            stringResource(R.string.site_data_no_cookies)
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            TextButton(onClick = onClear) {
                Text(stringResource(R.string.site_data_clear))
            }
        }
    }
}
