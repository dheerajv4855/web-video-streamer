package com.zapvideostreamer.core.adblock

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.adblock.engine.NativeAdBlockEngine
import com.zapvideostreamer.core.adblock.engine.RequestTypeClassifier
import com.zapvideostreamer.core.adblock.engine.RustAdBlockEngine
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class AdBlockRegressionTest {
    @Before
    fun requireNativeLibrary() {
        assumeTrue("Native adblock library is not available", NativeAdBlockEngine.isAvailable)
    }

    @Test
    fun bundledListsMatchPerSiteBlockBenchmarks() {
        val sites = loadSiteFixtures()
        val engine = RustAdBlockEngine()
        try {
            loadBundledLists(engine)
            val mismatches = mutableListOf<String>()
            val rates = mutableMapOf<String, Double>()
            sites.forEach { site ->
                val host = site.getString("host")
                val requests = site.getJSONArray("requests")
                var blocked = 0
                repeat(requests.length()) { index ->
                    val request = requests.getJSONObject(index)
                    val decision =
                        engine.checkNetworkRequest(
                            url = request.getString("url"),
                            sourceUrl = "https://$host/",
                            requestType = request.getString("type"),
                        )
                    val expected = request.getBoolean("blocked")
                    if (decision.blocked != expected) {
                        mismatches += "$host ${request.getString("url")} expected=$expected actual=${decision.blocked}"
                    }
                    if (decision.blocked) blocked++
                }
                val rate = blocked.toDouble() / requests.length()
                rates[host] = rate
                assertThat(rate).isAtLeast(site.getDouble("minBlockRate"))
            }
            assertThat(mismatches).isEmpty()
            assertThat(rates.size).isAtLeast(MIN_SITE_COUNT)
        } finally {
            engine.close()
        }
    }

    @Test
    fun antiAdblockBaitSelectorsAndScriptletsAreInjected() {
        val engine = RustAdBlockEngine()
        try {
            engine.loadResources(bundledResourcesJson())
            engine.loadFilterList(
                """
                ##.adsbox
                ##[id^="google_ads_iframe"]
                example.com##.sponsored-bait
                example.com##+js(set-constant, canRunAds, true)
                """.trimIndent(),
            )
            val cosmetic = engine.cosmeticResources("https://example.com/article")
            assertThat(cosmetic.hideSelectors).contains(".sponsored-bait")
            assertThat(cosmetic.hideSelectors).contains("[id^=\"google_ads_iframe\"]")
            assertThat(cosmetic.injectedScript).contains("canRunAds")
            val generic =
                engine.hiddenClassIdSelectors(
                    classes = listOf("adsbox", "ad-banner", "video-player"),
                    ids = emptyList(),
                    exceptions = cosmetic.exceptions.toSet(),
                )
            assertThat(generic).containsExactly(".adsbox")
        } finally {
            engine.close()
        }
    }

    @Test
    fun exceptionsAndRewriteRulesKeepPlaybackWorking() {
        val engine = RustAdBlockEngine()
        try {
            engine.loadFilterList(
                """
                ||tracker.example^
                @@||tracker.example/media.m3u8${'$'}media
                ||cdn.example^${'$'}removeparam=token
                ||ads.example^${'$'}important
                """.trimIndent(),
            )
            val media =
                engine.checkNetworkRequest(
                    "https://tracker.example/media.m3u8",
                    "https://site.example/",
                    RequestTypeClassifier.MEDIA,
                )
            assertThat(media.blocked).isFalse()
            assertThat(media.exception).isTrue()

            val rewritten =
                engine.checkNetworkRequest(
                    "https://cdn.example/video.m3u8?token=secret&quality=hd",
                    "https://site.example/",
                    RequestTypeClassifier.DOCUMENT,
                )
            assertThat(rewritten.blocked).isFalse()
            assertThat(rewritten.rewrittenUrl).isEqualTo("https://cdn.example/video.m3u8?quality=hd")

            val important =
                engine.checkNetworkRequest(
                    "https://ads.example/prebid.js",
                    "https://site.example/",
                    RequestTypeClassifier.SCRIPT,
                )
            assertThat(important.blocked).isTrue()
            assertThat(important.important).isTrue()
        } finally {
            engine.close()
        }
    }

    @Test
    fun bundledListsDoNotBlockFirstPartyStreams() {
        val engine = RustAdBlockEngine()
        try {
            loadBundledLists(engine)
            val streams =
                listOf(
                    "https://cdn.site.example/live/master.m3u8?token=abc",
                    "https://cdn.site.example/vod/manifest.mpd",
                    "https://cdn.site.example/segments/0001.m4s",
                )
            streams.forEach { url ->
                val decision =
                    engine.checkNetworkRequest(
                        url = url,
                        sourceUrl = "https://site.example/watch",
                        requestType =
                            if (url.endsWith(".m4s")) {
                                RequestTypeClassifier.MEDIA
                            } else {
                                RequestTypeClassifier.XMLHTTPREQUEST
                            },
                    )
                assertThat(decision.blocked).isFalse()
            }
        } finally {
            engine.close()
        }
    }

    private fun loadBundledLists(engine: RustAdBlockEngine) {
        val rules = BUNDLED_FILTER_FILES.joinToString("\n") { path -> readBundledFile(path) }
        assertThat(engine.loadFilterList(rules)).isTrue()
    }

    private fun loadSiteFixtures(): List<JSONObject> {
        val raw = readResourceText(FIXTURE_PATH)
        val array = JSONObject(raw).getJSONArray("sites")
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    private fun readResourceText(path: String): String =
        javaClass.classLoader?.getResourceAsStream(path)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
            ?: error("Test resource not found: $path")

    private fun readBundledFile(assetPath: String): String {
        val candidates =
            listOf(
                File("src/main/assets/$assetPath"),
                File("core/adblock/src/main/assets/$assetPath"),
            )
        return candidates.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("Bundled asset not found: $assetPath")
    }

    private fun bundledResourcesJson(): String = readBundledFile("adblock/resources.json")

    companion object {
        private const val MIN_SITE_COUNT = 20
        private const val FIXTURE_PATH = "adblock-regression/sites.json"
        private val BUNDLED_FILTER_FILES =
            listOf(
                "adblock/filters/easylist.txt",
                "adblock/filters/easyprivacy.txt",
                "adblock/filters/ubo-filters.txt",
                "adblock/filters/brave-firstparty.txt",
            )
    }
}
