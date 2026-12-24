package com.zapvideostreamer.core.proxy

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DashManifestRewriterTest {
    @Test
    fun injectsRootBaseUrlAndRewritesAbsoluteUrls() {
        val mpd =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" mediaPresentationDuration="PT10S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v1" bandwidth="1000000">
                    <BaseURL>https://other.example/media/</BaseURL>
                    <SegmentTemplate media="seg-${'$'}Number${'$'}.m4s" initialization="init.mp4"/>
                  </Representation>
                  <Representation id="v2" bandwidth="500000">
                    <SegmentTemplate media="https://other.example/low/seg-${'$'}Number${'$'}.m4s" initialization="/low/init.mp4"/>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
            """.trimIndent()
        val bases = mutableListOf<String>()

        val rewritten =
            DashManifestRewriter.rewrite(
                manifestUrl = "https://cdn.example/dash/manifest.mpd",
                xml = mpd,
                proxyBaseFor = { original ->
                    bases += original
                    "http://proxy/b/${bases.size}/"
                },
            )

        assertThat(bases).containsExactly(
            "https://cdn.example/dash/",
            "https://other.example/media/",
            "https://other.example/low/",
            "https://cdn.example/low/",
        ).inOrder()
        assertThat(rewritten).contains("<BaseURL>http://proxy/b/1/</BaseURL>")
        assertThat(rewritten).contains("<BaseURL>http://proxy/b/2/</BaseURL>")
        assertThat(rewritten).contains("""media="http://proxy/b/3/seg-${'$'}Number${'$'}.m4s"""")
        assertThat(rewritten).contains("""initialization="init.mp4"""")
        assertThat(rewritten).contains("""initialization="http://proxy/b/4/init.mp4"""")
    }

    @Test
    fun rewritesExistingRootBaseUrlAndKeepsRelativeDefaults() {
        val mpd =
            """
            <MPD type="static">
              <BaseURL>/content/</BaseURL>
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v1" bandwidth="1000">
                    <SegmentTemplate media="seg-${'$'}Number${'$'}.m4s"/>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
            """.trimIndent()
        val rewritten =
            DashManifestRewriter.rewrite(
                manifestUrl = "https://cdn.example/dir/manifest.mpd",
                xml = mpd,
                proxyBaseFor = { "http://proxy/dash/" },
            )
        assertThat(rewritten).contains("<BaseURL>http://proxy/dash/</BaseURL>")
        assertThat(rewritten).contains("""media="seg-${'$'}Number${'$'}.m4s"""")
    }

    @Test
    fun returnsOriginalXmlWhenInvalid() {
        val xml = "<MPD><unclosed>"
        assertThat(DashManifestRewriter.rewrite("https://x/y.mpd", xml) { "http://proxy/" }).isEqualTo(xml)
    }
}
