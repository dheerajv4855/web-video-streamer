package com.zapvideostreamer.core.adblock.shields

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

data class SiteStats(
    val blockedRequests: Long = 0L,
    val hiddenElements: Long = 0L,
) {
    val total: Long
        get() = blockedRequests + hiddenElements
}

data class BlockedStatsSnapshot(
    val total: SiteStats = SiteStats(),
    val bySite: Map<String, SiteStats> = emptyMap(),
) {
    fun statsFor(host: String): SiteStats = bySite[SiteHost.key(host)] ?: SiteStats()
}

interface BlockedStatsStore {
    val stats: StateFlow<BlockedStatsSnapshot>

    fun recordBlockedRequest(
        host: String,
        count: Long = 1L,
    )

    fun recordHiddenElements(
        host: String,
        count: Long,
    )

    fun reset()
}

class InMemoryBlockedStatsStore(
    initial: BlockedStatsSnapshot = BlockedStatsSnapshot(),
) : BlockedStatsStore {
    private val lock = Any()
    private val state = MutableStateFlow(initial)
    override val stats: StateFlow<BlockedStatsSnapshot> = state.asStateFlow()

    override fun recordBlockedRequest(
        host: String,
        count: Long,
    ) {
        if (count <= 0L) return
        synchronized(lock) {
            state.value = update(state.value, host) { old -> old.copy(blockedRequests = old.blockedRequests + count) }
        }
    }

    override fun recordHiddenElements(
        host: String,
        count: Long,
    ) {
        if (count <= 0L) return
        synchronized(lock) {
            state.value = update(state.value, host) { old -> old.copy(hiddenElements = old.hiddenElements + count) }
        }
    }

    override fun reset() {
        synchronized(lock) {
            state.value = BlockedStatsSnapshot()
        }
    }

    private fun update(
        snapshot: BlockedStatsSnapshot,
        host: String,
        transform: (SiteStats) -> SiteStats,
    ): BlockedStatsSnapshot {
        val normalized = SiteHost.key(host)
        val total = transform(snapshot.total)
        if (normalized.isBlank()) return snapshot.copy(total = total)
        val site = transform(snapshot.bySite[normalized] ?: SiteStats())
        return snapshot.copy(total = total, bySite = snapshot.bySite + (normalized to site))
    }
}

class SharedPreferencesBlockedStatsStore(
    private val preferences: SharedPreferences,
) : BlockedStatsStore {
    private val lock = Any()
    private val state = MutableStateFlow(load())
    override val stats: StateFlow<BlockedStatsSnapshot> = state.asStateFlow()

    override fun recordBlockedRequest(
        host: String,
        count: Long,
    ) {
        if (count <= 0L) return
        mutate(host) { old -> old.copy(blockedRequests = old.blockedRequests + count) }
    }

    override fun recordHiddenElements(
        host: String,
        count: Long,
    ) {
        if (count <= 0L) return
        mutate(host) { old -> old.copy(hiddenElements = old.hiddenElements + count) }
    }

    override fun reset() {
        synchronized(lock) {
            state.value = BlockedStatsSnapshot()
            preferences.edit().remove(KEY_STATS).apply()
        }
    }

    private fun mutate(
        host: String,
        transform: (SiteStats) -> SiteStats,
    ) {
        val normalized = SiteHost.key(host)
        synchronized(lock) {
            val current = state.value
            val total = transform(current.total)
            val updated =
                if (normalized.isBlank()) {
                    current.copy(total = total)
                } else {
                    val site = transform(current.bySite[normalized] ?: SiteStats())
                    current.copy(total = total, bySite = current.bySite + (normalized to site))
                }
            state.value = updated
            preferences.edit().putString(KEY_STATS, serialize(updated)).apply()
        }
    }

    private fun load(): BlockedStatsSnapshot {
        val raw = preferences.getString(KEY_STATS, null) ?: return BlockedStatsSnapshot()
        return runCatching {
            val root = JSONObject(raw)
            val totalJson = root.optJSONObject("total") ?: JSONObject()
            val bySiteJson = root.optJSONObject("bySite") ?: JSONObject()
            val bySite =
                bySiteJson.keys().asSequence().associateWith { host ->
                    val json = bySiteJson.optJSONObject(host) ?: JSONObject()
                    SiteStats(
                        blockedRequests = json.optLong("blockedRequests", 0L),
                        hiddenElements = json.optLong("hiddenElements", 0L),
                    )
                }
            BlockedStatsSnapshot(
                total =
                    SiteStats(
                        blockedRequests = totalJson.optLong("blockedRequests", 0L),
                        hiddenElements = totalJson.optLong("hiddenElements", 0L),
                    ),
                bySite = bySite,
            )
        }.getOrDefault(BlockedStatsSnapshot())
    }

    private fun serialize(snapshot: BlockedStatsSnapshot): String {
        val root = JSONObject()
        root.put("total", serializeSite(snapshot.total))
        val bySite = JSONObject()
        snapshot.bySite.forEach { (host, stats) -> bySite.put(host, serializeSite(stats)) }
        root.put("bySite", bySite)
        return root.toString()
    }

    private fun serializeSite(stats: SiteStats): JSONObject =
        JSONObject()
            .put("blockedRequests", stats.blockedRequests)
            .put("hiddenElements", stats.hiddenElements)

    companion object {
        private const val KEY_STATS = "stats_v1"

        fun create(context: Context): SharedPreferencesBlockedStatsStore =
            SharedPreferencesBlockedStatsStore(
                context.getSharedPreferences("adblock_stats", Context.MODE_PRIVATE),
            )
    }
}
