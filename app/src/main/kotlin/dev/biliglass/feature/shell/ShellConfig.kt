package dev.biliglass.feature.shell

import dev.biliglass.data.feed.RecommendSource
import dev.biliglass.navigation.RootTab

/** Stable home channel IDs. The shell keeps ordering/visibility separately from rendering. */
object HomeChannelIds {
    const val Recommend = "recommend"
    const val Hot = "hot"
    const val LegacyLive = "live"
    const val Category = "category"
    const val Bangumi = "bangumi"
    const val Cinema = "cinema"

    val all: List<String> = listOf(Recommend, Hot, Category, Bangumi, Cinema)
}

/**
 * User editable navigation layout. All inputs are normalized so corrupted or legacy preference
 * values can never hide every tab or duplicate a destination.
 */
data class ShellTabConfig(
    val rootOrder: List<String> = RootTab.entries.map { it.id },
    val hiddenRoots: Set<String> = emptySet(),
    val defaultRootId: String = RootTab.Home.id,
    val homeOrder: List<String> = HomeChannelIds.all,
    val hiddenHome: Set<String> = emptySet(),
    val defaultHomeId: String = HomeChannelIds.Recommend,
    val recommendSource: RecommendSource = RecommendSource.Web,
    val compactBottomBar: Boolean = false,
) {
    fun visibleRootIds(): List<String> {
        val known = RootTab.entries.map { it.id }.toSet()
        val ordered = rootOrder.filter { it in known }.distinct()
        val remainder = RootTab.entries.map { it.id }.filterNot { it in ordered }
        val visible = (ordered + remainder).filterNot { it in hiddenRoots }
        return visible.ifEmpty { listOf(RootTab.Home.id) }
    }

    fun visibleRootTabs(): List<RootTab> {
        val byId = RootTab.entries.associateBy { it.id }
        return visibleRootIds().mapNotNull { byId[it] }
    }

    fun resolvedDefaultRootId(): String {
        val visible = visibleRootIds()
        return defaultRootId.takeIf { it in visible } ?: visible.first()
    }

    fun visibleHomeIds(): List<String> {
        val known = HomeChannelIds.all.toSet()
        val ordered = homeOrder.filter { it in known }.distinct()
        val remainder = HomeChannelIds.all.filterNot { it in ordered }
        val visible = (ordered + remainder).filterNot { it in hiddenHome }
        return visible.ifEmpty { listOf(HomeChannelIds.Recommend) }
    }

    fun resolvedDefaultHomeId(): String {
        val visible = visibleHomeIds()
        return defaultHomeId.takeIf { it in visible } ?: visible.first()
    }
}

/**
 * Moves legacy home-channel live preferences to the live root tab. Running this twice is a no-op
 * once live is no longer referenced by home settings.
 */
fun ShellTabConfig.migratedLegacy(): ShellTabConfig {
    val legacy = HomeChannelIds.LegacyLive in homeOrder ||
        HomeChannelIds.LegacyLive in hiddenHome ||
        defaultHomeId == HomeChannelIds.LegacyLive
    if (!legacy) return this

    val knownRoots = RootTab.entries.map { it.id }
    val orderedRoots = rootOrder.filter { it in knownRoots }.distinct().toMutableList()
    knownRoots.forEach { id ->
        if (id !in orderedRoots) orderedRoots.add(id)
    }
    orderedRoots.remove(RootTab.Live.id)
    val homeIndex = orderedRoots.indexOf(RootTab.Home.id)
    if (homeIndex >= 0) {
        orderedRoots.add(homeIndex + 1, RootTab.Live.id)
    } else {
        orderedRoots.add(0, RootTab.Live.id)
    }

    val migrated = copy(
        rootOrder = orderedRoots,
        hiddenRoots = if (HomeChannelIds.LegacyLive in hiddenHome) {
            hiddenRoots + RootTab.Live.id
        } else {
            hiddenRoots
        },
        homeOrder = homeOrder.filterNot { it == HomeChannelIds.LegacyLive },
        hiddenHome = hiddenHome - HomeChannelIds.LegacyLive,
    )
    val liveVisible = RootTab.Live.id in migrated.visibleRootIds()
    val defaultRoot = if (defaultRootId == RootTab.Home.id &&
        defaultHomeId == HomeChannelIds.LegacyLive &&
        liveVisible
    ) {
        RootTab.Live.id
    } else {
        defaultRootId
    }
    return migrated.copy(
        defaultRootId = defaultRoot,
        defaultHomeId = migrated.visibleHomeIds().firstOrNull() ?: HomeChannelIds.Recommend,
    )
}

/** Pure preference mutations used by settings; keeps at least one visible tab in each group. */
object ShellTabConfigOps {
    fun moveRoot(config: ShellTabConfig, id: String, delta: Int): ShellTabConfig {
        val order = config.rootOrder.filter { it in RootTab.entries.map(RootTab::id) }.toMutableList()
        move(order, id, delta)
        return config.copy(rootOrder = order)
    }

    fun moveHome(config: ShellTabConfig, id: String, delta: Int): ShellTabConfig {
        val order = config.homeOrder.filter { it in HomeChannelIds.all }.toMutableList()
        move(order, id, delta)
        return config.copy(homeOrder = order)
    }

    fun setRootHidden(config: ShellTabConfig, id: String, hidden: Boolean): ShellTabConfig {
        val hiddenSet = if (hidden) config.hiddenRoots + id else config.hiddenRoots - id
        val next = config.copy(hiddenRoots = hiddenSet)
        if (hidden && actualVisibleRootIds(next).isEmpty()) {
            return config.copy(hiddenRoots = hiddenSet - RootTab.Home.id)
        }
        return next
    }

    fun setHomeHidden(config: ShellTabConfig, id: String, hidden: Boolean): ShellTabConfig {
        val hiddenSet = if (hidden) config.hiddenHome + id else config.hiddenHome - id
        val next = config.copy(hiddenHome = hiddenSet)
        if (hidden && actualVisibleHomeIds(next).isEmpty()) {
            return config.copy(hiddenHome = hiddenSet - HomeChannelIds.Recommend)
        }
        return next
    }

    fun setRecommendSource(config: ShellTabConfig, source: RecommendSource): ShellTabConfig =
        config.copy(recommendSource = source)

    private fun move(order: MutableList<String>, id: String, delta: Int) {
        val from = order.indexOf(id)
        if (from < 0) return
        val to = (from + delta).coerceIn(0, order.lastIndex)
        if (from == to) return
        order.removeAt(from)
        order.add(to, id)
    }

    private fun actualVisibleRootIds(config: ShellTabConfig): List<String> = config.visibleRootIdsForOps()

    private fun actualVisibleHomeIds(config: ShellTabConfig): List<String> = config.visibleHomeIdsForOps()
}

private fun ShellTabConfig.visibleRootIdsForOps(): List<String> {
    val known = RootTab.entries.map { it.id }.toSet()
    val ordered = rootOrder.filter { it in known }.distinct()
    val remainder = RootTab.entries.map { it.id }.filterNot { it in ordered }
    return (ordered + remainder).filterNot { it in hiddenRoots }
}

private fun ShellTabConfig.visibleHomeIdsForOps(): List<String> {
    val known = HomeChannelIds.all.toSet()
    val ordered = homeOrder.filter { it in known }.distinct()
    val remainder = HomeChannelIds.all.filterNot { it in ordered }
    return (ordered + remainder).filterNot { it in hiddenHome }
}
