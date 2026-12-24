package com.zapvideostreamer.tv.receiver

import android.content.SharedPreferences
import androidx.core.content.edit
import com.zapvideostreamer.core.cast.PairingManager
import com.zapvideostreamer.core.cast.PairingPersistence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class TvPairingStore(
    private val preferences: SharedPreferences,
) : PairingPersistence {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    val devices: StateFlow<List<PairingManager.PairedDevice>> = state.asStateFlow()

    override fun loadDevices(): List<PairingManager.PairedDevice> = load()

    override fun saveDevices(devices: List<PairingManager.PairedDevice>) {
        synchronized(lock) {
            state.value = devices.sortedBy { it.deviceName.lowercase() }
            persist(devices)
        }
    }

    private fun load(): List<PairingManager.PairedDevice> {
        val raw = preferences.getString(KEY_DEVICES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val json = array.optJSONObject(index) ?: return@mapNotNull null
                val deviceId = json.optString("deviceId")
                val token = json.optString("deviceToken")
                if (deviceId.isBlank() || token.isBlank()) return@mapNotNull null
                PairingManager.PairedDevice(
                    deviceId = deviceId,
                    deviceName = json.optString("deviceName").ifBlank { deviceId },
                    deviceToken = token,
                    pairedAtMillis = json.optLong("pairedAtMillis", 0L),
                    lastSeenMillis = json.optLong("lastSeenMillis", 0L),
                )
            }
        }.getOrDefault(emptyList()).sortedBy { it.deviceName.lowercase() }
    }

    private fun persist(devices: List<PairingManager.PairedDevice>) {
        val array = JSONArray()
        devices.forEach { device ->
            array.put(
                JSONObject()
                    .put("deviceId", device.deviceId)
                    .put("deviceName", device.deviceName)
                    .put("deviceToken", device.deviceToken)
                    .put("pairedAtMillis", device.pairedAtMillis)
                    .put("lastSeenMillis", device.lastSeenMillis),
            )
        }
        preferences.edit { putString(KEY_DEVICES, array.toString()) }
    }

    companion object {
        private const val KEY_DEVICES = "paired_devices_v1"
    }
}
