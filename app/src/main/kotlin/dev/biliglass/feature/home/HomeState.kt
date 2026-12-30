package dev.biliglass.feature.home

import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import dev.biliglass.data.discovery.DiscoveryFilter
import dev.biliglass.feature.feed.FeedAnchorStore

internal const val HomeReselectDoubleTapMillis = 500L

internal fun isHomeDoubleReselect(nowMillis: Long, lastReselectMillis: Long): Boolean =
    lastReselectMillis > 0L && nowMillis >= lastReselectMillis &&
        nowMillis - lastReselectMillis <= HomeReselectDoubleTapMillis

/** Home tab, per-channel anchors and one-shot refresh requests kept above navigation. */
@Stable
class HomeState {
    var selectedTabIndex by mutableIntStateOf(0)
    var selectedTabId: String? = null
    var lastReselectToken by mutableIntStateOf(0)
    var lastReselectAtMillis: Long = 0L
    var lastReselectRefreshAtMillis: Long = 0L
    private val anchors = mutableMapOf<String, FeedAnchorStore>()
    private val appliedFilters = mutableMapOf<String, DiscoveryFilter>()
    val pendingRefresh = mutableStateMapOf<String, Boolean>()
    val pendingReselect = mutableStateMapOf<String, Int>()

    fun anchorFor(tabId: String): FeedAnchorStore = anchors.getOrPut(tabId) { FeedAnchorStore() }

    fun requestRefresh(tabId: String) {
        pendingRefresh[tabId] = true
    }

    fun refreshRequested(tabId: String): Boolean = pendingRefresh[tabId] == true

    fun consumeRefresh(tabId: String) {
        pendingRefresh.remove(tabId)
    }

    /** Records a channel's runtime filter; true only when a previously seen filter changed. */
    fun recordFilter(tabId: String, filter: DiscoveryFilter): Boolean {
        val previous = appliedFilters[tabId]
        appliedFilters[tabId] = filter
        return previous != null && previous != filter
    }

    /** Requests a scroll-to-top (or refresh when already at top) for an embedded channel. */
    fun requestReselect(tabId: String) {
        pendingReselect[tabId] = (pendingReselect[tabId] ?: 0) + 1
    }

    fun reselectRequested(tabId: String): Int = pendingReselect[tabId] ?: 0

    fun consumeReselect(tabId: String) {
        pendingReselect.remove(tabId)
    }

    internal fun encodeForSave(): List<String> = buildList {
        add(selectedTabIndex.toString())
        add(selectedTabId.orEmpty())
        anchors.toSortedMap().forEach { (tabId, anchor) ->
            add(tabId)
            add(anchor.index.toString())
            add(anchor.id.orEmpty())
            add(anchor.offset.toString())
        }
    }

    internal fun restoreFromSave(values: List<String>): HomeState {
        if (values.size < 2) return this
        selectedTabIndex = values[0].toIntOrNull()?.coerceAtLeast(0) ?: 0
        selectedTabId = values[1].takeIf { it.isNotBlank() }
        var index = 2
        while (index + 3 < values.size) {
            val tabId = values[index]
            val anchorIndex = values[index + 1].toIntOrNull()?.coerceAtLeast(0) ?: 0
            val occurrenceId = values[index + 2].takeIf { it.isNotBlank() }
            val offset = values[index + 3].toIntOrNull()?.coerceAtLeast(0) ?: 0
            if (tabId.isNotBlank()) {
                val anchor = anchorFor(tabId)
                anchor.index = anchorIndex
                anchor.id = occurrenceId
                anchor.offset = offset
                anchor.restored = false
            }
            index += 4
        }
        return this
    }
}

val LocalHomeState = compositionLocalOf { HomeState() }

val HomeStateSaver = listSaver<HomeState, String>(
    save = { it.encodeForSave() },
    restore = { HomeState().restoreFromSave(it) },
)
