package com.zapvideostreamer.app.browser

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class SearchEngine(
    val id: String,
    val title: String,
    val template: String,
) {
    DUCKDUCKGO(
        id = "duckduckgo",
        title = "DuckDuckGo",
        template = "https://duckduckgo.com/?q=%s",
    ),
    GOOGLE(
        id = "google",
        title = "Google",
        template = "https://www.google.com/search?q=%s",
    ),
    BING(
        id = "bing",
        title = "Bing",
        template = "https://www.bing.com/search?q=%s",
    ),
    ;

    fun searchUrl(query: String): String {
        val encoded = URLEncoder.encode(query, StandardCharsets.UTF_8.toString())
        return template.replace("%s", encoded)
    }

    companion object {
        fun fromId(id: String?): SearchEngine = entries.firstOrNull { it.id == id } ?: DUCKDUCKGO
    }
}

enum class UserAgentMode {
    DEFAULT,
    DESKTOP,
    CUSTOM,
    ;

    companion object {
        fun fromName(name: String?): UserAgentMode = entries.firstOrNull { it.name == name } ?: DEFAULT
    }
}

data class BrowserSettings(
    val homePage: String = DEFAULT_HOME_PAGE,
    val searchEngine: SearchEngine = SearchEngine.DUCKDUCKGO,
    val userAgentMode: UserAgentMode = UserAgentMode.DEFAULT,
    val customUserAgent: String = "",
) {
    companion object {
        const val DEFAULT_HOME_PAGE: String = "https://duckduckgo.com/"
        const val DESKTOP_USER_AGENT: String =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}

data class BrowserTab(
    val id: String,
    val url: String = "",
    val title: String = "New tab",
    val isPrivate: Boolean = false,
    val isLoading: Boolean = false,
    val progress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
)

data class BrowserState(
    val tabs: List<BrowserTab>,
    val activeTabId: String,
) {
    val activeTab: BrowserTab
        get() = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
}

data class HistoryEntry(
    val url: String,
    val title: String,
    val visitedAtMillis: Long,
)

data class BookmarkEntry(
    val url: String,
    val title: String,
    val createdAtMillis: Long,
)
