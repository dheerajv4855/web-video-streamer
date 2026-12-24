package com.zapvideostreamer.core.sniff

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CoreSniffTest {
    @Test
    fun `module name is set`() {
        assertThat(CoreSniff.MODULE_NAME).isEqualTo("core:sniff")
    }
}
