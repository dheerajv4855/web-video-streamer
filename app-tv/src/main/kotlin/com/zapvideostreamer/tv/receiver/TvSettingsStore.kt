package com.zapvideostreamer.tv.receiver

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

data class TvSettings(
    val deviceName: String = DEFAULT_DEVICE_NAME,
    val autoDiscovery: Boolean = true,
) {
    companion object {
        const val DEFAULT_DEVICE_NAME = "ZapVideoStreamer TV"
    }
}

class TvSettingsStore(
    private val preferences: SharedPreferences,
) {
    private val lock = Any()
    private val receiverId: String = loadOrCreateReceiverId()
    private val state = MutableStateFlow(load())
    val settings: StateFlow<TvSettings> = state.asStateFlow()

    fun receiverId(): String = receiverId

    fun update(transform: (TvSettings) -> TvSettings) {
        synchronized(lock) {
            val updated =
                transform(state.value).let { settings ->
                    settings.copy(
                        deviceName =
                            settings.deviceName.trim().ifBlank { TvSettings.DEFAULT_DEVICE_NAME },
                    )
                }
            state.value = updated
            preferences.edit {
                putString(KEY_DEVICE_NAME, updated.deviceName)
                putBoolean(KEY_AUTO_DISCOVERY, updated.autoDiscovery)
            }
        }
    }

    private fun load(): TvSettings =
        TvSettings(
            deviceName =
                preferences.getString(KEY_DEVICE_NAME, TvSettings.DEFAULT_DEVICE_NAME)
                    ?.takeIf { it.isNotBlank() }
                    ?: TvSettings.DEFAULT_DEVICE_NAME,
            autoDiscovery = preferences.getBoolean(KEY_AUTO_DISCOVERY, true),
        )

    private fun loadOrCreateReceiverId(): String {
        val existing = preferences.getString(KEY_RECEIVER_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString()
        preferences.edit { putString(KEY_RECEIVER_ID, generated) }
        return generated
    }

    companion object {
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_AUTO_DISCOVERY = "auto_discovery"
        private const val KEY_RECEIVER_ID = "receiver_id"
    }
}
