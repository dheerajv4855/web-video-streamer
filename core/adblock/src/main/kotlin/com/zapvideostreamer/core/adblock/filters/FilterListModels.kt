package com.zapvideostreamer.core.adblock.filters

enum class FilterListCategory {
    ADS,
    PRIVACY,
    ANNOYANCES,
    SECURITY,
    CUSTOM,
}

data class FilterListDescriptor(
    val id: String,
    val title: String,
    val description: String,
    val url: String,
    val category: FilterListCategory,
    val enabledByDefault: Boolean = true,
    val bundledAssetPath: String? = null,
)

enum class FilterListSource {
    BUNDLED,
    CACHE,
    MISSING,
}

data class FilterListStatus(
    val descriptor: FilterListDescriptor,
    val enabled: Boolean,
    val source: FilterListSource,
    val fetchedAtMillis: Long? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val ruleCount: Int = 0,
    val lastError: String? = null,
)

data class FilterListManagerState(
    val lists: List<FilterListStatus> = emptyList(),
    val isUpdating: Boolean = false,
    val engineLoaded: Boolean = false,
    val engineAvailable: Boolean = true,
    val lastUpdatedMillis: Long? = null,
    val error: String? = null,
)

data class FilterListUpdateResult(
    val updatedIds: List<String> = emptyList(),
    val notModifiedIds: List<String> = emptyList(),
    val failed: Map<String, String> = emptyMap(),
) {
    val hasChanges: Boolean
        get() = updatedIds.isNotEmpty()
}
