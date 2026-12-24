package com.zapvideostreamer.core.common.logging

enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR,
}

data class LogEntry(
    val timestampMillis: Long,
    val level: LogLevel,
    val tag: String,
    val message: String,
    val fields: Map<String, String>,
)

object LogRedaction {
    private val SENSITIVE_KEY_FRAGMENTS =
        listOf(
            "authorization",
            "cookie",
            "token",
            "password",
            "secret",
            "api_key",
            "apikey",
            "private_key",
        )

    fun redact(fields: Map<String, String>): Map<String, String> =
        fields.mapValues { (key, value) ->
            val normalized = key.lowercase()
            if (SENSITIVE_KEY_FRAGMENTS.any { normalized.contains(it) }) "***" else value
        }
}

@Suppress("TooManyFunctions")
class StructuredLogger(
    private val clock: () -> Long = System::currentTimeMillis,
    private val sink: (LogEntry) -> Unit = {},
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) {
    private val lock = Any()
    private val entries = ArrayDeque<LogEntry>()

    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    fun log(
        level: LogLevel,
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) {
        val entry =
            LogEntry(
                timestampMillis = clock(),
                level = level,
                tag = tag,
                message = message,
                fields = LogRedaction.redact(fields),
            )
        synchronized(lock) {
            entries.addLast(entry)
            while (entries.size > maxEntries) {
                entries.removeFirst()
            }
        }
        sink(entry)
    }

    fun debug(
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) = log(LogLevel.DEBUG, tag, message, fields)

    fun info(
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) = log(LogLevel.INFO, tag, message, fields)

    fun warn(
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) = log(LogLevel.WARN, tag, message, fields)

    fun error(
        tag: String,
        message: String,
        fields: Map<String, String> = emptyMap(),
    ) = log(LogLevel.ERROR, tag, message, fields)

    fun recent(): List<LogEntry> =
        synchronized(lock) {
            entries.toList()
        }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    fun format(entry: LogEntry): String {
        val suffix =
            if (entry.fields.isEmpty()) {
                ""
            } else {
                " " + entry.fields.entries.joinToString(" ") { "${it.key}=${it.value}" }
            }
        return "${entry.level}/${entry.tag}: ${entry.message}$suffix"
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 250
    }
}
