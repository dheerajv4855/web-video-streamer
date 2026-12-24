package com.zapvideostreamer.core.adblock.filters

import org.json.JSONObject
import java.io.File

data class FilterListCacheMetadata(
    val etag: String? = null,
    val lastModified: String? = null,
    val fetchedAtMillis: Long = 0L,
    val ruleCount: Int = 0,
)

interface FilterListCache {
    fun readList(listId: String): String?

    fun writeList(
        listId: String,
        text: String,
    )

    fun readMetadata(listId: String): FilterListCacheMetadata?

    fun writeMetadata(
        listId: String,
        metadata: FilterListCacheMetadata,
    )

    fun readEngine(): ByteArray?

    fun writeEngine(bytes: ByteArray)

    fun readEngineKey(): String?

    fun writeEngineKey(key: String)

    fun clearEngine()
}

class InMemoryFilterListCache : FilterListCache {
    private val lists = mutableMapOf<String, String>()
    private val metadata = mutableMapOf<String, FilterListCacheMetadata>()
    private var engine: ByteArray? = null
    private var engineKey: String? = null

    override fun readList(listId: String): String? = lists[listId]

    override fun writeList(
        listId: String,
        text: String,
    ) {
        lists[listId] = text
    }

    override fun readMetadata(listId: String): FilterListCacheMetadata? = metadata[listId]

    override fun writeMetadata(
        listId: String,
        metadata: FilterListCacheMetadata,
    ) {
        this.metadata[listId] = metadata
    }

    override fun readEngine(): ByteArray? = engine

    override fun writeEngine(bytes: ByteArray) {
        engine = bytes
    }

    override fun readEngineKey(): String? = engineKey

    override fun writeEngineKey(key: String) {
        engineKey = key
    }

    override fun clearEngine() {
        engine = null
        engineKey = null
    }
}

class FileFilterListCache(
    private val directory: File,
) : FilterListCache {
    private val listsDir = File(directory, "lists")
    private val metadataDir = File(directory, "meta")
    private val engineFile = File(directory, "engine.bin")
    private val engineKeyFile = File(directory, "engine.key")

    override fun readList(listId: String): String? {
        val file = File(listsDir, "$listId.txt")
        return if (file.isFile) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    override fun writeList(
        listId: String,
        text: String,
    ) {
        listsDir.mkdirs()
        File(listsDir, "$listId.txt").writeText(text, Charsets.UTF_8)
    }

    override fun readMetadata(listId: String): FilterListCacheMetadata? {
        val file = File(metadataDir, "$listId.json")
        if (!file.isFile) return null
        return runCatching {
            val json = JSONObject(file.readText(Charsets.UTF_8))
            FilterListCacheMetadata(
                etag = json.optStringOrNull("etag"),
                lastModified = json.optStringOrNull("lastModified"),
                fetchedAtMillis = json.optLong("fetchedAtMillis", 0L),
                ruleCount = json.optInt("ruleCount", 0),
            )
        }.getOrNull()
    }

    override fun writeMetadata(
        listId: String,
        metadata: FilterListCacheMetadata,
    ) {
        metadataDir.mkdirs()
        val json =
            JSONObject()
                .put("etag", metadata.etag ?: JSONObject.NULL)
                .put("lastModified", metadata.lastModified ?: JSONObject.NULL)
                .put("fetchedAtMillis", metadata.fetchedAtMillis)
                .put("ruleCount", metadata.ruleCount)
        File(metadataDir, "$listId.json").writeText(json.toString(), Charsets.UTF_8)
    }

    override fun readEngine(): ByteArray? =
        if (engineFile.isFile) runCatching { engineFile.readBytes() }.getOrNull() else null

    override fun writeEngine(bytes: ByteArray) {
        directory.mkdirs()
        engineFile.writeBytes(bytes)
    }

    override fun readEngineKey(): String? =
        if (engineKeyFile.isFile) runCatching { engineKeyFile.readText(Charsets.UTF_8) }.getOrNull() else null

    override fun writeEngineKey(key: String) {
        directory.mkdirs()
        engineKeyFile.writeText(key, Charsets.UTF_8)
    }

    override fun clearEngine() {
        engineFile.delete()
        engineKeyFile.delete()
    }
}

private fun JSONObject.optStringOrNull(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key).takeIf { it.isNotEmpty() }
}
