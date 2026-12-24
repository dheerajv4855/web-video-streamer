package com.zapvideostreamer.tv.receiver

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import com.zapvideostreamer.core.cast.PairingManager
import com.zapvideostreamer.core.cast.PairingPayload
import com.zapvideostreamer.core.cast.PlaybackState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class TvReceiverViewModel(
    application: Application,
) : AndroidViewModel(application) {
    private val runtime = TvReceiverRuntime.get(application)

    val session: StateFlow<ReceiverSession?> = runtime.session
    val settings: StateFlow<TvSettings> = runtime.settings
    val pairedDevices: StateFlow<List<PairingManager.PairedDevice>> = runtime.pairedDevices

    private val _pairingPayload = MutableStateFlow<PairingPayload?>(null)
    val pairingPayload: StateFlow<PairingPayload?> = _pairingPayload.asStateFlow()

    fun refreshPairingCode() {
        _pairingPayload.value = runtime.newPairingPayload()
    }

    fun updateDeviceName(name: String) {
        runtime.updateDeviceName(name)
        refreshPairingCode()
    }

    fun setAutoDiscovery(enabled: Boolean) {
        runtime.setAutoDiscovery(enabled)
    }

    fun revokeDevice(deviceId: String) {
        runtime.revokeDevice(deviceId)
    }

    fun publishPlayback(state: PlaybackState) {
        runtime.publishPlayback(state)
    }

    fun endSession() {
        runtime.endCurrentSession()
    }

    fun runtime(): TvReceiverRuntime = runtime
}
