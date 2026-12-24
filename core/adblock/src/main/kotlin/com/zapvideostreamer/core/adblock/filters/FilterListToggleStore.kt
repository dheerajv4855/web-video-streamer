package com.zapvideostreamer.core.adblock.filters

import android.content.Context
import android.content.SharedPreferences

interface FilterListToggleStore {
    fun isEnabled(descriptor: FilterListDescriptor): Boolean

    fun setEnabled(
        listId: String,
        enabled: Boolean,
    )
}

class InMemoryFilterListToggleStore(
    initial: Map<String, Boolean> = emptyMap(),
) : FilterListToggleStore {
    private val overrides = initial.toMutableMap()

    override fun isEnabled(descriptor: FilterListDescriptor): Boolean =
        overrides[descriptor.id] ?: descriptor.enabledByDefault

    override fun setEnabled(
        listId: String,
        enabled: Boolean,
    ) {
        overrides[listId] = enabled
    }
}

class SharedPreferencesFilterListToggleStore(
    private val preferences: SharedPreferences,
) : FilterListToggleStore {
    override fun isEnabled(descriptor: FilterListDescriptor): Boolean =
        preferences.getBoolean(keyFor(descriptor.id), descriptor.enabledByDefault)

    override fun setEnabled(
        listId: String,
        enabled: Boolean,
    ) {
        preferences.edit().putBoolean(keyFor(listId), enabled).apply()
    }

    private fun keyFor(listId: String): String = "${PREFERENCES_PREFIX}$listId"

    companion object {
        private const val PREFERENCES_PREFIX = "enabled_"

        fun create(context: Context): SharedPreferencesFilterListToggleStore =
            SharedPreferencesFilterListToggleStore(
                context.getSharedPreferences("adblock_filter_lists", Context.MODE_PRIVATE),
            )
    }
}
