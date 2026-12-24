package com.zapvideostreamer.core.playlist

import com.google.common.truth.Truth.assertThat
import org.junit.Test

@Suppress("StringShouldBeRawString")
class SubtitleConverterTest {
    @Test
    fun detectsFormatsFromUrlsAndMimeTypes() {
        assertThat(SubtitleConverter.detectFormat("https://cdn.example/subs/en.vtt?token=1"))
            .isEqualTo(SubtitleFormat.WEBVTT)
        assertThat(SubtitleConverter.detectFormat("https://cdn.example/subs/en.srt"))
            .isEqualTo(SubtitleFormat.SRT)
        assertThat(SubtitleConverter.detectFormat("text/vtt")).isEqualTo(SubtitleFormat.WEBVTT)
        assertThat(SubtitleConverter.detectFormat("application/x-subrip")).isEqualTo(SubtitleFormat.SRT)
        assertThat(SubtitleConverter.detectFormat("video/mp4")).isNull()
    }

    @Test
    fun convertsSrtToWebVtt() {
        val srt =
            """
            1
            00:00:01,000 --> 00:00:03,500
            Hello world

            2
            00:00:04,000 --> 00:00:06,000
            Second line
            with two rows
            """.trimIndent()

        val vtt = SubtitleConverter.srtToWebVtt(srt)

        assertThat(vtt).isEqualTo(
            """
            WEBVTT

            00:00:01.000 --> 00:00:03.500
            Hello world

            00:00:04.000 --> 00:00:06.000
            Second line
            with two rows
            """.trimIndent() + "\n",
        )
    }

    @Test
    fun convertsWebVttToSrtAndStripsCueSettings() {
        val vtt =
            """
            WEBVTT

            NOTE this is a comment

            cue-id
            00:00:01.000 --> 00:00:03.500 align:start position:10%
            Hello world

            00:00:04.000 --> 00:00:06.000
            Second line
            """.trimIndent()

        val srt = SubtitleConverter.webVttToSrt(vtt)

        assertThat(srt).isEqualTo(
            """
            1
            00:00:01,000 --> 00:00:03,500
            Hello world

            2
            00:00:04,000 --> 00:00:06,000
            Second line
            """.trimIndent() + "\n",
        )
    }

    @Test
    fun normalizesWebVttAndHandlesBomAndCrlf() {
        val raw = "\uFEFFWEBVTT\r\n\r\n00:00:01.000 --> 00:00:02.000\r\nCue\r\n"
        val normalized = SubtitleConverter.normalizeWebVtt(raw)
        assertThat(normalized).isEqualTo("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nCue\n")
    }

    @Test
    fun handlesEmptySubtitles() {
        assertThat(SubtitleConverter.srtToWebVtt("")).isEqualTo("WEBVTT\n")
        assertThat(SubtitleConverter.webVttToSrt("WEBVTT\n")).isEmpty()
    }

    @Test
    fun convertsThroughGenericConvert() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHi\n"
        val vtt = SubtitleConverter.convert(srt, SubtitleFormat.SRT, SubtitleFormat.WEBVTT)
        assertThat(vtt).startsWith("WEBVTT")
        assertThat(vtt).contains("00:00:01.000 --> 00:00:02.000")
        val back = SubtitleConverter.convert(vtt, SubtitleFormat.WEBVTT, SubtitleFormat.SRT)
        assertThat(back).isEqualTo(srt)
    }
}
