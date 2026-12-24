package com.zapvideostreamer.core.adblock.shields

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class SiteShieldsConfig(
    val host: String,
    val shieldsEnabled: Boolean = true,
    val blockAdsAndTrackers: Boolean = true,
    val cosmeticFiltering: Boolean = true,
    val scriptletsEnabled: Boolean = true,
) {
    val isAllowlisted: Boolean
        get() = !shieldsEnabled

    companion object {
        fun defaultFor(host: String): SiteShieldsConfig = SiteShieldsConfig(host = SiteHost.key(host))
    }
}

interface ShieldsSettingsStore {
    val settings: StateFlow<Map<String, SiteShieldsConfig>>

    fun get(host: String): SiteShieldsConfig

    fun update(config: SiteShieldsConfig)
}

class InMemoryShieldsSettingsStore(
    initial: Map<String, SiteShieldsConfig> = emptyMap(),
) : ShieldsSettingsStore {
    private val state =
        MutableStateFlow(
            initial
                .values
                .associateBy { SiteHost.key(it.host) }
                .mapValues { (host, config) -> config.copy(host = host) },
        )
    override val settings: StateFlow<Map<String, SiteShieldsConfig>> = state.asStateFlow()

    override fun get(host: String): SiteShieldsConfig {
        val normalized = SiteHost.key(host)
        return state.value[normalized] ?: SiteShieldsConfig.defaultFor(normalized)
    }

    override fun update(config: SiteShieldsConfig) {
        val normalized = SiteHost.key(config.host)
        if (normalized.isBlank()) return
        synchronized(this) {
            state.value = state.value + (normalized to config.copy(host = normalized))
        }
    }
}

class SharedPreferencesShieldsSettingsStore(
    private val preferences: SharedPreferences,
) : ShieldsSettingsStore {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    override val settings: StateFlow<Map<String, SiteShieldsConfig>> = state.asStateFlow()

    override fun get(host: String): SiteShieldsConfig {
        val normalized = SiteHost.key(host)
        return state.value[normalized] ?: SiteShieldsConfig.defaultFor(normalized)
    }

    override fun update(config: SiteShieldsConfig) {
        val normalized = SiteHost.key(config.host)
        if (normalized.isBlank()) return
        synchronized(lock) {
            val updated = state.value + (normalized to config.copy(host = normalized))
            state.value = updated
            preferences.edit().putString(KEY_SETTINGS, serialize(updated)).apply()
        }
    }

    private fun load(): Map<String, SiteShieldsConfig> {
        val raw = preferences.getString(KEY_SETTINGS, null) ?: return emptyMap()
        return runCatching {
            val root = JSONObject(raw)
            root.keys().asSequence().associateWith { host ->
                val json = root.optJSONObject(host) ?: JSONObject()
                SiteShieldsConfig(
                    host = SiteHost.key(host),
                    shieldsEnabled = json.optBoolean("shieldsEnabled", true),
                    blockAdsAndTrackers = json.optBoolean("blockAdsAndTrackers", true),
                    cosmeticFiltering = json.optBoolean("cosmeticFiltering", true),
                    scriptletsEnabled = json.optBoolean("scriptletsEnabled", true),
                )
            }
        }.getOrDefault(emptyMap())
    }

    private fun serialize(settings: Map<String, SiteShieldsConfig>): String {
        val root = JSONObject()
        settings.forEach { (host, config) ->
            root.put(
                host,
                JSONObject()
                    .put("shieldsEnabled", config.shieldsEnabled)
                    .put("blockAdsAndTrackers", config.blockAdsAndTrackers)
                    .put("cosmeticFiltering", config.cosmeticFiltering)
                    .put("scriptletsEnabled", config.scriptletsEnabled),
            )
        }
        return root.toString()
    }

    companion object {
        private const val KEY_SETTINGS = "site_settings_v1"

        fun create(context: Context): SharedPreferencesShieldsSettingsStore =
            SharedPreferencesShieldsSettingsStore(
                context.getSharedPreferences("adblock_shields", Context.MODE_PRIVATE),
            )
    }
}
