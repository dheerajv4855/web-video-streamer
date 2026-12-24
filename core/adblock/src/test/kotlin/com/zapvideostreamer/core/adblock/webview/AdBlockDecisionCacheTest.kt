package com.zapvideostreamer.core.adblock.webview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AdBlockDecisionCacheTest {
    @Test
    fun returnsCachedDecisionAndTracksStats() {
        val cache = AdBlockDecisionCache(maxEntries = 4, ttlMillis = 1000L, clock = { 100L })
        val key = DecisionCacheKey("https://ads.example/a.js", "news.example", "script", "GET")
        assertThat(cache.get(key)).isNull()
        val decision = NetworkDecision(blocked = true)
        cache.put(key, decision)
        assertThat(cache.get(key)).isEqualTo(decision)
        val stats = cache.stats()
        assertThat(stats.hits).isEqualTo(1L)
        assertThat(stats.misses).isEqualTo(1L)
        assertThat(stats.size).isEqualTo(1)
    }

    @Test
    fun evictsLeastRecentlyUsedEntries() {
        var now = 0L
        val cache = AdBlockDecisionCache(maxEntries = 2, ttlMillis = 1000L, clock = { now })
        val first = DecisionCacheKey("https://one.example/a", "site.example", "script", "GET")
        val second = DecisionCacheKey("https://two.example/a", "site.example", "script", "GET")
        val third = DecisionCacheKey("https://three.example/a", "site.example", "script", "GET")
        cache.put(first, NetworkDecision(blocked = true))
        cache.put(second, NetworkDecision(blocked = false))
        assertThat(cache.get(first)).isNotNull()
        cache.put(third, NetworkDecision(blocked = true))
        assertThat(cache.get(second)).isNull()
        assertThat(cache.stats().size).isEqualTo(2)
    }

    @Test
    fun expiresEntriesAfterTtl() {
        var now = 0L
        val cache = AdBlockDecisionCache(ttlMillis = 500L, clock = { now })
        val key = DecisionCacheKey("https://ads.example/a.js", "news.example", "script", "GET")
        cache.put(key, NetworkDecision(blocked = true))
        now = 501L
        assertThat(cache.get(key)).isNull()
    }

    @Test
    fun clearRemovesEntriesAndCounters() {
        val cache = AdBlockDecisionCache()
        val key = DecisionCacheKey("https://ads.example/a.js", "news.example", "script", "GET")
        cache.put(key, NetworkDecision(blocked = true))
        cache.get(key)
        cache.clear()
        assertThat(cache.size()).isEqualTo(0)
        assertThat(cache.stats().hits).isEqualTo(0L)
    }
}
