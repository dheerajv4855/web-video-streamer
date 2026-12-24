package com.zapvideostreamer.app.browser

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AddressParserTest {
    @Test
    fun keepsHttpAndHttpsUrls() {
        assertThat(AddressParser.resolve("https://example.com/path?q=1", SearchEngine.DUCKDUCKGO))
            .isEqualTo("https://example.com/path?q=1")
        assertThat(AddressParser.resolve("http://example.com", SearchEngine.GOOGLE))
            .isEqualTo("http://example.com")
    }

    @Test
    fun addsHttpsToHostLikeInput() {
        assertThat(AddressParser.resolve("example.com", SearchEngine.DUCKDUCKGO))
            .isEqualTo("https://example.com")
        assertThat(AddressParser.resolve("localhost:8080", SearchEngine.DUCKDUCKGO))
            .isEqualTo("https://localhost:8080")
        assertThat(AddressParser.resolve("127.0.0.1:8080", SearchEngine.DUCKDUCKGO))
            .isEqualTo("https://127.0.0.1:8080")
    }

    @Test
    fun searchesPlainQueries() {
        assertThat(AddressParser.resolve("android webview tips", SearchEngine.GOOGLE))
            .isEqualTo("https://www.google.com/search?q=android+webview+tips")
        assertThat(AddressParser.resolve("kitchen+recipes", SearchEngine.BING))
            .isEqualTo("https://www.bing.com/search?q=kitchen%2Brecipes")
    }

    @Test
    fun rejectsBlankInput() {
        assertThat(AddressParser.resolve("   ", SearchEngine.DUCKDUCKGO)).isNull()
    }

    @Test
    fun treatsUnknownSchemesAsSearchQueries() {
        val resolved = AddressParser.resolve("intent://scan/#Intent;scheme=zxing;end", SearchEngine.DUCKDUCKGO)
        assertThat(resolved).startsWith("https://duckduckgo.com/?q=")
    }

    @Test
    fun allowsAboutUrls() {
        assertThat(AddressParser.resolve("about:blank", SearchEngine.DUCKDUCKGO)).isEqualTo("about:blank")
    }

    @Test
    fun deepLinkParserAcceptsOnlyHttpUrls() {
        assertThat(DeepLinkParser.extractHttpUrl("https://example.com/video.m3u8"))
            .isEqualTo("https://example.com/video.m3u8")
        assertThat(DeepLinkParser.extractHttpUrl("http://example.com")).isEqualTo("http://example.com")
        assertThat(DeepLinkParser.extractHttpUrl("intent://example.com")).isNull()
        assertThat(DeepLinkParser.extractHttpUrl("file:///tmp/video.m3u8")).isNull()
        assertThat(DeepLinkParser.extractHttpUrl(null)).isNull()
    }
}
