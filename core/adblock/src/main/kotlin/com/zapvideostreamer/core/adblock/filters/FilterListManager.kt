package com.zapvideostreamer.core.adblock.filters

import com.zapvideostreamer.core.adblock.engine.AdBlockEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest

class FilterListManager(
    private val engine: AdBlockEngine,
    private val cache: FilterListCache,
    private val fetcher: FilterListFetcher,
    private val toggleStore: FilterListToggleStore,
    private val bundledProvider: BundledListProvider = BundledListProvider { null },
    private val descriptors: List<FilterListDescriptor> = DefaultFilterLists.all,
    private val updateIntervalMillis: Long = DEFAULT_UPDATE_INTERVAL_MILLIS,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class RefreshOutcome(
        val status: FilterListStatus,
        val updatedId: String? = null,
        val notModifiedId: String? = null,
        val failure: Pair<String, String>? = null,
    )

    private val mutex = Mutex()
    private val _state =
        MutableStateFlow(
            FilterListManagerState(engineAvailable = engine.isAvailable),
        )
    val state: StateFlow<FilterListManagerState> = _state.asStateFlow()

    suspend fun initialize() {
        mutex.withLock {
            withContext(ioDispatcher) {
                val statuses = descriptors.map(::buildStatus)
                _state.value =
                    _state.value.copy(
                        lists = statuses,
                        engineAvailable = engine.isAvailable,
                    )
                loadEngine(statuses)
            }
        }
    }

    suspend fun setListEnabled(
        listId: String,
        enabled: Boolean,
    ) {
        mutex.withLock {
            withContext(ioDispatcher) {
                if (descriptors.none { it.id == listId }) return@withContext
                toggleStore.setEnabled(listId, enabled)
                val current = _state.value.lists.ifEmpty { descriptors.map(::buildStatus) }
                val updated =
                    current.map { status ->
                        if (status.descriptor.id == listId) status.copy(enabled = enabled) else status
                    }
                loadEngine(updated)
            }
        }
    }

    suspend fun update(force: Boolean = false): FilterListUpdateResult =
        mutex.withLock {
            withContext(ioDispatcher) {
                performUpdate(force)
            }
        }

    private suspend fun performUpdate(force: Boolean): FilterListUpdateResult {
        val now = clock()
        val current = _state.value.lists.ifEmpty { descriptors.map(::buildStatus) }
        _state.value =
            _state.value.copy(
                lists = current,
                isUpdating = true,
                error = null,
            )

        val updatedLists = mutableListOf<FilterListStatus>()
        val updatedIds = mutableListOf<String>()
        val notModifiedIds = mutableListOf<String>()
        val failed = linkedMapOf<String, String>()
        var contentChanged = false

        for (status in current) {
            if (!status.enabled) {
                updatedLists += status
                continue
            }
            val outcome = refreshList(status, now, force)
            updatedLists += outcome.status
            outcome.updatedId?.let {
                updatedIds += it
                contentChanged = true
            }
            outcome.notModifiedId?.let { notModifiedIds += it }
            outcome.failure?.let { failed[it.first] = it.second }
        }

        if (contentChanged || !_state.value.engineLoaded) {
            loadEngine(updatedLists)
        }

        _state.value =
            _state.value.copy(
                lists = updatedLists,
                isUpdating = false,
                lastUpdatedMillis = now,
                error = formatFailures(failed) ?: _state.value.error,
            )
        return FilterListUpdateResult(
            updatedIds = updatedIds,
            notModifiedIds = notModifiedIds,
            failed = failed,
        )
    }

    private suspend fun refreshList(
        status: FilterListStatus,
        now: Long,
        force: Boolean,
    ): RefreshOutcome {
        val id = status.descriptor.id
        val cachedText = cache.readList(id)
        val metadata = cache.readMetadata(id)
        if (!isStale(force, cachedText, metadata, now)) return RefreshOutcome(status)
        return try {
            val result = fetcher.fetch(status.descriptor.url, metadata?.etag, metadata?.lastModified)
            if (result.notModified) {
                handleNotModified(status, cachedText, metadata, result, now)
            } else {
                handleFetched(status, result, now)
            }
        } catch (error: IOException) {
            val message = error.message ?: error.javaClass.simpleName
            RefreshOutcome(
                status = status.copy(lastError = message),
                failure = id to message,
            )
        }
    }

    private fun isStale(
        force: Boolean,
        cachedText: String?,
        metadata: FilterListCacheMetadata?,
        now: Long,
    ): Boolean {
        val missingContent = cachedText == null || metadata == null
        val expired = metadata != null && now - metadata.fetchedAtMillis >= updateIntervalMillis
        return force || missingContent || expired
    }

    private fun handleNotModified(
        status: FilterListStatus,
        cachedText: String?,
        metadata: FilterListCacheMetadata?,
        result: FetchResult,
        now: Long,
    ): RefreshOutcome {
        val id = status.descriptor.id
        val newMetadata =
            FilterListCacheMetadata(
                etag = result.etag ?: metadata?.etag,
                lastModified = result.lastModified ?: metadata?.lastModified,
                fetchedAtMillis = now,
                ruleCount = metadata?.ruleCount ?: countRules(cachedText.orEmpty()),
            )
        cache.writeMetadata(id, newMetadata)
        val source = if (cachedText != null) FilterListSource.CACHE else status.source
        return RefreshOutcome(
            status =
                status.copy(
                    source = source,
                    fetchedAtMillis = now,
                    etag = newMetadata.etag,
                    lastModified = newMetadata.lastModified,
                    ruleCount = newMetadata.ruleCount,
                    lastError = null,
                ),
            notModifiedId = id,
        )
    }

    private fun handleFetched(
        status: FilterListStatus,
        result: FetchResult,
        now: Long,
    ): RefreshOutcome {
        val id = status.descriptor.id
        val body = result.body ?: throw IOException("Empty filter list response")
        cache.writeList(id, body)
        val ruleCount = countRules(body)
        val newMetadata =
            FilterListCacheMetadata(
                etag = result.etag,
                lastModified = result.lastModified,
                fetchedAtMillis = now,
                ruleCount = ruleCount,
            )
        cache.writeMetadata(id, newMetadata)
        return RefreshOutcome(
            status =
                status.copy(
                    source = FilterListSource.CACHE,
                    fetchedAtMillis = now,
                    etag = newMetadata.etag,
                    lastModified = newMetadata.lastModified,
                    ruleCount = ruleCount,
                    lastError = null,
                ),
            updatedId = id,
        )
    }

    private fun formatFailures(failed: Map<String, String>): String? =
        if (failed.isEmpty()) {
            null
        } else {
            failed.entries.joinToString("; ") { "${it.key}: ${it.value}" }
        }

    private fun buildStatus(descriptor: FilterListDescriptor): FilterListStatus {
        val enabled = toggleStore.isEnabled(descriptor)
        val cachedText = cache.readList(descriptor.id)
        val metadata = cache.readMetadata(descriptor.id)
        if (cachedText != null) {
            return FilterListStatus(
                descriptor = descriptor,
                enabled = enabled,
                source = FilterListSource.CACHE,
                fetchedAtMillis = metadata?.fetchedAtMillis,
                etag = metadata?.etag,
                lastModified = metadata?.lastModified,
                ruleCount = metadata?.ruleCount ?: countRules(cachedText),
            )
        }
        val bundledText = descriptor.bundledAssetPath?.let(bundledProvider::read)
        return if (bundledText != null) {
            FilterListStatus(
                descriptor = descriptor,
                enabled = enabled,
                source = FilterListSource.BUNDLED,
                ruleCount = countRules(bundledText),
            )
        } else {
            FilterListStatus(
                descriptor = descriptor,
                enabled = enabled,
                source = FilterListSource.MISSING,
            )
        }
    }

    private fun loadEngine(statuses: List<FilterListStatus>) {
        val rules =
            buildString {
                statuses
                    .asSequence()
                    .filter { it.enabled }
                    .forEach { status ->
                        val text =
                            cache.readList(status.descriptor.id)
                                ?: status.descriptor.bundledAssetPath?.let(bundledProvider::read)
                                ?: return@forEach
                        append(text)
                        if (!text.endsWith('\n')) append('\n')
                    }
            }
        val key = sha256(rules)
        val cachedEngineKey = cache.readEngineKey()
        val cachedEngine = cache.readEngine()
        val restored =
            cachedEngineKey == key &&
                cachedEngine != null &&
                engine.deserialize(cachedEngine)

        val loaded =
            if (restored) {
                true
            } else {
                val success = engine.loadFilterList(rules)
                if (success) {
                    engine.serialize()?.let { bytes ->
                        cache.writeEngine(bytes)
                        cache.writeEngineKey(key)
                    }
                } else {
                    cache.clearEngine()
                }
                success
            }

        _state.value =
            _state.value.copy(
                lists = statuses,
                engineLoaded = loaded,
                engineAvailable = engine.isAvailable,
                error =
                    if (!engine.isAvailable) {
                        "Ad blocking engine is unavailable on this device"
                    } else {
                        _state.value.error
                    },
            )
    }

    companion object {
        const val DEFAULT_UPDATE_INTERVAL_MILLIS: Long = 24L * 60L * 60L * 1000L
        private const val HEX_DIGITS = "0123456789abcdef"

        fun countRules(text: String): Int =
            text.lineSequence().count { line ->
                val trimmed = line.trim()
                trimmed.isNotEmpty() && !trimmed.startsWith("!") && !trimmed.startsWith("[")
            }

        private fun sha256(text: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            val result = StringBuilder(digest.size * 2)
            digest.forEach { byte ->
                val value = byte.toInt() and 0xFF
                result.append(HEX_DIGITS[value ushr 4])
                result.append(HEX_DIGITS[value and 0x0F])
            }
            return result.toString()
        }
    }
}
