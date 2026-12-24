package com.zapvideostreamer.core.adblock.inject

import com.google.common.truth.Truth.assertThat
import com.zapvideostreamer.core.adblock.engine.CosmeticCss
import com.zapvideostreamer.core.adblock.engine.CosmeticResources
import org.json.JSONObject
import org.junit.Test

class PageInjectionScriptBuilderTest {
    @Test
    fun cosmeticCssSkipsBlankDuplicatesAndUnsafeSelectors() {
        val css =
            CosmeticCss.build(
                listOf(
                    " .ad-banner ",
                    ".ad-banner",
                    "",
                    "bad}\nselector",
                    "[data-ad-slot]",
                ),
            )
        assertThat(css).isEqualTo(
            ".ad-banner { display: none !important; }\n[data-ad-slot] { display: none !important; }",
        )
    }

    @Test
    fun scriptletLibraryHonorsOptions() {
        assertThat(ScriptletLibrary.build(ScriptletOptions.Disabled)).isEmpty()
        val popupOnly =
            ScriptletLibrary.build(
                ScriptletOptions(
                    blockPopups = true,
                    suppressDialogs = false,
                    suppressBeforeUnload = false,
                    antiAdblock = false,
                ),
            )
        assertThat(popupOnly).contains("window.open")
        assertThat(popupOnly).doesNotContain("window.alert")
        assertThat(popupOnly).doesNotContain("adsbygoogle")

        val full = ScriptletLibrary.build(ScriptletOptions())
        assertThat(full).contains("window.open")
        assertThat(full).contains("window.alert")
        assertThat(full).contains("window.confirm")
        assertThat(full).contains("window.prompt")
        assertThat(full).contains("beforeunload")
        assertThat(full).contains("adsbygoogle")
        assertThat(full).contains("canRunAds")
    }

    @Test
    fun buildsCosmeticScriptWithMutationObserverAndBridge() {
        val script =
            PageInjectionScriptBuilder.build(
                cosmeticResources =
                    CosmeticResources(
                        hideSelectors = listOf(".ad-banner", "div[data-ad]"),
                    ),
                options = ScriptletOptions.Disabled,
                includeCosmetic = true,
                includeEngineScriptlets = false,
            )
        assertThat(script).contains("\".ad-banner\"")
        assertThat(script).contains("\"div[data-ad]\"")
        assertThat(script).contains("wvc-adblock-style")
        assertThat(script).contains("MutationObserver")
        assertThat(script).contains("getGenericSelectors")
        assertThat(script).contains("recordCosmeticHidden")
        assertThat(script).contains("GENERIC_ENABLED = true")
    }

    @Test
    fun generichideDisablesGenericScan() {
        val script =
            PageInjectionScriptBuilder.build(
                cosmeticResources = CosmeticResources(hideSelectors = listOf(".ad"), generichide = true),
                options = ScriptletOptions.Disabled,
                includeEngineScriptlets = false,
                genericSelectorsEnabled = false,
            )
        assertThat(script).contains("GENERIC_ENABLED = false")
    }

    @Test
    fun includesEngineScriptletsAndOwnScriptletsWhenEnabled() {
        val script =
            PageInjectionScriptBuilder.build(
                cosmeticResources = CosmeticResources(injectedScript = "window.__test = 1;"),
                options = ScriptletOptions(),
                includeEngineScriptlets = true,
            )
        assertThat(script).contains("window.open")
        assertThat(script).contains("window.__test = 1;")
    }

    @Test
    fun returnsEmptyWhenNothingToInject() {
        val script =
            PageInjectionScriptBuilder.build(
                cosmeticResources = CosmeticResources.Empty,
                options = ScriptletOptions.Disabled,
                includeCosmetic = false,
                includeEngineScriptlets = false,
            )
        assertThat(script).isEmpty()
    }

    @Test
    fun escapesBridgeNameSafely() {
        val bridgeName = """bridge"name"""
        val script =
            PageInjectionScriptBuilder.build(
                cosmeticResources = CosmeticResources(hideSelectors = listOf(".ad")),
                options = ScriptletOptions.Disabled,
                includeEngineScriptlets = false,
                bridgeName = bridgeName,
            )
        assertThat(script).contains(JSONObject.quote(bridgeName))
    }
}
