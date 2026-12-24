package com.zapvideostreamer.core.sniff

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaProbeScriptBuilderTest {
    @Test
    fun buildsProbeScriptWithAllHooksAndBridge() {
        val script = MediaProbeScriptBuilder.build()

        assertThat(script).contains("wvcSniff")
        assertThat(script).contains("window.fetch = function")
        assertThat(script).contains("XMLHttpRequest.prototype.open")
        assertThat(script).contains("addSourceBuffer")
        assertThat(script).contains("createObjectURL")
        assertThat(script).contains("Hls")
        assertThat(script).contains("dashjs")
        assertThat(script).contains("shaka")
        assertThat(script).contains("video, audio")
        assertThat(script).contains("'track'")
        assertThat(script).contains("MutationObserver")
        assertThat(script).contains("__wvcMediaProbe")
        assertThat(script).contains("kind: 'mediaSource'")
        assertThat(script).contains("kind: 'player'")
    }

    @Test
    fun supportsCustomBridgeNameSafely() {
        val bridgeName = """probe"bridge"""
        val script = MediaProbeScriptBuilder.build(bridgeName)
        assertThat(script).contains(org.json.JSONObject.quote(bridgeName))
        assertThat(script).doesNotContain("__BRIDGE_NAME__")
    }

    @Test
    fun bridgeRejectsOversizedPayloads() {
        val reports = mutableListOf<String>()
        val bridge = MediaSnifferJsBridge { reports += it }
        bridge.report("""{"kind":"fetch"}""")
        bridge.report("x".repeat(200_000))
        assertThat(reports).containsExactly("""{"kind":"fetch"}""")
    }
}
