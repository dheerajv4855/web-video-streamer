package com.zapvideostreamer.app.browser

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.zapvideostreamer.app.diagnostics.AppDiagnostics
import com.zapvideostreamer.app.shields.FilterListsSection
import com.zapvideostreamer.app.ui.components.ToggleRow
import com.zapvideostreamer.core.adblock.shields.SiteShieldsConfig
import kotlinx.coroutines.launch

@Suppress("FunctionNaming")
@Composable
fun SettingsScreen(
    viewModel: BrowserViewModel,
    onBack: () -> Unit,
    onOpenShields: (String) -> Unit,
    onOpenSiteData: () -> Unit,
) {
    val controller = viewModel.adBlockController
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val siteSettings by controller.siteSettings.collectAsStateWithLifecycle()
    val filterLists by controller.filterLists.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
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
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            HomePageCard(settings = settings, viewModel = viewModel)
            SearchEngineCard(settings = settings, viewModel = viewModel)
            UserAgentCard(settings = settings, viewModel = viewModel)
            SiteSettingsCard(
                siteSettings = siteSettings,
                onToggleShields = { host, enabled ->
                    controller.updateSiteConfig(host) { it.copy(shieldsEnabled = enabled) }
                },
                onClearSite = { host -> viewModel.clearSiteData(host) },
                onOpenSiteData = onOpenSiteData,
                onOpenShields = onOpenShields,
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
            DiagnosticsCard()
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DiagnosticsCard() {
    val context = LocalContext.current
    val diagnostics = AppDiagnostics.get(context)
    val optIn by diagnostics.optIn.collectAsStateWithLifecycle()
    var cleared by rememberSaveable { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_diagnostics),
                style = MaterialTheme.typography.titleMedium,
            )
            ToggleRow(
                title = stringResource(R.string.settings_diagnostics_opt_in),
                checked = optIn,
                onCheckedChange = { enabled ->
                    diagnostics.setOptIn(enabled)
                    cleared = false
                },
            )
            Text(
                text = stringResource(R.string.settings_diagnostics_hint),
                style = MaterialTheme.typography.bodySmall,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        diagnostics.clearCrashReports()
                        cleared = true
                    },
                ) {
                    Text(stringResource(R.string.settings_diagnostics_clear))
                }
                if (cleared) {
                    Text(stringResource(R.string.settings_diagnostics_cleared))
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun HomePageCard(
    settings: BrowserSettings,
    viewModel: BrowserViewModel,
) {
    var homePage by rememberSaveable { mutableStateOf(settings.homePage) }
    LaunchedEffect(settings.homePage) { homePage = settings.homePage }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_home_page),
                style = MaterialTheme.typography.titleMedium,
            )
            OutlinedTextField(
                value = homePage,
                onValueChange = { value ->
                    homePage = value
                    if (value.startsWith("http://") || value.startsWith("https://")) {
                        viewModel.updateSettings { it.copy(homePage = value) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text(stringResource(R.string.settings_home_page_hint)) },
            )
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SearchEngineCard(
    settings: BrowserSettings,
    viewModel: BrowserViewModel,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_search_engine),
                style = MaterialTheme.typography.titleMedium,
            )
            SearchEngine.entries.forEach { engine ->
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.updateSettings { it.copy(searchEngine = engine) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = settings.searchEngine == engine,
                        onClick = { viewModel.updateSettings { it.copy(searchEngine = engine) } },
                    )
                    Text(engine.title)
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun UserAgentCard(
    settings: BrowserSettings,
    viewModel: BrowserViewModel,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_user_agent),
                style = MaterialTheme.typography.titleMedium,
            )
            UserAgentMode.entries.forEach { mode ->
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.updateSettings { it.copy(userAgentMode = mode) } },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = settings.userAgentMode == mode,
                        onClick = { viewModel.updateSettings { it.copy(userAgentMode = mode) } },
                    )
                    Text(
                        text =
                            when (mode) {
                                UserAgentMode.DEFAULT -> stringResource(R.string.settings_user_agent_default)
                                UserAgentMode.DESKTOP -> stringResource(R.string.settings_user_agent_desktop)
                                UserAgentMode.CUSTOM -> stringResource(R.string.settings_user_agent_custom)
                            },
                    )
                }
            }
            if (settings.userAgentMode == UserAgentMode.CUSTOM) {
                OutlinedTextField(
                    value = settings.customUserAgent,
                    onValueChange = { value ->
                        viewModel.updateSettings { it.copy(customUserAgent = value) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.settings_custom_user_agent)) },
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SiteSettingsCard(
    siteSettings: Map<String, SiteShieldsConfig>,
    onToggleShields: (String, Boolean) -> Unit,
    onClearSite: (String) -> Unit,
    onOpenSiteData: () -> Unit,
    onOpenShields: (String) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.settings_site_settings),
                style = MaterialTheme.typography.titleMedium,
            )
            if (siteSettings.isEmpty()) {
                Text(stringResource(R.string.settings_site_settings_empty))
            } else {
                siteSettings.values.sortedBy { it.host }.forEach { config ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = config.host,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Switch(
                            checked = config.shieldsEnabled,
                            onCheckedChange = { enabled -> onToggleShields(config.host, enabled) },
                        )
                        TextButton(onClick = { onClearSite(config.host) }) {
                            Text(stringResource(R.string.site_data_clear))
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onOpenSiteData) {
                    Text(stringResource(R.string.settings_site_data))
                }
                TextButton(onClick = { onOpenShields("example.com") }) {
                    Text(stringResource(R.string.settings_manage_shields))
                }
            }
        }
    }
}
