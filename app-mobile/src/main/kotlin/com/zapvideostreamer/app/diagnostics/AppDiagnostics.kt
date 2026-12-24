package com.zapvideostreamer.app.diagnostics

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.zapvideostreamer.core.common.logging.LogEntry
import com.zapvideostreamer.core.common.logging.LogLevel
import com.zapvideostreamer.core.common.logging.StructuredLogger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

class AppDiagnostics private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, 0)
    private val crashDirectory = File(appContext.filesDir, "diagnostics/crashes")
    private val _optIn = MutableStateFlow(preferences.getBoolean(KEY_OPT_IN, false))
    val optIn: StateFlow<Boolean> = _optIn.asStateFlow()
    private val logger =
        StructuredLogger(
            maxEntries = 300,
            sink = { entry -> writeLogcat(entry) },
        )

    init {
        installCrashHandler()
    }

    fun setOptIn(enabled: Boolean) {
        preferences.edit { putBoolean(KEY_OPT_IN, enabled) }
        _optIn.value = enabled
    }

    fun log(
        level: LogLevel,
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        logger.log(level, tag, message, fields)
        if (_optIn.value && (level == LogLevel.WARN || level == LogLevel.ERROR)) {
            appendEvent(level, tag, message, fields)
        }
    }

    fun recentLogs(): List<LogEntry> = logger.recent()

    fun crashReportFiles(): List<File> =
        crashDirectory.listFiles()?.filter { it.isFile }?.sortedByDescending { it.name }.orEmpty()

    fun clearCrashReports() {
        runCatching {
            crashDirectory.listFiles()?.forEach { it.delete() }
        }
    }

    private fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (_optIn.value) {
                writeCrashReport(thread, throwable)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun writeCrashReport(
        thread: Thread,
        throwable: Throwable,
    ) {
        runCatching {
            crashDirectory.mkdirs()
            val file = File(crashDirectory, "crash-${System.currentTimeMillis()}.log")
            file.writeText(
                buildString {
                    appendLine("timestamp=${System.currentTimeMillis()}")
                    appendLine("thread=${thread.name}")
                    appendLine("exception=${throwable.javaClass.name}: ${throwable.message}")
                    appendLine(throwable.stackTraceToString())
                },
                Charsets.UTF_8,
            )
        }
    }

    private fun appendEvent(
        level: LogLevel,
        tag: String,
        message: String,
        fields: Map<String, String>,
    ) {
        runCatching {
            crashDirectory.mkdirs()
            val file = File(crashDirectory, "events.log")
            val redacted = logger.format(LogEntry(System.currentTimeMillis(), level, tag, message, fields))
            file.appendText("$redacted\n", Charsets.UTF_8)
        }
    }

    private fun writeLogcat(entry: LogEntry) {
        val priority =
            when (entry.level) {
                LogLevel.DEBUG -> Log.DEBUG
                LogLevel.INFO -> Log.INFO
                LogLevel.WARN -> Log.WARN
                LogLevel.ERROR -> Log.ERROR
            }
        Log.println(priority, "WVC/${entry.tag}", logger.format(entry))
    }

    companion object {
        private const val PREFERENCES_NAME = "diagnostics_settings"
        private const val KEY_OPT_IN = "crash_reports_opt_in"

        @Volatile
        private var instance: AppDiagnostics? = null

        fun get(context: Context): AppDiagnostics =
            instance ?: synchronized(this) {
                instance ?: AppDiagnostics(context).also { instance = it }
            }
    }
}
