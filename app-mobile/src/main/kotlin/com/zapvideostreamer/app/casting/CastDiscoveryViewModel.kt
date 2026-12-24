package com.zapvideostreamer.app.casting

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zapvideostreamer.core.cast.PairedReceiver
import com.zapvideostreamer.core.cast.SecurePreferences
import kotlinx.coroutines.flow.StateFlow

class CastDiscoveryViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val runtime = CastingRuntime.get(application)
    private val pairedStore = runtime.pairedReceiverStore
    private val identityStore =
        DeviceIdentityStore(SecurePreferences.createOrFallback(application, "cast_identity"))
    private val controller =
        CastDiscoveryController(
            context = application,
            pairedStore = pairedStore,
            identityStore = identityStore,
            scope = viewModelScope,
        )

    val devices: StateFlow<List<CastDevice>> = controller.devices
    val pairedDevices: StateFlow<List<PairedReceiver>> = pairedStore.devices
    val chromecast: ChromecastManager = runtime.chromecast

    fun start() = controller.start()

    fun stop() = controller.stop()

    fun refresh() = controller.refreshNow()

    fun addManualDevice(
        host: String,
        port: String?,
    ): Boolean = controller.addManualDevice(host, port)

    suspend fun pairFromPayload(
        encoded: String,
        host: String? = null,
        port: String? = null,
    ): Result<PairedReceiver> = controller.pairFromPayload(encoded, host, port)

    fun reconnect(device: CastDevice) = controller.reconnect(device)

    fun forget(device: CastDevice) {
        device.pairedDeviceId?.let(controller::forgetPaired)
    }
}
