package com.zapvideostreamer.app.shields

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.zapvideostreamer.app.R
import com.zapvideostreamer.app.ui.components.ToggleRow
import com.zapvideostreamer.core.adblock.AdBlockRuntime
import com.zapvideostreamer.core.adblock.shields.BlockedStatsSnapshot
import com.zapvideostreamer.core.adblock.shields.SiteHost
import com.zapvideostreamer.core.adblock.shields.SiteShieldsConfig
import kotlinx.coroutines.launch

@Suppress("FunctionNaming")
@Composable
fun ShieldsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialSite: String = "example.com",
) {
    val context = LocalContext.current
    val controller = remember { AdBlockRuntime.get(context).controller }
    val settings by controller.siteSettings.collectAsStateWithLifecycle()
    val stats by controller.stats.collectAsStateWithLifecycle()
    val filterLists by controller.filterLists.collectAsStateWithLifecycle()
    var siteInput by rememberSaveable(initialSite) { mutableStateOf(initialSite) }
    val site = SiteHost.key(siteInput)
    val config = settings[site] ?: SiteShieldsConfig.defaultFor(site)
    val siteStats = stats.statsFor(site)
    val scope = rememberCoroutineScope()

    Scaffold(modifier = modifier.fillMaxSize()) { innerPadding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ShieldsHeader(
                onBack = onBack,
                siteInput = siteInput,
                onSiteInputChange = { siteInput = it },
            )

            ProtectionCard(
                config = config,
                onShieldsEnabledChange = { enabled ->
                    controller.updateSiteConfig(site) { it.copy(shieldsEnabled = enabled) }
                },
                onBlockAdsChange = { enabled ->
                    controller.updateSiteConfig(site) { it.copy(blockAdsAndTrackers = enabled) }
                },
                onCosmeticChange = { enabled ->
                    controller.updateSiteConfig(site) { it.copy(cosmeticFiltering = enabled) }
                },
                onScriptletsChange = { enabled ->
                    controller.updateSiteConfig(site) { it.copy(scriptletsEnabled = enabled) }
                },
            )

            StatsCard(
                stats = stats,
                siteBlocked = siteStats.blockedRequests,
                onReset = { controller.resetStats() },
            )

            FilterListsSection(
                state = filterLists,
                onToggle = { listId, enabled ->
                    scope.launch { controller.setFilterListEnabled(listId, enabled) }
                },
                onUpdate = {
                    scope.launch { controller.updateFilterLists(force = true) }
                },
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ShieldsHeader(
    onBack: () -> Unit,
    siteInput: String,
    onSiteInputChange: (String) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) {
            Text(text = stringResource(R.string.back))
        }
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.shields_title),
            style = MaterialTheme.typography.headlineSmall,
        )
    }
    OutlinedTextField(
        value = siteInput,
        onValueChange = onSiteInputChange,
        label = { Text(text = stringResource(R.string.site_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Suppress("FunctionNaming")
@Composable
private fun ProtectionCard(
    config: SiteShieldsConfig,
    onShieldsEnabledChange: (Boolean) -> Unit,
    onBlockAdsChange: (Boolean) -> Unit,
    onCosmeticChange: (Boolean) -> Unit,
    onScriptletsChange: (Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.protection_section),
                style = MaterialTheme.typography.titleMedium,
            )
            ToggleRow(
                title = stringResource(R.string.shields_enabled),
                subtitle = stringResource(R.string.shields_enabled_subtitle),
                checked = config.shieldsEnabled,
                onCheckedChange = onShieldsEnabledChange,
            )
            ToggleRow(
                title = stringResource(R.string.block_ads_trackers),
                checked = config.blockAdsAndTrackers,
                enabled = config.shieldsEnabled,
                onCheckedChange = onBlockAdsChange,
            )
            ToggleRow(
                title = stringResource(R.string.hide_cosmetic_elements),
                checked = config.cosmeticFiltering,
                enabled = config.shieldsEnabled,
                onCheckedChange = onCosmeticChange,
            )
            ToggleRow(
                title = stringResource(R.string.block_popups_scriptlets),
                checked = config.scriptletsEnabled,
                enabled = config.shieldsEnabled,
                onCheckedChange = onScriptletsChange,
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun StatsCard(
    stats: BlockedStatsSnapshot,
    siteBlocked: Long,
    onReset: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(R.string.stats_section),
                style = MaterialTheme.typography.titleMedium,
            )
            Text(text = stringResource(R.string.stat_ads_trackers_total, stats.total.blockedRequests))
            Text(text = stringResource(R.string.stat_ads_trackers_site, siteBlocked))
            Text(text = stringResource(R.string.stat_cosmetic_hidden, stats.total.hiddenElements))
            Spacer(modifier = Modifier.height(4.dp))
            TextButton(onClick = onReset) {
                Text(text = stringResource(R.string.reset_stats))
            }
        }
    }
}
