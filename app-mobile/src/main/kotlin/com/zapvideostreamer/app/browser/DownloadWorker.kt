package com.zapvideostreamer.app.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.webkit.URLUtil
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.zapvideostreamer.app.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class DownloadWorker(
    appContext: Context,
    private val params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    private data class DownloadRequest(
        val url: String,
        val target: File,
        val userAgent: String?,
        val notificationId: Int,
    )

    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            val url = inputData.getString(KEY_URL)
            if (url.isNullOrBlank()) return@withContext Result.failure(workDataOf(KEY_ERROR to "Missing URL"))
            val requestedName =
                inputData.getString(KEY_FILE_NAME)?.takeIf { it.isNotBlank() }
                    ?: URLUtil.guessFileName(url, null, inputData.getString(KEY_MIME_TYPE))
            val directory =
                applicationContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                    ?: File(applicationContext.filesDir, "downloads")
            directory.mkdirs()
            val request =
                DownloadRequest(
                    url = url,
                    target = uniqueTarget(directory, requestedName),
                    userAgent = inputData.getString(KEY_USER_AGENT),
                    notificationId = id.hashCode(),
                )
            performDownload(request)
        }

    private suspend fun performDownload(request: DownloadRequest): Result {
        var connection: HttpURLConnection? = null
        return try {
            setForeground(createForegroundInfo(request.notificationId, request.target.name, 0, -1L))
            setProgress(progressData(request, downloaded = 0L, totalBytes = -1L, savedPath = null))
            connection = openConnection(request.url, request.userAgent)
            val status = connection.responseCode
            if (status !in 200..299) {
                Result.failure(workDataOf(KEY_ERROR to "HTTP $status"))
            } else {
                val totalBytes = connection.contentLengthLong
                val downloaded = streamToFile(request, connection, totalBytes)
                setProgress(
                    progressData(
                        request = request,
                        downloaded = downloaded,
                        totalBytes = totalBytes,
                        savedPath = request.target.absolutePath,
                    ),
                )
                Result.success(
                    workDataOf(
                        KEY_URL to request.url,
                        KEY_FILE_NAME to request.target.name,
                        KEY_SAVED_PATH to request.target.absolutePath,
                    ),
                )
            }
        } catch (cancellation: CancellationException) {
            request.target.delete()
            throw cancellation
        } catch (error: IOException) {
            request.target.delete()
            Result.failure(workDataOf(KEY_ERROR to (error.message ?: error.javaClass.simpleName)))
        } finally {
            connection?.disconnect()
        }
    }

    private suspend fun streamToFile(
        request: DownloadRequest,
        connection: HttpURLConnection,
        totalBytes: Long,
    ): Long {
        val input = connection.inputStream
        val output = request.target.outputStream()
        try {
            var downloaded = 0L
            var lastUpdate = 0L
            val buffer = ByteArray(BUFFER_SIZE)
            while (true) {
                if (isStopped) throw CancellationException("Download cancelled")
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                downloaded += count
                val now = System.currentTimeMillis()
                if (now - lastUpdate >= PROGRESS_INTERVAL_MILLIS) {
                    lastUpdate = now
                    val percent =
                        if (totalBytes > 0L) {
                            ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        } else {
                            0
                        }
                    setProgress(progressData(request, downloaded, totalBytes, savedPath = null))
                    setForeground(
                        createForegroundInfo(request.notificationId, request.target.name, percent, totalBytes),
                    )
                }
            }
            return downloaded
        } finally {
            input.close()
            output.close()
        }
    }

    private fun openConnection(
        url: String,
        userAgent: String?,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "*/*")
            userAgent?.takeIf { it.isNotBlank() }?.let { setRequestProperty("User-Agent", it) }
        }

    private fun progressData(
        request: DownloadRequest,
        downloaded: Long,
        totalBytes: Long,
        savedPath: String?,
    ): Data =
        if (savedPath == null) {
            workDataOf(
                KEY_URL to request.url,
                KEY_FILE_NAME to request.target.name,
                KEY_BYTES to downloaded,
                KEY_TOTAL to totalBytes,
            )
        } else {
            workDataOf(
                KEY_URL to request.url,
                KEY_FILE_NAME to request.target.name,
                KEY_BYTES to downloaded,
                KEY_TOTAL to totalBytes,
                KEY_SAVED_PATH to savedPath,
            )
        }

    private fun createForegroundInfo(
        notificationId: Int,
        fileName: String,
        progressPercent: Int,
        totalBytes: Long,
    ): ForegroundInfo {
        createChannel()
        val notification =
            NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(applicationContext.getString(R.string.download_notification_title))
                .setContentText(fileName)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(100, progressPercent, totalBytes <= 0L)
                .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notificationId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun createChannel() {
        val manager = applicationContext.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(
                CHANNEL_ID,
                "Downloads",
                NotificationManager.IMPORTANCE_LOW,
            )
        manager.createNotificationChannel(channel)
    }

    private fun uniqueTarget(
        directory: File,
        requestedName: String,
    ): File {
        val sanitized =
            requestedName
                .replace(Regex("[^A-Za-z0-9._ -]"), "_")
                .trim()
                .trimStart('.')
                .ifBlank { "download" }
        var candidate = File(directory, sanitized)
        if (!candidate.exists()) return candidate
        val dot = sanitized.lastIndexOf('.')
        val base = if (dot > 0) sanitized.substring(0, dot) else sanitized
        val extension = if (dot > 0) sanitized.substring(dot) else ""
        var index = 1
        while (candidate.exists()) {
            candidate = File(directory, "$base ($index)$extension")
            index++
        }
        return candidate
    }

    companion object {
        const val KEY_URL = "url"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_MIME_TYPE = "mime_type"
        const val KEY_USER_AGENT = "user_agent"
        const val KEY_BYTES = "bytes"
        const val KEY_TOTAL = "total"
        const val KEY_SAVED_PATH = "saved_path"
        const val KEY_ERROR = "error"
        private const val CHANNEL_ID = "wvc_downloads"
        private const val PROGRESS_INTERVAL_MILLIS = 250L
        private const val BUFFER_SIZE = 64 * 1024
    }
}
