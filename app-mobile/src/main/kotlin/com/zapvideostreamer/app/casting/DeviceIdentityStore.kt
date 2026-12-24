package com.zapvideostreamer.app.casting

import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import java.util.UUID

class DeviceIdentityStore(
    private val preferences: SharedPreferences,
) {
    fun deviceId(): String {
        val existing = preferences.getString(KEY_DEVICE_ID, null)
        if (!existing.isNullOrBlank()) return existing
        val generated = UUID.randomUUID().toString()
        preferences.edit { putString(KEY_DEVICE_ID, generated) }
        return generated
    }

    fun deviceName(): String {
        val existing = preferences.getString(KEY_DEVICE_NAME, null)
        if (!existing.isNullOrBlank()) return existing
        val generated =
            listOf(Build.MANUFACTURER.orEmpty().trim(), Build.MODEL.orEmpty().trim())
                .filter { it.isNotEmpty() }
                .joinToString(" ")
                .ifBlank { "Android phone" }
        preferences.edit { putString(KEY_DEVICE_NAME, generated) }
        return generated
    }

    companion object {
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
    }
}
