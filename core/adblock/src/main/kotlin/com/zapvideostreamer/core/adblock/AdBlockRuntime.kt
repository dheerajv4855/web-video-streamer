package com.zapvideostreamer.core.adblock

import android.content.Context
import com.zapvideostreamer.core.adblock.engine.createAdBlockEngine
import com.zapvideostreamer.core.adblock.filters.AndroidAssetBundledListProvider
import com.zapvideostreamer.core.adblock.filters.FileFilterListCache
import com.zapvideostreamer.core.adblock.filters.FilterListManager
import com.zapvideostreamer.core.adblock.filters.HttpUrlConnectionFilterListFetcher
import com.zapvideostreamer.core.adblock.filters.SharedPreferencesFilterListToggleStore
import com.zapvideostreamer.core.adblock.shields.SharedPreferencesBlockedStatsStore
import com.zapvideostreamer.core.adblock.shields.SharedPreferencesShieldsSettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File

class AdBlockRuntime private constructor(
    val controller: AdBlockController,
    private val scope: CoroutineScope,
) : AutoCloseable {
    override fun close() {
        scope.cancel()
        controller.close()
    }

    companion object {
        @Volatile
        private var instance: AdBlockRuntime? = null

        fun get(context: Context): AdBlockRuntime =
            instance ?: synchronized(this) {
                instance ?: create(context).also { instance = it }
            }

        private fun create(context: Context): AdBlockRuntime {
            val appContext = context.applicationContext
            val engine = createAdBlockEngine()
            val filterLists =
                FilterListManager(
                    engine = engine,
                    cache = FileFilterListCache(File(appContext.filesDir, "adblock_cache")),
                    fetcher = HttpUrlConnectionFilterListFetcher(),
                    toggleStore = SharedPreferencesFilterListToggleStore.create(appContext),
                    bundledProvider = AndroidAssetBundledListProvider(appContext.assets),
                )
            val controller =
                AdBlockController(
                    engine = engine,
                    filterListManager = filterLists,
                    shieldsSettings = SharedPreferencesShieldsSettingsStore.create(appContext),
                    blockedStats = SharedPreferencesBlockedStatsStore.create(appContext),
                    resourcesJsonProvider = {
                        appContext.assets
                            .open("adblock/resources.json")
                            .bufferedReader(Charsets.UTF_8)
                            .use { it.readText() }
                    },
                )
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            scope.launch {
                controller.initialize()
                controller.updateFilterLists(force = false)
            }
            return AdBlockRuntime(controller, scope)
        }
    }
}
