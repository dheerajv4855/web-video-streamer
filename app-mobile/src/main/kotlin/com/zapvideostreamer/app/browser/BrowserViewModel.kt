package com.zapvideostreamer.app.browser

import android.app.Application
import android.webkit.CookieManager
import android.webkit.WebSettings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zapvideostreamer.app.casting.CastingRuntime
import com.zapvideostreamer.app.casting.ChromecastManager
import com.zapvideostreamer.app.casting.ReceiverCastState
import com.zapvideostreamer.core.adblock.AdBlockController
import com.zapvideostreamer.core.adblock.AdBlockRuntime
import com.zapvideostreamer.core.adblock.engine.RequestTypeClassifier
import com.zapvideostreamer.core.cast.PairedReceiver
import com.zapvideostreamer.core.playlist.MediaStream
import com.zapvideostreamer.core.sniff.HttpUrlConnectionManifestFetcher
import com.zapvideostreamer.core.sniff.MediaRequestInfo
import com.zapvideostreamer.core.sniff.MediaSniffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.UUID

@Suppress("TooManyFunctions")
class BrowserViewModel(
    application: Application,
) : AndroidViewModel(application) {
    val adBlockController: AdBlockController = AdBlockRuntime.get(application).controller
    private val castingRuntime = CastingRuntime.get(application)
    val chromecast: ChromecastManager = castingRuntime.chromecast
    val pairedReceivers: StateFlow<List<PairedReceiver>> = castingRuntime.pairedReceiverStore.devices
    val receiverCastState: StateFlow<ReceiverCastState> = castingRuntime.receiverCastState

    private val settingsStore =
        BrowserSettingsStore(application.getSharedPreferences("browser_settings", 0))
    private val historyStore =
        HistoryStore(application.getSharedPreferences("browser_history", 0))
    private val bookmarksStore =
        BookmarksStore(application.getSharedPreferences("browser_bookmarks", 0))
    private val mediaFavoritesStore =
        MediaFavoritesStore(application.getSharedPreferences("browser_media_favorites", 0))
    private val siteDataManager = SiteDataManager(application)
    private val downloadsRepository = DownloadRepository(application, viewModelScope)

    val settings: StateFlow<BrowserSettings> = settingsStore.settings
    val history: StateFlow<List<HistoryEntry>> = historyStore.entries
    val bookmarks: StateFlow<List<BookmarkEntry>> = bookmarksStore.entries
    val favoriteMedia: StateFlow<List<MediaStream>> = mediaFavoritesStore.streams
    val downloads: StateFlow<List<DownloadItem>> = downloadsRepository.downloads

    private val inspectingMediaIds = Collections.synchronizedSet(mutableSetOf<String>())

    private val mediaSniffer =
        MediaSniffer(
            manifestFetcher = HttpUrlConnectionManifestFetcher(),
            requestFilter = { url, pageUrl ->
                !adBlockController.isUrlBlockedSilently(
                    url = url,
                    sourceUrl = pageUrl,
                    requestType = RequestTypeClassifier.classify(url, acceptOrType = null, isMainFrame = false),
                )
            },
            cookieProvider = { url -> CookieManager.getInstance().getCookie(url) },
            userAgentProvider = {
                resolveUserAgent(WebSettings.getDefaultUserAgent(getApplication()))
            },
        )
    val mediaStreams: StateFlow<List<MediaStream>> = mediaSniffer.streams

    private val initialTab = createTab(settings.value.homePage, isPrivate = false)
    private val _browserState = MutableStateFlow(BrowserState(listOf(initialTab), initialTab.id))
    val browserState: StateFlow<BrowserState> = _browserState.asStateFlow()

    fun resolveAddress(input: String): String? = AddressParser.resolve(input, settings.value.searchEngine)

    fun resolveUserAgent(defaultUserAgent: String): String =
        when (settings.value.userAgentMode) {
            UserAgentMode.DEFAULT -> defaultUserAgent
            UserAgentMode.DESKTOP -> BrowserSettings.DESKTOP_USER_AGENT
            UserAgentMode.CUSTOM -> settings.value.customUserAgent.ifBlank { defaultUserAgent }
        }

    fun updateSettings(transform: (BrowserSettings) -> BrowserSettings) {
        settingsStore.update(transform)
    }

    fun setDesktopSiteEnabled(enabled: Boolean) {
        updateSettings {
            it.copy(userAgentMode = if (enabled) UserAgentMode.DESKTOP else UserAgentMode.DEFAULT)
        }
    }

    fun openNewTab(
        url: String = settings.value.homePage,
        isPrivate: Boolean = false,
    ): String {
        val tab = createTab(url.ifBlank { settings.value.homePage }, isPrivate)
        _browserState.update { state ->
            state.copy(tabs = state.tabs + tab, activeTabId = tab.id)
        }
        return tab.id
    }

    fun selectTab(tabId: String) {
        _browserState.update { state ->
            if (state.tabs.none { it.id == tabId }) state else state.copy(activeTabId = tabId)
        }
    }

    fun closeTab(tabId: String) {
        val current = _browserState.value
        val closing = current.tabs.firstOrNull { it.id == tabId } ?: return
        val remaining = current.tabs.filterNot { it.id == tabId }
        val newTabs: List<BrowserTab>
        val newActiveId: String
        if (remaining.isEmpty()) {
            val fresh = createTab(settings.value.homePage, isPrivate = false)
            newTabs = listOf(fresh)
            newActiveId = fresh.id
        } else {
            newTabs = remaining
            newActiveId =
                if (current.activeTabId == tabId) {
                    val closedIndex = current.tabs.indexOfFirst { it.id == tabId }
                    remaining[minOf(closedIndex, remaining.lastIndex)].id
                } else {
                    current.activeTabId
                }
        }
        _browserState.value = BrowserState(newTabs, newActiveId)
        if (closing.isPrivate && newTabs.none { it.isPrivate }) {
            siteDataManager.clearPrivateBrowsingData()
        }
    }

    fun updateActiveTab(transform: (BrowserTab) -> BrowserTab) {
        _browserState.update { state ->
            state.copy(
                tabs =
                    state.tabs.map { tab ->
                        if (tab.id == state.activeTabId) transform(tab) else tab
                    },
            )
        }
    }

    fun onPageStarted(url: String) {
        mediaSniffer.clear()
        inspectingMediaIds.clear()
        updateActiveTab {
            it.copy(
                url = url,
                isLoading = true,
                progress = 0,
                errorMessage = null,
            )
        }
    }

    fun onPageProgress(progress: Int) {
        updateActiveTab { it.copy(progress = progress.coerceIn(0, 100)) }
    }

    fun onPageFinished(
        url: String,
        title: String,
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        val active = _browserState.value.activeTab
        val resolvedTitle = title.ifBlank { active.title.ifBlank { url } }
        updateActiveTab {
            it.copy(
                url = url,
                title = resolvedTitle,
                isLoading = false,
                progress = 100,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
        }
        if (!active.isPrivate && isWebUrl(url)) {
            historyStore.add(url, resolvedTitle)
        }
    }

    fun onPageError(message: String) {
        updateActiveTab {
            it.copy(
                isLoading = false,
                errorMessage = message,
            )
        }
    }

    fun updateNavigationState(
        canGoBack: Boolean,
        canGoForward: Boolean,
    ) {
        updateActiveTab {
            it.copy(canGoBack = canGoBack, canGoForward = canGoForward)
        }
    }

    fun toggleBookmark(
        url: String,
        title: String,
    ): Boolean = bookmarksStore.toggle(url, title)

    fun removeBookmark(url: String) {
        bookmarksStore.remove(url)
    }

    fun removeHistory(url: String) {
        historyStore.remove(url)
    }

    fun clearHistory() {
        historyStore.clear()
    }

    fun enqueueDownload(
        url: String,
        fileName: String,
        mimeType: String?,
        userAgent: String?,
    ) {
        downloadsRepository.enqueue(url, fileName, mimeType, userAgent)
    }

    fun cancelDownload(workId: String) {
        downloadsRepository.cancel(workId)
    }

    fun clearSiteData(hostOrUrl: String) {
        siteDataManager.clearSiteData(hostOrUrl)
    }

    fun clearAllSiteData() {
        siteDataManager.clearAllSiteData()
    }

    fun cookieNames(hostOrUrl: String): List<String> = siteDataManager.cookieNames(hostOrUrl)

    fun onMediaNetworkRequest(
        url: String,
        headers: Map<String, String>,
        method: String,
    ) {
        val pageUrl = _browserState.value.activeTab.url
        val stream =
            mediaSniffer.onNetworkRequest(
                MediaRequestInfo(
                    url = url,
                    pageUrl = pageUrl,
                    method = method,
                    headers = headers,
                ),
            )
        maybeInspectMedia(listOfNotNull(stream))
    }

    fun onMediaJsReport(
        payload: String,
        pageUrl: String,
    ) {
        val affected = mediaSniffer.onJsReport(payload, pageUrl)
        maybeInspectMedia(affected)
    }

    fun refreshMedia() {
        val candidates = mediaSniffer.streams.value.filter { it.needsInspection() }
        viewModelScope.launch {
            for (stream in candidates) {
                inspectMediaStream(stream.id)
            }
        }
    }

    fun removeMediaStream(streamId: String) {
        mediaSniffer.removeStream(streamId)
    }

    fun clearMediaStreams() {
        mediaSniffer.clear()
    }

    fun toggleMediaFavorite(stream: MediaStream) {
        mediaFavoritesStore.toggle(stream)
    }

    fun castToChromecast(stream: MediaStream) {
        chromecast.castStream(stream)
    }

    fun castToReceiver(
        receiver: PairedReceiver,
        stream: MediaStream,
    ) {
        viewModelScope.launch { castingRuntime.castToReceiver(receiver, stream) }
    }

    fun toggleReceiverPlayback() {
        castingRuntime.receiverTogglePlayPause()
    }

    fun seekReceiverBy(deltaMillis: Long) {
        castingRuntime.receiverSeekBy(deltaMillis)
    }

    fun seekReceiverTo(positionMs: Long) {
        castingRuntime.receiverSeekTo(positionMs)
    }

    fun stopReceiverCast() {
        castingRuntime.stopSession()
    }

    private fun maybeInspectMedia(streams: List<MediaStream>) {
        for (stream in streams) {
            if (stream.needsInspection() && inspectingMediaIds.add(stream.id)) {
                viewModelScope.launch {
                    try {
                        mediaSniffer.inspectManifest(stream.id)
                    } finally {
                        inspectingMediaIds.remove(stream.id)
                    }
                }
            }
        }
    }

    private suspend fun inspectMediaStream(streamId: String) {
        if (inspectingMediaIds.add(streamId)) {
            try {
                mediaSniffer.inspectManifest(streamId)
            } finally {
                inspectingMediaIds.remove(streamId)
            }
        }
    }

    private fun MediaStream.needsInspection(): Boolean =
        (type.isManifest || player != null) && hls == null && dash == null

    private fun createTab(
        url: String,
        isPrivate: Boolean,
    ): BrowserTab =
        BrowserTab(
            id = UUID.randomUUID().toString(),
            url = url,
            title = "New tab",
            isPrivate = isPrivate,
        )

    private fun isWebUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")
}
