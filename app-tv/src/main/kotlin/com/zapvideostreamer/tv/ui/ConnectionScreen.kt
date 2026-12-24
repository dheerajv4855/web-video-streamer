package com.zapvideostreamer.tv.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import com.zapvideostreamer.tv.R
import com.zapvideostreamer.tv.receiver.QrCodeGenerator
import com.zapvideostreamer.tv.receiver.TvReceiverViewModel
import kotlinx.coroutines.delay

@Suppress("FunctionNaming", "LongMethod")
@Composable
fun ConnectionScreen(
    viewModel: TvReceiverViewModel,
    onOpenSettings: () -> Unit,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val pairedDevices by viewModel.pairedDevices.collectAsStateWithLifecycle()
    val payload by viewModel.pairingPayload.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        viewModel.refreshPairingCode()
    }
    LaunchedEffect(payload?.pairingToken) {
        val expiresAt = payload?.expiresAtMillis ?: return@LaunchedEffect
        val remaining = expiresAt - System.currentTimeMillis()
        if (remaining > 0L) {
            delay(remaining + 500L)
        }
        viewModel.refreshPairingCode()
    }

    val payloadText = payload?.toUri().orEmpty()
    val qrBitmap = remember(payloadText) { if (payloadText.isBlank()) null else QrCodeGenerator.generate(payloadText) }
    val host = payload?.host ?: "127.0.0.1"
    val port = payload?.port ?: 0

    Row(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(48.dp),
        horizontalArrangement = Arrangement.spacedBy(48.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(R.string.tv_connection_title, settings.deviceName),
                style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                text = stringResource(R.string.tv_connection_subtitle),
                style = MaterialTheme.typography.bodyLarge,
            )
            Surface(
                modifier = Modifier.size(256.dp),
                shape = RoundedCornerShape(12.dp),
                colors =
                    SurfaceDefaults.colors(
                        containerColor = Color.White,
                        contentColor = Color.Black,
                    ),
            ) {
                if (qrBitmap != null) {
                    Image(
                        bitmap = qrBitmap,
                        contentDescription = stringResource(R.string.tv_qr_content_description),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize().padding(8.dp),
                    )
                } else {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.tv_qr_unavailable),
                            color = Color.Black,
                        )
                    }
                }
            }
            Text(
                text = stringResource(R.string.tv_host_port, host, port),
                style = MaterialTheme.typography.titleMedium,
            )
            payload?.pairingToken?.let { token ->
                Text(
                    text = stringResource(R.string.tv_pairing_code, token),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = { viewModel.refreshPairingCode() }) {
                    Text(stringResource(R.string.tv_new_code))
                }
                Button(onClick = onOpenSettings) {
                    Text(stringResource(R.string.tv_settings))
                }
            }
            Text(
                text = stringResource(R.string.tv_waiting),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.tv_paired_devices),
                style = MaterialTheme.typography.titleLarge,
            )
            if (pairedDevices.isEmpty()) {
                Text(text = stringResource(R.string.tv_no_paired_devices))
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pairedDevices.forEach { device ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            tonalElevation = 2.dp,
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = device.deviceName,
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = device.deviceId,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
