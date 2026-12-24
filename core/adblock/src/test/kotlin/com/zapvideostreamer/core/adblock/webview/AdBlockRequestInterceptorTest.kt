package com.zapvideostreamer.core.adblock.webview

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.adblock.FakeAdBlockEngine
import com.zapvideostreamer.core.adblock.engine.BlockDecision
import com.zapvideostreamer.core.adblock.shields.SiteShieldsConfig
import org.junit.Test

class AdBlockRequestInterceptorTest {
    private val engine = FakeAdBlockEngine()
    private val events = mutableListOf<String>()
    private val configs = mutableMapOf<String, SiteShieldsConfig>()

    private val interceptor =
        AdBlockRequestInterceptor(
            engineProvider = { engine },
            configProvider = { host -> configs[host] ?: SiteShieldsConfig.defaultFor(host) },
            onRequestBlocked = { host -> events += host },
        )

    private fun request(
        url: String = "https://ads.example.com/banner.js",
        sourceUrl: String = "https://news.example/article",
        type: String = "script",
    ) = NetworkRequest(url = url, sourceUrl = sourceUrl, requestType = type)

    @Test
    fun blocksMatchingRequestsAndCachesDecisions() {
        var engineCalls = 0
        engine.networkHandler = { url, _, _, _ ->
            engineCalls++
            BlockDecision(blocked = url.contains("ads.example.com"))
        }

        val first = interceptor.intercept(request())
        val second = interceptor.intercept(request())

        assertThat(first.blocked).isTrue()
        assertThat(first.fromCache).isFalse()
        assertThat(second.blocked).isTrue()
        assertThat(second.fromCache).isTrue()
        assertThat(engineCalls).isEqualTo(1)
        assertThat(events).containsExactly("news.example", "news.example")
    }

    @Test
    fun allowlistedSiteSkipsEngine() {
        configs["news.example"] = SiteShieldsConfig.defaultFor("news.example").copy(shieldsEnabled = false)
        var engineCalls = 0
        engine.networkHandler = { _, _, _, _ ->
            engineCalls++
            BlockDecision(blocked = true)
        }
        val decision = interceptor.intercept(request())
        assertThat(decision.blocked).isFalse()
        assertThat(engineCalls).isEqualTo(0)
        assertThat(events).isEmpty()
    }

    @Test
    fun disabledNetworkProtectionSkipsEngine() {
        configs["news.example"] =
            SiteShieldsConfig.defaultFor("news.example").copy(blockAdsAndTrackers = false)
        var engineCalls = 0
        engine.networkHandler = { _, _, _, _ ->
            engineCalls++
            BlockDecision(blocked = true)
        }
        assertThat(interceptor.intercept(request()).blocked).isFalse()
        assertThat(engineCalls).isEqualTo(0)
    }

    @Test
    fun unavailableEngineAllowsRequests() {
        engine.isAvailable = false
        assertThat(interceptor.intercept(request()).blocked).isFalse()
    }

    @Test
    fun returnsRewrittenUrlWithoutCountingAsBlocked() {
        engine.networkHandler = { _, _, _, _ ->
            BlockDecision(blocked = false, rewrittenUrl = "https://clean.example/page")
        }
        val decision = interceptor.intercept(request(url = "https://example.com/page?utm_source=x", type = "document"))
        assertThat(decision.blocked).isFalse()
        assertThat(decision.rewrittenUrl).isEqualTo("https://clean.example/page")
        assertThat(events).isEmpty()
    }

    @Test
    fun cacheKeyIncludesMethodAndRequestType() {
        var engineCalls = 0
        engine.networkHandler = { _, _, _, _ ->
            engineCalls++
            BlockDecision.Allow
        }
        interceptor.intercept(request(type = "script"))
        interceptor.intercept(request(type = "image"))
        interceptor.intercept(request(type = "script").copy(method = "POST"))
        assertThat(engineCalls).isEqualTo(3)
    }

    @Test
    fun clearCacheForcesNewLookup() {
        var engineCalls = 0
        engine.networkHandler = { _, _, _, _ ->
            engineCalls++
            BlockDecision(blocked = true)
        }
        interceptor.intercept(request())
        interceptor.intercept(request())
        interceptor.clearCache()
        interceptor.intercept(request())
        assertThat(engineCalls).isEqualTo(2)
    }

    @Test
    fun cachedDecisionOverheadStaysWithinBudget() {
        engine.networkHandler = { url, _, _, _ -> BlockDecision(blocked = url.contains("ads")) }
        var blockedCount = 0L
        val cache = AdBlockDecisionCache(maxEntries = 4096)
        val budgetInterceptor =
            AdBlockRequestInterceptor(
                engineProvider = { engine },
                configProvider = { SiteShieldsConfig.defaultFor(it) },
                onRequestBlocked = { blockedCount++ },
                decisionCache = cache,
            )
        val sample = request()
        repeat(100) { budgetInterceptor.intercept(sample) }
        val started = System.nanoTime()
        repeat(10_000) { budgetInterceptor.intercept(sample) }
        val averageNanos = (System.nanoTime() - started) / 10_000.0
        assertThat(averageNanos).isLessThan(1_000_000.0)
        assertThat(blockedCount).isEqualTo(10_100L)
        assertThat(cache.stats().misses).isEqualTo(1L)
    }
}
