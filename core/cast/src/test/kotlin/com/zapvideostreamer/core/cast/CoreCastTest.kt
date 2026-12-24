package com.zapvideostreamer.core.cast

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CoreCastTest {
    @Test
    fun `module name is set`() {
        assertThat(CoreCast.MODULE_NAME).isEqualTo("core:cast")
    }
}
