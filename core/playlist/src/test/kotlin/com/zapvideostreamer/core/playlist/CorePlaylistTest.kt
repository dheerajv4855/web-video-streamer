package com.zapvideostreamer.core.playlist

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CorePlaylistTest {
    @Test
    fun `module name is set`() {
        assertThat(CorePlaylist.MODULE_NAME).isEqualTo("core:playlist")
    }
}
