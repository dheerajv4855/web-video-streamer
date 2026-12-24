package com.zapvideostreamer.tv.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.zapvideostreamer.tv.R
import com.zapvideostreamer.tv.receiver.TvDiagnostics
import com.zapvideostreamer.tv.receiver.TvReceiverViewModel

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun TvSettingsScreen(
    viewModel: TvReceiverViewModel,
    onBack: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pairedDevices by viewModel.pairedDevices.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val diagnostics = TvDiagnostics.get(context)
    val diagnosticsOptIn by diagnostics.optIn.collectAsStateWithLifecycle()
    var deviceName by rememberSaveable(settings.deviceName) { mutableStateOf(settings.deviceName) }
    BackHandler(onBack = onBack)

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(48.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(R.string.tv_settings_title),
            style = MaterialTheme.typography.headlineMedium,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            OutlinedTextField(
                value = deviceName,
                onValueChange = { deviceName = it },
                label = { Text(stringResource(R.string.tv_device_name)) },
                singleLine = true,
                modifier = Modifier.width(480.dp),
            )
            Button(onClick = { viewModel.updateDeviceName(deviceName) }) {
                Text(stringResource(R.string.tv_save))
            }
        }
        Button(onClick = { viewModel.setAutoDiscovery(!settings.autoDiscovery) }) {
            Text(
                stringResource(
                    if (settings.autoDiscovery) R.string.tv_auto_discovery_on else R.string.tv_auto_discovery_off,
                ),
            )
        }
        Button(onClick = { diagnostics.setOptIn(!diagnosticsOptIn) }) {
            Text(
                stringResource(
                    if (diagnosticsOptIn) R.string.tv_diagnostics_opt_in_on else R.string.tv_diagnostics_opt_in_off,
                ),
            )
        }
        Text(
            text = stringResource(R.string.tv_diagnostics_hint),
            style = MaterialTheme.typography.bodySmall,
        )
        Button(onClick = { diagnostics.clearCrashReports() }) {
            Text(stringResource(R.string.tv_diagnostics_clear))
        }
        Text(
            text = stringResource(R.string.tv_allowed_devices),
            style = MaterialTheme.typography.titleLarge,
        )
        if (pairedDevices.isEmpty()) {
            Text(text = stringResource(R.string.tv_no_paired_devices))
        } else {
            pairedDevices.forEach { device ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    tonalElevation = 2.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = device.deviceName,
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = device.deviceId,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Button(onClick = { viewModel.revokeDevice(device.deviceId) }) {
                            Text(stringResource(R.string.tv_revoke))
                        }
                    }
                }
            }
        }
        Button(onClick = onBack) {
            Text(stringResource(R.string.tv_back))
        }
    }
}
