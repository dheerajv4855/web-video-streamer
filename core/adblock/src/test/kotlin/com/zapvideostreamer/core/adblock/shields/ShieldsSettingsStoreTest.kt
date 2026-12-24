package com.zapvideostreamer.core.adblock.shields

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ShieldsSettingsStoreTest {
    @Test
    fun returnsDefaultsForUnknownSite() {
        val store = InMemoryShieldsSettingsStore()
        val config = store.get("https://www.example.com/page")
        assertThat(config.host).isEqualTo("example.com")
        assertThat(config.shieldsEnabled).isTrue()
        assertThat(config.blockAdsAndTrackers).isTrue()
        assertThat(config.cosmeticFiltering).isTrue()
        assertThat(config.scriptletsEnabled).isTrue()
    }

    @Test
    fun updatesAndEmitsPerSiteConfig() {
        val store = InMemoryShieldsSettingsStore()
        store.update(SiteShieldsConfig(host = "WWW.Example.com", shieldsEnabled = false))
        assertThat(store.get("example.com").shieldsEnabled).isFalse()
        assertThat(store.get("other.example").shieldsEnabled).isTrue()
        assertThat(store.settings.value.keys).containsExactly("example.com")
    }

    @Test
    fun ignoresBlankHost() {
        val store = InMemoryShieldsSettingsStore()
        store.update(SiteShieldsConfig(host = "   ", shieldsEnabled = false))
        assertThat(store.settings.value).isEmpty()
    }

    @Test
    fun statsRecordPerSiteAndTotal() {
        val store = InMemoryBlockedStatsStore()
        store.recordBlockedRequest("https://www.news.example/a")
        store.recordBlockedRequest("news.example", count = 2)
        store.recordHiddenElements("news.example", 4)
        store.recordHiddenElements("", 2)

        val snapshot = store.stats.value
        assertThat(snapshot.total.blockedRequests).isEqualTo(3L)
        assertThat(snapshot.total.hiddenElements).isEqualTo(6L)
        assertThat(snapshot.statsFor("news.example").blockedRequests).isEqualTo(3L)
        assertThat(snapshot.statsFor("news.example").hiddenElements).isEqualTo(4L)
        assertThat(snapshot.statsFor("news.example").total).isEqualTo(7L)
    }

    @Test
    fun statsIgnoreNonPositiveCountsAndCanReset() {
        val store = InMemoryBlockedStatsStore()
        store.recordBlockedRequest("news.example", 0)
        store.recordHiddenElements("news.example", -3)
        assertThat(store.stats.value.total.total).isEqualTo(0L)
        store.recordBlockedRequest("news.example")
        store.reset()
        assertThat(store.stats.value.total.total).isEqualTo(0L)
        assertThat(store.stats.value.bySite).isEmpty()
    }
}
