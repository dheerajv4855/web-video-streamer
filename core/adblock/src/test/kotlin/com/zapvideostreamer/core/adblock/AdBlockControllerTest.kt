package com.zapvideostreamer.core.adblock

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.adblock.engine.BlockDecision
import com.zapvideostreamer.core.adblock.engine.CosmeticResources
import com.zapvideostreamer.core.adblock.filters.FetchResult
import com.zapvideostreamer.core.adblock.filters.FilterListFetcher
import com.zapvideostreamer.core.adblock.filters.FilterListManager
import com.zapvideostreamer.core.adblock.filters.InMemoryFilterListCache
import com.zapvideostreamer.core.adblock.filters.InMemoryFilterListToggleStore
import com.zapvideostreamer.core.adblock.shields.InMemoryBlockedStatsStore
import com.zapvideostreamer.core.adblock.shields.InMemoryShieldsSettingsStore
import com.zapvideostreamer.core.adblock.webview.NavigationBlockReason
import com.zapvideostreamer.core.adblock.webview.NetworkRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AdBlockControllerTest {
    private val engine = FakeAdBlockEngine()
    private val settingsStore = InMemoryShieldsSettingsStore()
    private val statsStore = InMemoryBlockedStatsStore()
    private var resourcesLoads = 0

    private fun createController(
        descriptors: List<com.zapvideostreamer.core.adblock.filters.FilterListDescriptor> = emptyList(),
    ): AdBlockController {
        val filterManager =
            FilterListManager(
                engine = engine,
                cache = InMemoryFilterListCache(),
                fetcher =
                    object : FilterListFetcher {
                        override suspend fun fetch(
                            url: String,
                            etag: String?,
                            lastModified: String?,
                        ): FetchResult = FetchResult(body = "")
                    },
                toggleStore = InMemoryFilterListToggleStore(),
                descriptors = descriptors,
                ioDispatcher = UnconfinedTestDispatcher(),
            )
        return AdBlockController(
            engine = engine,
            filterListManager = filterManager,
            shieldsSettings = settingsStore,
            blockedStats = statsStore,
            resourcesJsonProvider = {
                resourcesLoads++
                "[]"
            },
        )
    }

    @Test
    fun initializeLoadsResourcesOnlyOnce() =
        runTest {
            val controller = createController()
            controller.initialize()
            controller.initialize()

            assertThat(resourcesLoads).isEqualTo(1)
            assertThat(engine.loadResourcesCalls).isEqualTo(1)
            assertThat(engine.loadedResources).isEqualTo("[]")
            assertThat(controller.filterLists.value.engineLoaded).isTrue()
        }

    @Test
    fun blockedRequestUpdatesStatsAndUsesCache() =
        runTest {
            var engineCalls = 0
            engine.networkHandler = { url, _, _, _ ->
                engineCalls++
                BlockDecision(blocked = url.contains("ads.example.com"))
            }
            val controller = createController()
            controller.initialize()
            val request =
                NetworkRequest(
                    url = "https://ads.example.com/banner.js",
                    sourceUrl = "https://news.example/article",
                    requestType = "script",
                )

            val first = controller.evaluateNetworkRequest(request)
            val second = controller.evaluateNetworkRequest(request)

            assertThat(first.blocked).isTrue()
            assertThat(second.blocked).isTrue()
            assertThat(second.fromCache).isTrue()
            assertThat(engineCalls).isEqualTo(1)
            assertThat(controller.stats.value.total.blockedRequests).isEqualTo(2L)
            val siteStats = controller.stats.value.statsFor("news.example")
            assertThat(siteStats.blockedRequests).isEqualTo(2L)
        }

    @Test
    fun allowlistingSiteClearsCacheAndStopsBlocking() =
        runTest {
            engine.networkHandler = { _, _, _, _ -> BlockDecision(blocked = true) }
            val controller = createController()
            controller.initialize()
            val request =
                NetworkRequest(
                    url = "https://ads.example.com/banner.js",
                    sourceUrl = "https://news.example/article",
                    requestType = "script",
                )
            assertThat(controller.evaluateNetworkRequest(request).blocked).isTrue()

            controller.setSiteEnabled("https://www.news.example/", false)

            assertThat(controller.siteConfig("news.example").isAllowlisted).isTrue()
            assertThat(controller.evaluateNetworkRequest(request).blocked).isFalse()
            assertThat(controller.decisionCache.stats().size).isEqualTo(0)
        }

    @Test
    fun navigationGuardBlocksNonWebSchemesAndAdDomains() =
        runTest {
            engine.networkHandler = { url, _, _, _ ->
                BlockDecision(blocked = url.contains("ads.example.com"))
            }
            val controller = createController()
            controller.initialize()

            val intent =
                controller.evaluateNavigation(
                    "intent://scan/#Intent;scheme=zxing;end",
                    "https://news.example/",
                    true,
                )
            assertThat(intent.allowed).isFalse()
            assertThat(intent.reason).isEqualTo(NavigationBlockReason.NON_WEB_SCHEME)

            val ad = controller.evaluateNavigation("https://ads.example.com/redirect", "https://news.example/", true)
            assertThat(ad.allowed).isFalse()
            assertThat(ad.reason).isEqualTo(NavigationBlockReason.AD_RULE)

            val allowed = controller.evaluateNavigation("https://news.example/next", "https://news.example/", true)
            assertThat(allowed.allowed).isTrue()
            val about = controller.evaluateNavigation("about:blank", "https://news.example/", false)
            assertThat(about.allowed).isTrue()
            assertThat(controller.stats.value.total.blockedRequests).isEqualTo(1L)
        }

    @Test
    fun navigationReturnsRewrittenUrl() =
        runTest {
            engine.networkHandler = { _, _, _, _ ->
                BlockDecision(blocked = false, rewrittenUrl = "https://news.example/clean")
            }
            val controller = createController()
            controller.initialize()

            val decision =
                controller.evaluateNavigation(
                    "https://news.example/a?utm_source=x",
                    "https://news.example/",
                    true,
                )

            assertThat(decision.allowed).isTrue()
            assertThat(decision.rewrittenUrl).isEqualTo("https://news.example/clean")
        }

    @Test
    fun cosmeticInjectionRespectsSiteToggles() =
        runTest {
            var cosmeticCalls = 0
            engine.cosmeticHandler = {
                cosmeticCalls++
                CosmeticResources(
                    hideSelectors = listOf(".ad-banner"),
                    exceptions = listOf(".exempt"),
                    injectedScript = "window.__injected = 1;",
                )
            }
            engine.genericSelectorsHandler = { classes, _, exceptions ->
                assertThat(classes).contains("ad-banner")
                assertThat(exceptions).contains(".exempt")
                listOf(".ad-banner")
            }
            val controller = createController()
            controller.initialize()
            val pageUrl = "https://news.example/page"

            val script = controller.buildPageInjectionScript(pageUrl)
            assertThat(script).contains(".ad-banner")
            assertThat(script).contains("window.__injected = 1;")
            assertThat(script).contains("wvc-adblock-style")
            assertThat(script).contains("MutationObserver")
            assertThat(script).contains("window.open")

            val selectors = controller.hiddenClassIdSelectors(pageUrl, listOf("ad-banner"), emptyList())
            assertThat(selectors).containsExactly(".ad-banner")
            assertThat(cosmeticCalls).isEqualTo(1)

            controller.updateSiteConfig("news.example") {
                it.copy(cosmeticFiltering = false, scriptletsEnabled = false)
            }
            assertThat(controller.buildPageInjectionScript(pageUrl)).isEmpty()

            controller.updateSiteConfig("news.example") {
                it.copy(cosmeticFiltering = false, scriptletsEnabled = true)
            }
            val scriptletsOnly = controller.buildPageInjectionScript(pageUrl)
            assertThat(scriptletsOnly).contains("window.__injected = 1;")
            assertThat(scriptletsOnly).contains("window.open")
            assertThat(scriptletsOnly).doesNotContain("wvc-adblock-style")

            controller.setSiteEnabled("news.example", false)
            assertThat(controller.buildPageInjectionScript(pageUrl)).isEmpty()
            assertThat(controller.hiddenClassIdSelectors(pageUrl, listOf("ad-banner"), emptyList())).isEmpty()
        }

    @Test
    fun cosmeticHiddenCountsAreRecorded() =
        runTest {
            val controller = createController()
            controller.initialize()

            controller.recordCosmeticHidden("https://www.news.example/page", 5)
            controller.recordCosmeticHidden("news.example", 0)
            controller.recordCosmeticHidden("", 2)

            assertThat(controller.stats.value.total.hiddenElements).isEqualTo(7L)
            val siteStats = controller.stats.value.statsFor("news.example")
            assertThat(siteStats.hiddenElements).isEqualTo(5L)

            controller.resetStats()
            assertThat(controller.stats.value.total.total).isEqualTo(0L)
        }

    @Test
    fun filterListMethodsDelegateToManager() =
        runTest {
            val controller = createController()
            controller.initialize()
            val result = controller.updateFilterLists(force = true)
            assertThat(result.failed).isEmpty()
            controller.setFilterListEnabled("unknown", false)
            assertThat(controller.filterLists.value.engineLoaded).isTrue()
        }

    @Test
    fun silentBlockCheckDoesNotRecordStats() =
        runTest {
            engine.networkHandler = { _, _, _, _ -> BlockDecision(blocked = true) }
            val controller = createController()
            controller.initialize()

            val blocked =
                controller.isUrlBlockedSilently(
                    "https://ads.example.com/stream.m3u8",
                    "https://news.example/",
                    "xmlhttprequest",
                )
            assertThat(blocked).isTrue()
            assertThat(controller.stats.value.total.blockedRequests).isEqualTo(0L)

            controller.setSiteEnabled("news.example", false)
            assertThat(
                controller.isUrlBlockedSilently(
                    "https://ads.example.com/stream.m3u8",
                    "https://news.example/",
                    "xmlhttprequest",
                ),
            ).isFalse()
        }
}
