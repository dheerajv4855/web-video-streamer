package com.zapvideostreamer.core.proxy

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CoreProxyTest {
    @Test
    fun `module name is set`() {
        assertThat(CoreProxy.MODULE_NAME).isEqualTo("core:proxy")
    }
}
