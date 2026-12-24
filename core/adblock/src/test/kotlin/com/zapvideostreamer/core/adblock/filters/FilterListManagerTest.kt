package com.zapvideostreamer.core.adblock.filters

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.adblock.FakeAdBlockEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class FilterListManagerTest {
    private val descriptors =
        listOf(
            FilterListDescriptor(
                id = "ads",
                title = "Ads",
                description = "Ads list",
                url = "https://lists.example/ads.txt",
                category = FilterListCategory.ADS,
                enabledByDefault = true,
                bundledAssetPath = "filters/ads.txt",
            ),
            FilterListDescriptor(
                id = "privacy",
                title = "Privacy",
                description = "Privacy list",
                url = "https://lists.example/privacy.txt",
                category = FilterListCategory.PRIVACY,
                enabledByDefault = true,
                bundledAssetPath = "filters/privacy.txt",
            ),
        )

    private val bundled =
        mapOf(
            "filters/ads.txt" to "! ads\n||ads.example^\n",
            "filters/privacy.txt" to "! privacy\n||tracker.example^\n",
        )

    private var now = 1_000L

    private fun createManager(
        engine: FakeAdBlockEngine = FakeAdBlockEngine(),
        cache: FilterListCache = InMemoryFilterListCache(),
        fetcher: FilterListFetcher = FakeFetcher(),
        toggleStore: FilterListToggleStore = InMemoryFilterListToggleStore(),
    ) = FilterListManager(
        engine = engine,
        cache = cache,
        fetcher = fetcher,
        toggleStore = toggleStore,
        bundledProvider = BundledListProvider { path -> bundled[path] },
        descriptors = descriptors,
        updateIntervalMillis = 1_000L,
        clock = { now },
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    @Test
    fun initializeLoadsBundledListsIntoEngine() =
        runTest {
            val engine = FakeAdBlockEngine()
            val manager = createManager(engine = engine)

            manager.initialize()

            val state = manager.state.value
            assertThat(state.engineLoaded).isTrue()
            assertThat(state.engineAvailable).isTrue()
            assertThat(engine.loadCalls).isEqualTo(1)
            assertThat(engine.loadedRules).contains("||ads.example^")
            assertThat(engine.loadedRules).contains("||tracker.example^")
            assertThat(state.lists).hasSize(2)
            assertThat(state.lists.map { it.source })
                .containsExactly(FilterListSource.BUNDLED, FilterListSource.BUNDLED)
            assertThat(state.lists.first().ruleCount).isEqualTo(1)
        }

    @Test
    fun disablingListRebuildsEngineAndPersistsToggle() =
        runTest {
            val engine = FakeAdBlockEngine()
            val toggleStore = InMemoryFilterListToggleStore()
            val manager = createManager(engine = engine, toggleStore = toggleStore)
            manager.initialize()

            manager.setListEnabled("ads", false)

            assertThat(toggleStore.isEnabled(descriptors.first())).isFalse()
            val lists = manager.state.value.lists
            val adsStatus = lists.first { it.descriptor.id == "ads" }
            assertThat(adsStatus.enabled).isFalse()
            assertThat(engine.loadedRules).doesNotContain("||ads.example^")
            assertThat(engine.loadedRules).contains("||tracker.example^")

            val secondEngine = FakeAdBlockEngine()
            val secondManager = createManager(engine = secondEngine, toggleStore = toggleStore)
            secondManager.initialize()
            assertThat(secondEngine.loadedRules).doesNotContain("||ads.example^")
            assertThat(secondEngine.loadedRules).contains("||tracker.example^")
        }

    @Test
    fun updateFetchesStaleListsAndCachesThem() =
        runTest {
            val engine = FakeAdBlockEngine()
            val cache = InMemoryFilterListCache()
            val fetcher = FakeFetcher()
            fetcher.handler = { url, _, _ ->
                if (url.endsWith("ads.txt")) {
                    FetchResult(body = "||newads.example^\n", etag = "\"ads-v1\"", lastModified = "Mon, 1 Jan 2026")
                } else {
                    FetchResult(body = "||newtracker.example^\n", etag = "\"privacy-v1\"")
                }
            }
            val manager = createManager(engine = engine, cache = cache, fetcher = fetcher)
            manager.initialize()

            val result = manager.update()

            assertThat(result.updatedIds).containsExactly("ads", "privacy")
            assertThat(result.failed).isEmpty()
            assertThat(fetcher.calls).hasSize(2)
            assertThat(cache.readList("ads")).contains("newads.example")
            assertThat(engine.loadedRules).contains("||newads.example^")
            val sources =
                manager.state.value.lists
                    .map { it.source }
            assertThat(sources).containsExactly(FilterListSource.CACHE, FilterListSource.CACHE)

            val secondResult = manager.update()
            assertThat(secondResult.updatedIds).isEmpty()
            assertThat(fetcher.calls).hasSize(2)
        }

    @Test
    fun updateUsesConditionalHeadersAndHandlesNotModified() =
        runTest {
            val fetcher = FakeFetcher()
            fetcher.handler = { _, _, _ ->
                FetchResult(
                    body = "||cached.example^\n",
                    etag = "\"v1\"",
                    lastModified = "LM1",
                )
            }
            val manager = createManager(fetcher = fetcher)
            manager.initialize()
            manager.update()

            now += 5_000L
            val conditionalCalls = mutableListOf<Triple<String, String?, String?>>()
            fetcher.handler = { url, etag, lastModified ->
                conditionalCalls += Triple(url, etag, lastModified)
                FetchResult(notModified = true, etag = etag, lastModified = lastModified)
            }

            val result = manager.update()

            assertThat(result.notModifiedIds).containsExactly("ads", "privacy")
            assertThat(result.updatedIds).isEmpty()
            assertThat(conditionalCalls).hasSize(2)
            assertThat(conditionalCalls.map { it.second }).containsExactly("\"v1\"", "\"v1\"")
            assertThat(conditionalCalls.map { it.third }).containsExactly("LM1", "LM1")
            val first =
                manager.state.value.lists
                    .first()
            assertThat(first.fetchedAtMillis).isEqualTo(now)
        }

    @Test
    fun forceUpdateIgnoresFreshnessWindow() =
        runTest {
            val fetcher = FakeFetcher()
            fetcher.handler = { _, _, _ -> FetchResult(body = "||fresh.example^\n") }
            val manager = createManager(fetcher = fetcher)
            manager.initialize()
            manager.update()

            val result = manager.update(force = true)

            assertThat(result.updatedIds).containsExactly("ads", "privacy")
            assertThat(fetcher.calls).hasSize(4)
        }

    @Test
    fun updateFailureKeepsPreviousRulesAndReportsError() =
        runTest {
            val engine = FakeAdBlockEngine()
            val fetcher = FakeFetcher()
            fetcher.handler = { _, _, _ -> FetchResult(body = "||cached.example^\n") }
            val manager = createManager(engine = engine, fetcher = fetcher)
            manager.initialize()
            manager.update()

            now += 5_000L
            fetcher.handler = { _, _, _ -> throw IOException("offline") }
            val result = manager.update()

            assertThat(result.failed.keys).containsExactly("ads", "privacy")
            assertThat(engine.loadedRules).contains("||cached.example^")
            val lists = manager.state.value.lists
            assertThat(lists.all { it.lastError == "offline" }).isTrue()
            assertThat(manager.state.value.error).contains("offline")
        }

    @Test
    fun reusesSerializedEngineWhenRulesUnchanged() =
        runTest {
            val cache = InMemoryFilterListCache()
            val firstEngine = FakeAdBlockEngine()
            val firstManager = createManager(engine = firstEngine, cache = cache)
            firstManager.initialize()
            assertThat(firstEngine.loadCalls).isEqualTo(1)
            assertThat(cache.readEngineKey()).isNotNull()

            val secondEngine = FakeAdBlockEngine()
            val secondManager = createManager(engine = secondEngine, cache = cache)
            secondManager.initialize()

            assertThat(secondEngine.loadCalls).isEqualTo(0)
            assertThat(secondEngine.deserializeCalls).isEqualTo(1)
            assertThat(secondEngine.loadedRules).contains("||ads.example^")
            assertThat(secondManager.state.value.engineLoaded).isTrue()
        }

    @Test
    fun unavailableEngineReportsErrorWithoutCrashing() =
        runTest {
            val engine = FakeAdBlockEngine(isAvailable = false)
            val manager = createManager(engine = engine)

            manager.initialize()

            val state = manager.state.value
            assertThat(state.engineAvailable).isFalse()
            assertThat(state.engineLoaded).isFalse()
            assertThat(state.error).contains("unavailable")
        }

    @Test
    fun countRulesIgnoresCommentsAndSectionHeaders() {
        val rules =
            """
            ! comment
            [Adblock Plus 2.0]
            ||ads.example^

            ##.banner
            """.trimIndent()
        assertThat(FilterListManager.countRules(rules)).isEqualTo(2)
    }

    private class FakeFetcher : FilterListFetcher {
        data class Call(
            val url: String,
            val etag: String?,
            val lastModified: String?,
        )

        val calls = mutableListOf<Call>()
        var handler: (String, String?, String?) -> FetchResult = { _, _, _ -> FetchResult(body = "") }

        override suspend fun fetch(
            url: String,
            etag: String?,
            lastModified: String?,
        ): FetchResult {
            calls += Call(url, etag, lastModified)
            return handler(url, etag, lastModified)
        }
    }
}
