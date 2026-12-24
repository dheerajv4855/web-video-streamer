package com.zapvideostreamer.app.casting

import android.content.SharedPreferences
import androidx.core.content.edit
import com.zapvideostreamer.core.cast.PairedReceiver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class PairedReceiverStore(
    private val preferences: SharedPreferences,
) {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    val devices: StateFlow<List<PairedReceiver>> = state.asStateFlow()

    fun upsert(receiver: PairedReceiver) {
        synchronized(lock) {
            val updated = (state.value.filterNot { it.id == receiver.id } + receiver).sortedBy { it.name.lowercase() }
            state.value = updated
            persist(updated)
        }
    }

    fun remove(id: String) {
        synchronized(lock) {
            val updated = state.value.filterNot { it.id == id }
            state.value = updated
            persist(updated)
        }
    }

    fun updateLastSeen(
        id: String,
        lastSeenMillis: Long,
    ) {
        synchronized(lock) {
            val updated = state.value.map { if (it.id == id) it.copy(lastSeenMillis = lastSeenMillis) else it }
            state.value = updated
            persist(updated)
        }
    }

    fun find(id: String): PairedReceiver? = state.value.firstOrNull { it.id == id }

    private fun load(): List<PairedReceiver> {
        val raw = preferences.getString(KEY_DEVICES, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val json = array.optJSONObject(index) ?: return@mapNotNull null
                val host = json.optString("host")
                val token = json.optString("deviceToken")
                if (host.isBlank() || token.isBlank()) return@mapNotNull null
                PairedReceiver(
                    id = json.optString("id").ifBlank { host },
                    name = json.optString("name").ifBlank { host },
                    host = host,
                    port = json.optInt("port", 0),
                    deviceToken = token,
                    receiverId = json.optStringOrNull("receiverId"),
                    protocolVersion = json.optInt("protocolVersion", 1),
                    pairedAtMillis = json.optLong("pairedAtMillis", 0L),
                    lastSeenMillis = json.optLong("lastSeenMillis", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(devices: List<PairedReceiver>) {
        val array = JSONArray()
        devices.forEach { receiver ->
            array.put(
                JSONObject()
                    .put("id", receiver.id)
                    .put("name", receiver.name)
                    .put("host", receiver.host)
                    .put("port", receiver.port)
                    .put("deviceToken", receiver.deviceToken)
                    .put("receiverId", receiver.receiverId ?: JSONObject.NULL)
                    .put("protocolVersion", receiver.protocolVersion)
                    .put("pairedAtMillis", receiver.pairedAtMillis)
                    .put("lastSeenMillis", receiver.lastSeenMillis),
            )
        }
        preferences.edit { putString(KEY_DEVICES, array.toString()) }
    }

    private fun JSONObject.optStringOrNull(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    companion object {
        private const val KEY_DEVICES = "paired_receivers_v1"
    }
}
