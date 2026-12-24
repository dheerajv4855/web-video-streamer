package com.zapvideostreamer.core.playlist

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DashManifestParserTest {
    private val manifest =
        """
        <?xml version="1.0" encoding="UTF-8"?>
        <MPD xmlns="urn:mpeg:dash:schema:mpd:2011"
             type="static"
             mediaPresentationDuration="PT1H2M3.5S"
             minBufferTime="PT2.0S">
          <BaseURL>https://cdn.example/content/</BaseURL>
          <Period>
            <AdaptationSet mimeType="video/mp4" contentType="video" lang="en">
              <ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011" value="cenc"/>
              <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed"/>
              <Representation id="v720" bandwidth="1500000" width="1280" height="720" codecs="avc1.4d401f">
                <SegmentTemplate media="video/720p/seg-${'$'}Number${'$'}.m4s"
                                 initialization="video/720p/init.mp4"
                                 startNumber="1"
                                 duration="4000"
                                 timescale="1000"/>
              </Representation>
              <Representation id="v1080" bandwidth="3500000" width="1920" height="1080" codecs="avc1.640028">
                <SegmentTemplate media="video/1080p/seg-${'$'}Number${'$'}.m4s"
                                 initialization="video/1080p/init.mp4"
                                 startNumber="1"
                                 duration="4000"
                                 timescale="1000"/>
              </Representation>
            </AdaptationSet>
            <AdaptationSet mimeType="audio/mp4" contentType="audio" lang="en">
              <Representation id="audio" bandwidth="128000" codecs="mp4a.40.2">
                <SegmentTemplate media="audio/seg-${'$'}Number${'$'}.m4s"
                                 initialization="audio/init.mp4"
                                 startNumber="1"
                                 duration="4000"
                                 timescale="1000"/>
              </Representation>
            </AdaptationSet>
            <AdaptationSet mimeType="text/vtt" contentType="text" lang="en">
              <Representation id="subs" bandwidth="256">
                <BaseURL>subs/en.vtt</BaseURL>
              </Representation>
            </AdaptationSet>
          </Period>
        </MPD>
        """.trimIndent()

    @Test
    fun parsesBasicStaticManifestRepresentationsAndSegmentTemplates() {
        val parsed = DashManifestParser.parse(manifest, "https://cdn.example/stream/manifest.mpd")

        assertThat(parsed.type).isEqualTo("static")
        assertThat(parsed.isDynamic).isFalse()
        assertThat(parsed.durationSeconds).isEqualTo(3723.5)
        assertThat(parsed.minBufferTimeSeconds).isEqualTo(2.0)
        assertThat(parsed.representations).hasSize(4)

        val video = parsed.videoRepresentations
        assertThat(video).hasSize(2)
        val best = parsed.bestVideoRepresentation()
        assertThat(best?.id).isEqualTo("v1080")
        assertThat(best?.width).isEqualTo(1920)
        assertThat(best?.height).isEqualTo(1080)
        assertThat(best?.bandwidth).isEqualTo(3_500_000L)
        assertThat(best?.segmentTemplateMedia).isEqualTo("video/1080p/seg-${'$'}Number${'$'}.m4s")
        assertThat(best?.segmentTemplateInitialization).isEqualTo("video/1080p/init.mp4")
        assertThat(best?.segmentTemplateStartNumber).isEqualTo(1L)
        assertThat(best?.segmentTemplateDuration).isEqualTo(4000L)
        assertThat(best?.segmentTemplateTimescale).isEqualTo(1000L)
        assertThat(best?.language).isEqualTo("en")

        val audio = parsed.audioRepresentations
        assertThat(audio).hasSize(1)
        assertThat(audio.first().id).isEqualTo("audio")
        assertThat(audio.first().language).isEqualTo("en")

        val subtitle = parsed.representations.first { it.mimeType == "text/vtt" }
        assertThat(subtitle.language).isEqualTo("en")
        assertThat(subtitle.baseUrl).isEqualTo("https://cdn.example/stream/subs/en.vtt")
    }

    @Test
    fun detectsContentProtectionAndDrm() {
        val parsed = DashManifestParser.parse(manifest)
        assertThat(parsed.protectionSchemes)
            .containsExactly(
                "urn:mpeg:dash:mp4protection:2011",
                "urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed",
            )
        assertThat(parsed.isEncrypted).isTrue()
        assertThat(parsed.encryption.drm).isTrue()
        assertThat(parsed.videoRepresentations.first().contentProtections)
            .contains("urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")
    }

    @Test
    fun parsesDynamicManifestAndIsoDurations() {
        val dynamicXml = """<MPD type="dynamic" minimumUpdatePeriod="PT5S" mediaPresentationDuration="P1DT2H3M4.5S"/>"""
        val parsed = DashManifestParser.parse(dynamicXml)
        assertThat(parsed.isDynamic).isTrue()
        assertThat(parsed.durationSeconds).isEqualTo(93_784.5)

        assertThat(DashManifestParser.parseIsoDuration("PT45S")).isEqualTo(45.0)
        assertThat(DashManifestParser.parseIsoDuration("PT1H30M")).isEqualTo(5_400.0)
        assertThat(DashManifestParser.parseIsoDuration("bogus")).isNull()
        assertThat(DashManifestParser.parseIsoDuration(null)).isNull()
    }

    @Test
    fun returnsEmptyInfoForMalformedXml() {
        val parsed = DashManifestParser.parse("<MPD><Period>")
        assertThat(parsed.representations).isEmpty()
        assertThat(parsed.isEncrypted).isFalse()
        assertThat(parsed.isDynamic).isFalse()
    }
}
