package com.zapvideostreamer.core.sniff

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AutoplayGuardScriptBuilderTest {
    @Test
    fun buildsIdempotentAutoplayGuardScript() {
        val script = AutoplayGuardScriptBuilder.build()

        assertThat(script).contains("__wvcAutoplayGuardInstalled")
        assertThat(script).contains("video, audio")
        assertThat(script).contains("media.pause()")
        assertThat(script).contains("MutationObserver")
        assertThat(script).contains("addEventListener('play'")
        assertThat(script).contains("DOMContentLoaded")
    }
}
