package com.zapvideostreamer.app.browser

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class BrowserSettingsStore(
    private val preferences: SharedPreferences,
) {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    val settings: StateFlow<BrowserSettings> = state.asStateFlow()

    fun update(transform: (BrowserSettings) -> BrowserSettings) {
        synchronized(lock) {
            val updated = transform(state.value)
            state.value = updated
            preferences.edit {
                putString(KEY_HOME_PAGE, updated.homePage)
                putString(KEY_SEARCH_ENGINE, updated.searchEngine.id)
                putString(KEY_USER_AGENT_MODE, updated.userAgentMode.name)
                putString(KEY_CUSTOM_USER_AGENT, updated.customUserAgent)
            }
        }
    }

    private fun load(): BrowserSettings {
        val defaults = BrowserSettings()
        return BrowserSettings(
            homePage = preferences.getString(KEY_HOME_PAGE, defaults.homePage) ?: defaults.homePage,
            searchEngine = SearchEngine.fromId(preferences.getString(KEY_SEARCH_ENGINE, defaults.searchEngine.id)),
            userAgentMode =
                UserAgentMode.fromName(
                    preferences.getString(KEY_USER_AGENT_MODE, defaults.userAgentMode.name),
                ),
            customUserAgent = preferences.getString(KEY_CUSTOM_USER_AGENT, defaults.customUserAgent).orEmpty(),
        )
    }

    companion object {
        private const val KEY_HOME_PAGE = "home_page"
        private const val KEY_SEARCH_ENGINE = "search_engine"
        private const val KEY_USER_AGENT_MODE = "user_agent_mode"
        private const val KEY_CUSTOM_USER_AGENT = "custom_user_agent"
    }
}

class HistoryStore(
    private val preferences: SharedPreferences,
) {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    val entries: StateFlow<List<HistoryEntry>> = state.asStateFlow()

    fun add(
        url: String,
        title: String,
    ) {
        if (url.isBlank()) return
        synchronized(lock) {
            val entry =
                HistoryEntry(
                    url = url,
                    title = title.ifBlank { url },
                    visitedAtMillis = System.currentTimeMillis(),
                )
            val updated = (listOf(entry) + state.value.filterNot { it.url == url }).take(MAX_ENTRIES)
            state.value = updated
            persist(updated)
        }
    }

    fun remove(url: String) {
        synchronized(lock) {
            val updated = state.value.filterNot { it.url == url }
            state.value = updated
            persist(updated)
        }
    }

    fun clear() {
        synchronized(lock) {
            state.value = emptyList()
            preferences.edit { remove(KEY_HISTORY) }
        }
    }

    private fun load(): List<HistoryEntry> {
        val raw = preferences.getString(KEY_HISTORY, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val json = array.optJSONObject(index) ?: return@mapNotNull null
                val url = json.optString("url")
                if (url.isBlank()) return@mapNotNull null
                HistoryEntry(
                    url = url,
                    title = json.optString("title", url),
                    visitedAtMillis = json.optLong("visitedAtMillis", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(entries: List<HistoryEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("url", entry.url)
                    .put("title", entry.title)
                    .put("visitedAtMillis", entry.visitedAtMillis),
            )
        }
        preferences.edit { putString(KEY_HISTORY, array.toString()) }
    }

    companion object {
        private const val KEY_HISTORY = "history_v1"
        private const val MAX_ENTRIES = 500
    }
}

class BookmarksStore(
    private val preferences: SharedPreferences,
) {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    val entries: StateFlow<List<BookmarkEntry>> = state.asStateFlow()

    fun toggle(
        url: String,
        title: String,
    ): Boolean {
        if (url.isBlank()) return false
        synchronized(lock) {
            val existing = state.value.firstOrNull { it.url == url }
            val updated =
                if (existing != null) {
                    state.value.filterNot { it.url == url }
                } else {
                    listOf(
                        BookmarkEntry(
                            url = url,
                            title = title.ifBlank { url },
                            createdAtMillis = System.currentTimeMillis(),
                        ),
                    ) + state.value
                }
            state.value = updated
            persist(updated)
            return existing == null
        }
    }

    fun remove(url: String) {
        synchronized(lock) {
            val updated = state.value.filterNot { it.url == url }
            state.value = updated
            persist(updated)
        }
    }

    private fun load(): List<BookmarkEntry> {
        val raw = preferences.getString(KEY_BOOKMARKS, null) ?: return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val json = array.optJSONObject(index) ?: return@mapNotNull null
                val url = json.optString("url")
                if (url.isBlank()) return@mapNotNull null
                BookmarkEntry(
                    url = url,
                    title = json.optString("title", url),
                    createdAtMillis = json.optLong("createdAtMillis", 0L),
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(entries: List<BookmarkEntry>) {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("url", entry.url)
                    .put("title", entry.title)
                    .put("createdAtMillis", entry.createdAtMillis),
            )
        }
        preferences.edit { putString(KEY_BOOKMARKS, array.toString()) }
    }

    companion object {
        private const val KEY_BOOKMARKS = "bookmarks_v1"
    }
}
