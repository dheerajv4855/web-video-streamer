package com.zapvideostreamer.core.adblock

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CoreAdblockTest {
    @Test
    fun `module name is set`() {
        assertThat(CoreAdblock.MODULE_NAME).isEqualTo("core:adblock")
    }
}
