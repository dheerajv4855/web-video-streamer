package com.zapvideostreamer.app.casting

import android.view.ContextThemeWrapper
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.framework.CastButtonFactory
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.zapvideostreamer.app.R
import com.zapvideostreamer.core.cast.CastDiscoveryConstants
import kotlinx.coroutines.launch

@Suppress("FunctionNaming", "LongMethod", "CyclomaticComplexMethod")
@Composable
fun DevicesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel: CastDiscoveryViewModel = viewModel()
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val chromecastState by viewModel.chromecast.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val requiredPermissions = remember { CastDiscoveryPermissions.requiredPermissions() }
    var hasPermissions by remember { mutableStateOf(CastDiscoveryPermissions.hasPermissions(context)) }
    val permissionRequired = requiredPermissions.isNotEmpty() && !hasPermissions
    var pairedName by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualError by remember { mutableStateOf<String?>(null) }
    val scanPrompt = stringResource(R.string.devices_scan_prompt)
    val invalidManualMessage = stringResource(R.string.devices_invalid_manual)
    val scanOptions =
        remember(scanPrompt) {
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt(scanPrompt)
                .setBeepEnabled(false)
                .setOrientationLocked(false)
                .setBarcodeImageEnabled(false)
        }

    val scanLauncher =
        rememberLauncherForActivityResult(ScanContract()) { result ->
            val contents = result.contents
            if (!contents.isNullOrBlank()) {
                scope.launch {
                    viewModel
                        .pairFromPayload(contents)
                        .onSuccess { paired ->
                            pairedName = paired.name
                            errorMessage = null
                            viewModel.refresh()
                        }.onFailure { error ->
                            pairedName = null
                            errorMessage = error.message ?: error.javaClass.simpleName
                        }
                }
            }
        }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            hasPermissions = CastDiscoveryPermissions.hasPermissions(context)
            if (hasPermissions) viewModel.start()
        }

    BackHandler(onBack = onBack)
    DisposableEffect(Unit) {
        onDispose { viewModel.stop() }
    }
    LaunchedEffect(Unit) {
        if (requiredPermissions.isNotEmpty() && !hasPermissions) {
            permissionLauncher.launch(requiredPermissions.toTypedArray())
        } else {
            viewModel.start()
        }
    }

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
                    text = stringResource(R.string.devices_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { viewModel.refresh() }) {
                    Text(stringResource(R.string.devices_refresh))
                }
            }
            ChromecastCard(
                state = chromecastState,
                onReconnect = { viewModel.chromecast.reconnect() },
                onPlayPause = { viewModel.chromecast.togglePlayPause() },
                onVolumeDown = { viewModel.chromecast.volumeStep(-0.1f) },
                onVolumeUp = { viewModel.chromecast.volumeStep(0.1f) },
                onStop = { viewModel.chromecast.stopPlayback() },
                onDisconnect = { viewModel.chromecast.disconnect() },
            )
            if (permissionRequired) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.devices_permission_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(text = stringResource(R.string.devices_permission_text))
                        Button(onClick = { permissionLauncher.launch(requiredPermissions.toTypedArray()) }) {
                            Text(stringResource(R.string.devices_grant_permission))
                        }
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = { scanLauncher.launch(scanOptions) }) {
                    Text(stringResource(R.string.devices_scan_qr))
                }
                TextButton(
                    onClick = {
                        manualError = null
                        showManualDialog = true
                    },
                ) {
                    Text(stringResource(R.string.devices_add_ip))
                }
            }
            pairedName?.let { name ->
                Text(
                    text = stringResource(R.string.devices_paired_message, name),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            errorMessage?.let { error ->
                Text(
                    text = stringResource(R.string.devices_pairing_failed, error),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (devices.isEmpty()) {
                Text(stringResource(R.string.devices_empty))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(
                        items = devices,
                        key = { device -> "${device.source}-${device.id}-${device.host}:${device.port}" },
                    ) { device ->
                        DeviceCard(
                            device = device,
                            onPairQr = { scanLauncher.launch(scanOptions) },
                            onReconnect = {
                                pairedName = null
                                errorMessage = null
                                viewModel.reconnect(device)
                            },
                            onForget = {
                                pairedName = null
                                viewModel.forget(device)
                            },
                        )
                    }
                }
            }
        }
    }

    if (showManualDialog) {
        ManualDeviceDialog(
            errorMessage = manualError,
            onDismiss = {
                showManualDialog = false
                manualError = null
            },
            onConfirm = { host, port, pairingCode ->
                if (pairingCode.isNotBlank()) {
                    scope.launch {
                        viewModel
                            .pairFromPayload(pairingCode, host, port)
                            .onSuccess { paired ->
                                pairedName = paired.name
                                errorMessage = null
                                manualError = null
                                showManualDialog = false
                                viewModel.refresh()
                            }.onFailure { error ->
                                manualError = error.message ?: error.javaClass.simpleName
                            }
                    }
                } else if (viewModel.addManualDevice(host, port)) {
                    showManualDialog = false
                    manualError = null
                } else {
                    manualError = invalidManualMessage
                }
            },
        )
    }
}

@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun ChromecastCard(
    state: ChromecastState,
    onReconnect: () -> Unit,
    onPlayPause: () -> Unit,
    onVolumeDown: () -> Unit,
    onVolumeUp: () -> Unit,
    onStop: () -> Unit,
    onDisconnect: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.devices_chromecast_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (state.available) {
                    AndroidView(
                        factory = { ctx ->
                            val themedContext =
                                ContextThemeWrapper(ctx, R.style.Theme_ZapVideoStreamer_CastButton)
                            MediaRouteButton(themedContext).apply {
                                contentDescription = ctx.getString(R.string.devices_cast_button)
                                runCatching { CastButtonFactory.setUpMediaRouteButton(ctx, this) }
                            }
                        },
                        modifier = Modifier.size(48.dp),
                    )
                }
            }
            if (!state.available) {
                Text(
                    text = stringResource(R.string.devices_chromecast_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    text = stringResource(R.string.devices_chromecast_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.connecting) {
                    Text(
                        text = stringResource(R.string.devices_chromecast_connecting),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (state.connected) {
                    Text(
                        text = stringResource(R.string.devices_chromecast_connected, state.deviceName ?: "Chromecast"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = state.mediaTitle ?: stringResource(R.string.devices_chromecast_idle),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    state.statusText?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onPlayPause) {
                            Text(
                                stringResource(
                                    if (state.isPlaying) {
                                        R.string.devices_chromecast_pause
                                    } else {
                                        R.string.devices_chromecast_play
                                    },
                                ),
                            )
                        }
                        TextButton(onClick = onVolumeDown) {
                            Text(stringResource(R.string.devices_chromecast_volume_down))
                        }
                        TextButton(onClick = onVolumeUp) {
                            Text(stringResource(R.string.devices_chromecast_volume_up))
                        }
                        TextButton(onClick = onStop) {
                            Text(stringResource(R.string.devices_chromecast_stop))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = onReconnect) {
                            Text(stringResource(R.string.devices_chromecast_reconnect))
                        }
                        TextButton(onClick = onDisconnect) {
                            Text(stringResource(R.string.devices_chromecast_disconnect))
                        }
                    }
                } else if (!state.connecting) {
                    TextButton(onClick = onReconnect) {
                        Text(stringResource(R.string.devices_chromecast_reconnect))
                    }
                }
            }
            state.errorMessage?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun DeviceCard(
    device: CastDevice,
    onPairQr: () -> Unit,
    onReconnect: () -> Unit,
    onForget: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text =
                        stringResource(
                            if (device.isOnline) R.string.devices_online else R.string.devices_offline,
                        ),
                    color =
                        if (device.isOnline) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Text(
                text = "${device.host}:${device.port}",
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text =
                    stringResource(
                        if (device.isPaired) R.string.devices_paired else R.string.devices_unpaired,
                    ) + " · " + device.source.name.lowercase(),
                style = MaterialTheme.typography.labelSmall,
            )
            Row {
                if (device.isPaired) {
                    TextButton(onClick = onReconnect) {
                        Text(stringResource(R.string.devices_reconnect))
                    }
                    TextButton(onClick = onForget) {
                        Text(stringResource(R.string.devices_forget))
                    }
                } else {
                    TextButton(onClick = onPairQr) {
                        Text(stringResource(R.string.devices_pair_qr))
                    }
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun ManualDeviceDialog(
    errorMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (host: String, port: String, pairingCode: String) -> Unit,
) {
    var host by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf(CastDiscoveryConstants.DEFAULT_CONTROL_PORT.toString()) }
    var pairingCode by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.devices_manual_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text(stringResource(R.string.devices_manual_host)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it },
                    label = { Text(stringResource(R.string.devices_manual_port)) },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = pairingCode,
                    onValueChange = { pairingCode = it },
                    label = { Text(stringResource(R.string.devices_manual_pairing_code)) },
                )
                errorMessage?.let { error ->
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(host, port, pairingCode) },
                enabled = host.isNotBlank() || pairingCode.isNotBlank(),
            ) {
                Text(stringResource(R.string.devices_add))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.devices_cancel))
            }
        },
    )
}
