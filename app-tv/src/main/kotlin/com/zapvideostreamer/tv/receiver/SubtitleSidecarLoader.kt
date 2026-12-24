package com.zapvideostreamer.tv.receiver

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import com.zapvideostreamer.core.cast.CastQueueItem
import com.zapvideostreamer.core.cast.CastSubtitleTrack
import com.zapvideostreamer.core.playlist.SubtitleConverter
import com.zapvideostreamer.core.playlist.SubtitleFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class SubtitleSidecarLoader(
    private val context: Context,
) {
    suspend fun load(item: CastQueueItem): List<MediaItem.SubtitleConfiguration> =
        withContext(Dispatchers.IO) {
            item.subtitles.mapIndexedNotNull { index, track ->
                runCatching { buildSubtitle(item, track, index) }.getOrNull()
            }
        }

    private fun buildSubtitle(
        item: CastQueueItem,
        track: CastSubtitleTrack,
        index: Int,
    ): MediaItem.SubtitleConfiguration? {
        val url = track.url.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val directory = File(context.cacheDir, "tv_subtitles").apply { mkdirs() }
        val file = File(directory, "sub-${item.id.hashCode()}-$index-${track.url.hashCode()}.vtt")
        if (!file.isFile || file.length() == 0L) {
            val format =
                SubtitleConverter.detectFormat(track.mimeType)
                    ?: SubtitleConverter.detectFormat(url)
                    ?: SubtitleFormat.SRT
            val body = download(url, item.headers)
            val vtt = SubtitleConverter.convert(body, format, SubtitleFormat.WEBVTT)
            file.writeText(vtt, Charsets.UTF_8)
        }
        return MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(file))
            .setMimeType(MimeTypes.TEXT_VTT)
            .setLanguage(track.language)
            .setLabel(track.label)
            .setSelectionFlags(if (track.isDefault) C.SELECTION_FLAG_DEFAULT else 0)
            .build()
    }

    private fun download(
        url: String,
        headers: Map<String, String>,
    ): String {
        val connection =
            (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MILLIS
                readTimeout = READ_TIMEOUT_MILLIS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "*/*")
                headers.forEach { (key, value) ->
                    if (key.isNotBlank() && value.isNotBlank()) setRequestProperty(key, value)
                }
            }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("HTTP $status while fetching subtitle")
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            connection.inputStream.use { input ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (output.size() + count > MAX_SUBTITLE_BYTES) {
                        throw IOException("Subtitle exceeds maximum allowed size")
                    }
                    output.write(buffer, 0, count)
                }
            }
            return output.toString(Charsets.UTF_8.name())
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MILLIS = 10_000
        private const val READ_TIMEOUT_MILLIS = 20_000
        private const val MAX_SUBTITLE_BYTES = 5 * 1024 * 1024
    }
}
