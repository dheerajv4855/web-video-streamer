package com.zapvideostreamer.core.adblock

import com.zapvideostreamer.core.adblock.engine.AdBlockEngine
import com.zapvideostreamer.core.adblock.engine.CosmeticResources
import com.zapvideostreamer.core.adblock.engine.RequestTypeClassifier
import com.zapvideostreamer.core.adblock.filters.FilterListManager
import com.zapvideostreamer.core.adblock.filters.FilterListManagerState
import com.zapvideostreamer.core.adblock.filters.FilterListUpdateResult
import com.zapvideostreamer.core.adblock.inject.PageInjectionScriptBuilder
import com.zapvideostreamer.core.adblock.inject.ScriptletOptions
import com.zapvideostreamer.core.adblock.shields.BlockedStatsSnapshot
import com.zapvideostreamer.core.adblock.shields.BlockedStatsStore
import com.zapvideostreamer.core.adblock.shields.ShieldsSettingsStore
import com.zapvideostreamer.core.adblock.shields.SiteHost
import com.zapvideostreamer.core.adblock.shields.SiteShieldsConfig
import com.zapvideostreamer.core.adblock.webview.AdBlockDecisionCache
import com.zapvideostreamer.core.adblock.webview.AdBlockRequestInterceptor
import com.zapvideostreamer.core.adblock.webview.NavigationBlockReason
import com.zapvideostreamer.core.adblock.webview.NavigationDecision
import com.zapvideostreamer.core.adblock.webview.NetworkDecision
import com.zapvideostreamer.core.adblock.webview.NetworkRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

@Suppress("TooManyFunctions")
class AdBlockController(
    private val engine: AdBlockEngine,
    private val filterListManager: FilterListManager,
    private val shieldsSettings: ShieldsSettingsStore,
    private val blockedStats: BlockedStatsStore,
    private val resourcesJsonProvider: () -> String,
    val decisionCache: AdBlockDecisionCache = AdBlockDecisionCache(),
) : AutoCloseable {
    private val initMutex = Mutex()

    @Volatile
    private var initialized = false

    private val cosmeticLock = Any()
    private val cosmeticCache = object : LinkedHashMap<String, CosmeticResources>(16, 0.75f, true) {}

    private val requestInterceptor =
        AdBlockRequestInterceptor(
            engineProvider = { engine },
            configProvider = { host -> shieldsSettings.get(host) },
            onRequestBlocked = { host -> blockedStats.recordBlockedRequest(host) },
            decisionCache = decisionCache,
        )

    val siteSettings: StateFlow<Map<String, SiteShieldsConfig>>
        get() = shieldsSettings.settings

    val stats: StateFlow<BlockedStatsSnapshot>
        get() = blockedStats.stats

    val filterLists: StateFlow<FilterListManagerState>
        get() = filterListManager.state

    val isEngineAvailable: Boolean
        get() = engine.isAvailable

    suspend fun initialize() {
        if (initialized) return
        initMutex.withLock {
            if (initialized) return
            withContext(Dispatchers.IO) {
                val resources = runCatching { resourcesJsonProvider() }.getOrDefault("")
                if (resources.isNotBlank()) {
                    engine.loadResources(resources)
                }
                filterListManager.initialize()
            }
            initialized = true
        }
    }

    suspend fun updateFilterLists(force: Boolean = false): FilterListUpdateResult {
        val result = filterListManager.update(force)
        if (result.hasChanges) {
            decisionCache.clear()
            clearCosmeticCache()
        }
        return result
    }

    suspend fun setFilterListEnabled(
        listId: String,
        enabled: Boolean,
    ) {
        filterListManager.setListEnabled(listId, enabled)
        decisionCache.clear()
        clearCosmeticCache()
    }

    fun siteConfig(host: String): SiteShieldsConfig = shieldsSettings.get(host)

    fun updateSiteConfig(
        host: String,
        transform: (SiteShieldsConfig) -> SiteShieldsConfig,
    ) {
        val current = shieldsSettings.get(host)
        val updated = transform(current).copy(host = current.host)
        shieldsSettings.update(updated)
        decisionCache.clear()
        clearCosmeticCache()
    }

    fun setSiteEnabled(
        host: String,
        enabled: Boolean,
    ) {
        updateSiteConfig(host) { it.copy(shieldsEnabled = enabled) }
    }

    fun evaluateNetworkRequest(request: NetworkRequest): NetworkDecision = requestInterceptor.intercept(request)

    fun isUrlBlockedSilently(
        url: String,
        sourceUrl: String,
        requestType: String,
    ): Boolean {
        val host = SiteHost.fromUrl(sourceUrl).ifBlank { SiteHost.fromUrl(url) }
        val config = shieldsSettings.get(host)
        val protectionEnabled = config.shieldsEnabled && config.blockAdsAndTrackers
        return engine.isAvailable &&
            protectionEnabled &&
            engine.checkNetworkRequest(url, sourceUrl, requestType).blocked
    }

    fun evaluateNavigation(
        url: String,
        pageUrl: String?,
        isMainFrame: Boolean,
    ): NavigationDecision {
        val scheme = schemeOf(url)
        return when {
            scheme != null && scheme !in ALLOWED_NAVIGATION_SCHEMES ->
                NavigationDecision.block(NavigationBlockReason.NON_WEB_SCHEME, url)
            scheme != "http" && scheme != "https" -> NavigationDecision.allow()
            else -> evaluateHttpNavigation(url, pageUrl, isMainFrame)
        }
    }

    private fun evaluateHttpNavigation(
        url: String,
        pageUrl: String?,
        isMainFrame: Boolean,
    ): NavigationDecision {
        val sourceUrl = pageUrl?.takeIf(::isHttpUrl) ?: url
        val requestType = if (isMainFrame) RequestTypeClassifier.DOCUMENT else RequestTypeClassifier.SUBDOCUMENT
        val decision =
            evaluateNetworkRequest(
                NetworkRequest(
                    url = url,
                    sourceUrl = sourceUrl,
                    requestType = requestType,
                    method = "GET",
                    isMainFrame = isMainFrame,
                ),
            )
        return if (decision.blocked) {
            NavigationDecision.block(NavigationBlockReason.AD_RULE, url)
        } else {
            NavigationDecision.allow(decision.rewrittenUrl)
        }
    }

    fun cosmeticResourcesFor(pageUrl: String): CosmeticResources {
        val config = shieldsSettings.get(SiteHost.fromUrl(pageUrl))
        if (!config.shieldsEnabled || !config.cosmeticFiltering) return CosmeticResources.Empty
        return cachedCosmeticResources(pageUrl)
    }

    fun hiddenClassIdSelectors(
        pageUrl: String,
        classes: List<String>,
        ids: List<String>,
    ): List<String> {
        val config = shieldsSettings.get(SiteHost.fromUrl(pageUrl))
        if (!config.shieldsEnabled || !config.cosmeticFiltering || !engine.isAvailable) return emptyList()
        val resources = cachedCosmeticResources(pageUrl)
        return engine.hiddenClassIdSelectors(classes, ids, resources.exceptions.toSet())
    }

    fun buildPageInjectionScript(pageUrl: String): String {
        val config = shieldsSettings.get(SiteHost.fromUrl(pageUrl))
        return if (!isHttpUrl(pageUrl) || !config.shieldsEnabled) {
            ""
        } else {
            buildInjectionScript(pageUrl, config)
        }
    }

    private fun buildInjectionScript(
        pageUrl: String,
        config: SiteShieldsConfig,
    ): String {
        val resources =
            if (config.cosmeticFiltering || config.scriptletsEnabled) {
                cachedCosmeticResources(pageUrl)
            } else {
                CosmeticResources.Empty
            }
        val options = if (config.scriptletsEnabled) ScriptletOptions() else ScriptletOptions.Disabled
        return PageInjectionScriptBuilder.build(
            cosmeticResources = resources,
            options = options,
            includeCosmetic = config.cosmeticFiltering,
            includeEngineScriptlets = config.scriptletsEnabled,
            genericSelectorsEnabled = config.cosmeticFiltering && !resources.generichide,
        )
    }

    fun recordCosmeticHidden(
        pageUrl: String?,
        count: Int,
    ) {
        if (count <= 0) return
        val host = SiteHost.fromUrl(pageUrl)
        blockedStats.recordHiddenElements(host, count.toLong().coerceAtMost(MAX_COSMETIC_REPORT))
    }

    fun resetStats() {
        blockedStats.reset()
    }

    override fun close() {
        engine.close()
    }

    private fun cachedCosmeticResources(pageUrl: String): CosmeticResources {
        synchronized(cosmeticLock) {
            cosmeticCache[pageUrl]?.let { return it }
        }
        val loaded = if (engine.isAvailable) engine.cosmeticResources(pageUrl) else CosmeticResources.Empty
        synchronized(cosmeticLock) {
            cosmeticCache[pageUrl] = loaded
            while (cosmeticCache.size > MAX_COSMETIC_CACHE_ENTRIES) {
                val oldestKey = cosmeticCache.keys.firstOrNull() ?: break
                cosmeticCache.remove(oldestKey)
            }
        }
        return loaded
    }

    private fun clearCosmeticCache() {
        synchronized(cosmeticLock) {
            cosmeticCache.clear()
        }
    }

    private fun isHttpUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    private fun schemeOf(url: String): String? {
        val trimmed = url.trim()
        val colon = trimmed.indexOf(':')
        if (trimmed.isEmpty() || colon <= 0) return null
        val scheme = trimmed.substring(0, colon).lowercase(Locale.ROOT)
        return scheme.takeIf { SCHEME_PATTERN.matches(it) }
    }

    companion object {
        private const val MAX_COSMETIC_CACHE_ENTRIES = 32
        private const val MAX_COSMETIC_REPORT = 10_000L
        private val SCHEME_PATTERN = Regex("[a-z][a-z0-9+.-]*")
        private val ALLOWED_NAVIGATION_SCHEMES = setOf("http", "https", "about", "blob", "data")
    }
}
