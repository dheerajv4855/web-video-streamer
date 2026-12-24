package com.zapvideostreamer.app.browser

import android.content.Context
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.util.UUID

enum class DownloadState {
    ENQUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED,
    BLOCKED,
}

data class DownloadItem(
    val id: String,
    val url: String,
    val fileName: String,
    val state: DownloadState,
    val bytesDownloaded: Long,
    val totalBytes: Long,
    val savedPath: String?,
    val error: String?,
    val requestedAtMillis: Long,
) {
    val progressPercent: Int?
        get() =
            if (totalBytes > 0L) {
                ((bytesDownloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
            } else {
                null
            }
}

private data class DownloadMeta(
    val url: String,
    val fileName: String,
    val requestedAtMillis: Long,
)

class DownloadRepository(
    context: Context,
    scope: CoroutineScope,
) {
    private val workManager = WorkManager.getInstance(context.applicationContext)
    private val metadata = MutableStateFlow<Map<String, DownloadMeta>>(emptyMap())

    val downloads: StateFlow<List<DownloadItem>> =
        combine(workManager.getWorkInfosByTagFlow(TAG), metadata) { workInfos, meta ->
            workInfos
                .map { workInfo -> toItem(workInfo, meta[workInfo.id.toString()]) }
                .sortedByDescending { it.requestedAtMillis }
        }.stateIn(scope, SharingStarted.WhileSubscribed(5_000L), emptyList())

    fun enqueue(
        url: String,
        fileName: String,
        mimeType: String?,
        userAgent: String?,
    ): UUID {
        val request =
            OneTimeWorkRequestBuilder<DownloadWorker>()
                .setInputData(
                    workDataOf(
                        DownloadWorker.KEY_URL to url,
                        DownloadWorker.KEY_FILE_NAME to fileName,
                        DownloadWorker.KEY_MIME_TYPE to mimeType,
                        DownloadWorker.KEY_USER_AGENT to userAgent,
                    ),
                ).addTag(TAG)
                .build()
        metadata.update {
            it +
                (
                    request.id.toString() to
                        DownloadMeta(
                            url = url,
                            fileName = fileName,
                            requestedAtMillis = System.currentTimeMillis(),
                        )
                )
        }
        workManager.enqueue(request)
        return request.id
    }

    fun cancel(workId: String) {
        if (runCatching { workManager.cancelWorkById(UUID.fromString(workId)) }.isFailure) {
            return
        }
    }

    private fun toItem(
        workInfo: WorkInfo,
        meta: DownloadMeta?,
    ): DownloadItem {
        val progress = workInfo.progress
        val output = workInfo.outputData
        val url =
            progress.getString(DownloadWorker.KEY_URL) ?: output.getString(DownloadWorker.KEY_URL)
                ?: meta?.url.orEmpty()
        val fileName =
            progress.getString(DownloadWorker.KEY_FILE_NAME)
                ?: output.getString(DownloadWorker.KEY_FILE_NAME)
                ?: meta?.fileName.orEmpty()
        val savedPath =
            output.getString(DownloadWorker.KEY_SAVED_PATH)
                ?: progress.getString(DownloadWorker.KEY_SAVED_PATH)
        val error = progress.getString(DownloadWorker.KEY_ERROR) ?: output.getString(DownloadWorker.KEY_ERROR)
        val requestedAt = meta?.requestedAtMillis ?: 0L
        return DownloadItem(
            id = workInfo.id.toString(),
            url = url,
            fileName = fileName,
            state = workInfo.state.toDownloadState(),
            bytesDownloaded = progress.getLong(DownloadWorker.KEY_BYTES, 0L),
            totalBytes = progress.getLong(DownloadWorker.KEY_TOTAL, -1L),
            savedPath = savedPath,
            error = error,
            requestedAtMillis = requestedAt,
        )
    }

    private fun WorkInfo.State.toDownloadState(): DownloadState =
        when (this) {
            WorkInfo.State.ENQUEUED -> DownloadState.ENQUEUED
            WorkInfo.State.RUNNING -> DownloadState.RUNNING
            WorkInfo.State.SUCCEEDED -> DownloadState.SUCCEEDED
            WorkInfo.State.FAILED -> DownloadState.FAILED
            WorkInfo.State.CANCELLED -> DownloadState.CANCELLED
            WorkInfo.State.BLOCKED -> DownloadState.BLOCKED
        }

    companion object {
        const val TAG = "wvc_downloads"
    }
}
