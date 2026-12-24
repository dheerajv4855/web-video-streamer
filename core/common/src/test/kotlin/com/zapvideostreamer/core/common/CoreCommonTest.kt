package com.zapvideostreamer.core.common

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CoreCommonTest {
    @Test
    fun `module name is set`() {
        assertThat(CoreCommon.MODULE_NAME).isEqualTo("core:common")
    }
}
