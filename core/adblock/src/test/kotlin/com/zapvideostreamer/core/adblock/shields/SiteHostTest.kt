package com.zapvideostreamer.core.adblock.shields

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SiteHostTest {
    @Test
    fun extractsAndNormalizesHosts() {
        assertThat(SiteHost.fromUrl("https://www.Example.com/path?x=1")).isEqualTo("example.com")
        assertThat(SiteHost.fromUrl("http://sub.news.example:8080/a")).isEqualTo("sub.news.example")
        assertThat(SiteHost.fromUrl("example.com/page")).isEqualTo("example.com")
        assertThat(SiteHost.fromUrl("")).isEmpty()
        assertThat(SiteHost.fromUrl(null)).isEmpty()
    }

    @Test
    fun normalizeStripsWwwAndTrailingDot() {
        assertThat(SiteHost.normalize(" WWW.Example.COM. ")).isEqualTo("example.com")
    }

    @Test
    fun statDefaultConfigIsEnabled() {
        val config = SiteShieldsConfig.defaultFor("WWW.Example.com")
        assertThat(config.host).isEqualTo("example.com")
        assertThat(config.shieldsEnabled).isTrue()
        assertThat(config.isAllowlisted).isFalse()
    }
}
