package com.zapvideostreamer.core.adblock.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class RustAdBlockEngineTest {
    @Before
    fun requireNativeLibrary() {
        assumeTrue("Native adblock library is not available", NativeAdBlockEngine.isAvailable)
    }

    @Test
    fun blocksMatchingRequestsAndAllowsBenignRequests() {
        val engine = RustAdBlockEngine()
        try {
            assertThat(engine.loadFilterList("||doubleclick.net^\n||ads.example.com^${'$'}script")).isTrue()

            val blocked =
                engine.checkNetworkRequest(
                    url = "https://ad.doubleclick.net/footer.js",
                    sourceUrl = "https://news.example/",
                    requestType = RequestTypeClassifier.SCRIPT,
                )
            assertThat(blocked.blocked).isTrue()

            val allowed =
                engine.checkNetworkRequest(
                    url = "https://news.example/logo.png",
                    sourceUrl = "https://news.example/",
                    requestType = RequestTypeClassifier.IMAGE,
                )
            assertThat(allowed.blocked).isFalse()
        } finally {
            engine.close()
        }
    }

    @Test
    fun checksExceptionsAndRewrites() {
        val engine = RustAdBlockEngine()
        try {
            engine.loadFilterList(
                """
                ||ads.example.com^
                @@||ads.example.com/allowed.js${'$'}script
                ||example.com^${'$'}removeparam=utm_source
                """.trimIndent(),
            )
            val exception =
                engine.checkNetworkRequest(
                    "https://ads.example.com/allowed.js",
                    "https://site.example/",
                    RequestTypeClassifier.SCRIPT,
                )
            assertThat(exception.blocked).isFalse()
            assertThat(exception.exception).isTrue()

            val rewritten =
                engine.checkNetworkRequest(
                    "https://example.com/page?utm_source=feed&id=7",
                    "https://example.com/",
                    RequestTypeClassifier.DOCUMENT,
                )
            assertThat(rewritten.blocked).isFalse()
            assertThat(rewritten.rewrittenUrl).isEqualTo("https://example.com/page?id=7")
        } finally {
            engine.close()
        }
    }

    @Test
    fun returnsCosmeticSelectorsAndScriptlets() {
        val engine = RustAdBlockEngine()
        try {
            engine.loadResources(bundledResourcesJson())
            engine.loadFilterList(
                """
                example.com##.site-ad
                ##.generic-ad
                example.com##+js(set-constant, foo, true)
                """.trimIndent(),
            )

            val resources = engine.cosmeticResources("https://example.com/page")
            assertThat(resources.hideSelectors).contains(".site-ad")
            assertThat(resources.injectedScript).contains("foo")

            val generic =
                engine.hiddenClassIdSelectors(
                    classes = listOf("generic-ad"),
                    ids = emptyList(),
                    exceptions = resources.exceptions.toSet(),
                )
            assertThat(generic).isNotEmpty()
        } finally {
            engine.close()
        }
    }

    @Test
    fun serializesAndDeserializesEngine() {
        val rules = "||ads.example.com^\nexample.com##.site-ad\nexample.com##+js(set-constant, foo, true)"
        val resources = bundledResourcesJson()
        val original = RustAdBlockEngine()
        val bytes =
            try {
                original.loadResources(resources)
                original.loadFilterList(rules)
                original.serialize()
            } finally {
                original.close()
            }
        assertThat(bytes).isNotNull()

        val restored = RustAdBlockEngine()
        try {
            assertThat(restored.loadResources(resources)).isTrue()
            assertThat(restored.deserialize(bytes!!)).isTrue()
            val decision =
                restored.checkNetworkRequest(
                    "https://ads.example.com/banner.png",
                    "https://example.com/",
                    RequestTypeClassifier.IMAGE,
                )
            assertThat(decision.blocked).isTrue()
            val cosmetic = restored.cosmeticResources("https://example.com/page")
            assertThat(cosmetic.hideSelectors).contains(".site-ad")
            assertThat(cosmetic.injectedScript).contains("foo")
        } finally {
            restored.close()
        }
    }

    @Test
    fun cachedLookupsStayWithinPerformanceBudget() {
        val engine = RustAdBlockEngine()
        try {
            engine.loadFilterList("||doubleclick.net^\n||googlesyndication.com^\nexample.com##.ad-banner")
            val requestTypes = listOf("script", "image", "xmlhttprequest", "stylesheet")
            repeat(50) { index ->
                engine.checkNetworkRequest(
                    "https://example.com/resource-$index.js",
                    "https://example.com/",
                    requestTypes[index % requestTypes.size],
                )
            }
            val started = System.nanoTime()
            repeat(200) { index ->
                engine.checkNetworkRequest(
                    "https://ads.example.com/resource-$index.js",
                    "https://news.example/",
                    requestTypes[index % requestTypes.size],
                )
            }
            val elapsedMillis = (System.nanoTime() - started) / 1_000_000
            assertThat(elapsedMillis).isLessThan(5_000L)
        } finally {
            engine.close()
        }
    }

    private fun bundledResourcesJson(): String {
        val candidates =
            listOf(
                File("src/main/assets/adblock/resources.json"),
                File("core/adblock/src/main/assets/adblock/resources.json"),
            )
        return candidates.firstOrNull { it.isFile }?.readText(Charsets.UTF_8)
            ?: error("Bundled resources.json not found")
    }
}
