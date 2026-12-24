package com.zapvideostreamer.core.adblock.webview

import com.zapvideostreamer.core.adblock.engine.AdBlockEngine
import com.zapvideostreamer.core.adblock.shields.SiteHost
import com.zapvideostreamer.core.adblock.shields.SiteShieldsConfig
import java.util.Locale

data class NetworkRequest(
    val url: String,
    val sourceUrl: String,
    val requestType: String,
    val method: String = "GET",
    val isMainFrame: Boolean = false,
)

data class NetworkDecision(
    val blocked: Boolean,
    val rewrittenUrl: String? = null,
    val fromCache: Boolean = false,
    val important: Boolean = false,
    val exception: Boolean = false,
) {
    companion object {
        val Allow = NetworkDecision(blocked = false)
    }
}

data class DecisionCacheKey(
    val url: String,
    val sourceHost: String,
    val requestType: String,
    val method: String,
)

data class DecisionCacheStats(
    val hits: Long,
    val misses: Long,
    val size: Int,
)

class AdBlockDecisionCache(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(
        val decision: NetworkDecision,
        val storedAtMillis: Long,
    )

    private val lock = Any()
    private val entries = object : LinkedHashMap<DecisionCacheKey, Entry>(16, 0.75f, true) {}
    private var hits = 0L
    private var misses = 0L

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    fun get(key: DecisionCacheKey): NetworkDecision? =
        synchronized(lock) {
            val entry = entries[key]
            if (entry == null) {
                misses++
                null
            } else if (clock() - entry.storedAtMillis > ttlMillis) {
                entries.remove(key)
                misses++
                null
            } else {
                hits++
                entry.decision
            }
        }

    fun put(
        key: DecisionCacheKey,
        decision: NetworkDecision,
    ) {
        synchronized(lock) {
            entries[key] = Entry(decision.copy(fromCache = false), clock())
            while (entries.size > maxEntries) {
                val oldestKey = entries.keys.firstOrNull() ?: break
                entries.remove(oldestKey)
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
            hits = 0L
            misses = 0L
        }
    }

    fun size(): Int = synchronized(lock) { entries.size }

    fun stats(): DecisionCacheStats =
        synchronized(lock) {
            DecisionCacheStats(hits = hits, misses = misses, size = entries.size)
        }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 2048
        const val DEFAULT_TTL_MILLIS = 5L * 60L * 1000L
    }
}

class AdBlockRequestInterceptor(
    private val engineProvider: () -> AdBlockEngine,
    private val configProvider: (String) -> SiteShieldsConfig,
    private val onRequestBlocked: (String) -> Unit = {},
    val decisionCache: AdBlockDecisionCache = AdBlockDecisionCache(),
) {
    fun intercept(request: NetworkRequest): NetworkDecision {
        val siteHost =
            SiteHost
                .fromUrl(request.sourceUrl)
                .ifBlank { SiteHost.fromUrl(request.url) }
        val config = configProvider(siteHost)
        val engine = engineProvider()
        return when {
            !config.shieldsEnabled || !config.blockAdsAndTrackers -> NetworkDecision.Allow
            !engine.isAvailable -> NetworkDecision.Allow
            else -> evaluateCached(engine, request, siteHost)
        }
    }

    private fun evaluateCached(
        engine: AdBlockEngine,
        request: NetworkRequest,
        siteHost: String,
    ): NetworkDecision {
        val sourceHost = SiteHost.fromUrl(request.sourceUrl)
        val key =
            DecisionCacheKey(
                url = request.url,
                sourceHost = sourceHost,
                requestType = request.requestType,
                method = request.method.uppercase(Locale.ROOT),
            )
        val cached = decisionCache.get(key)
        if (cached != null) {
            if (cached.blocked) onRequestBlocked(siteHost)
            return cached.copy(fromCache = true)
        }

        val result = engine.checkNetworkRequest(request.url, request.sourceUrl, request.requestType, request.method)
        val decision =
            NetworkDecision(
                blocked = result.blocked,
                rewrittenUrl = result.rewrittenUrl,
                important = result.important,
                exception = result.exception,
            )
        decisionCache.put(key, decision)
        if (decision.blocked) onRequestBlocked(siteHost)
        return decision
    }

    fun clearCache() {
        decisionCache.clear()
    }
}
