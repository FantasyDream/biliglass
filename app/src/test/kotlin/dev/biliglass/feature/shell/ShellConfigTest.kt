package dev.biliglass.feature.shell

import dev.biliglass.data.feed.RecommendSource
import dev.biliglass.navigation.RootTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellConfigTest {
    @Test
    fun corruptedAndLegacyValuesAreDroppedAndDeduplicated() {
        val config = ShellTabConfig(
            rootOrder = listOf("mine", "removed", "mine", "home", "dynamics"),
            hiddenRoots = setOf("unknown"),
            defaultRootId = "removed",
            homeOrder = listOf("cinema", "stale", "cinema", "recommend"),
            hiddenHome = setOf("stale"),
            defaultHomeId = "stale",
        )
        assertEquals(listOf("mine", "home", "dynamics", "live"), config.visibleRootIds())
        assertEquals(RootTab.Mine, config.visibleRootTabs().first())
        assertEquals(RootTab.Mine.id, config.resolvedDefaultRootId())
        assertEquals(
            listOf("cinema", "recommend", "hot", "category", "bangumi"),
            config.visibleHomeIds(),
        )
        assertEquals("cinema", config.resolvedDefaultHomeId())
    }

    @Test
    fun cannotHideEveryTabAndInvalidDefaultFallsBack() {
        var config = ShellTabConfig()
        for (tab in RootTab.entries) {
            config = ShellTabConfigOps.setRootHidden(config, tab.id, true)
        }
        assertFalse(config.visibleRootIds().isEmpty())
        assertEquals(1, config.visibleRootIds().size)
        config = config.copy(defaultRootId = "missing")
        assertEquals(config.visibleRootIds().first(), config.resolvedDefaultRootId())

        var home = ShellTabConfig()
        for (id in HomeChannelIds.all) {
            home = ShellTabConfigOps.setHomeHidden(home, id, true)
        }
        assertEquals(listOf(HomeChannelIds.Recommend), home.visibleHomeIds())
    }

    @Test
    fun movesClampAtEdgesAndHiddenTabsCanReturn() {
        var config = ShellTabConfig()
        config = ShellTabConfigOps.moveRoot(config, "mine", -5)
        assertEquals(listOf("mine", "home", "live", "dynamics"), config.rootOrder)
        config = ShellTabConfigOps.moveHome(config, "recommend", 99)
        assertEquals("recommend", config.homeOrder.last())
        assertEquals("hot", config.homeOrder.first())
        config = ShellTabConfigOps.setHomeHidden(config, HomeChannelIds.Category, true)
        assertTrue(HomeChannelIds.Category !in config.visibleHomeIds())
        config = ShellTabConfigOps.setHomeHidden(config, HomeChannelIds.Category, false)
        assertTrue(HomeChannelIds.Category in config.visibleHomeIds())
    }

    @Test
    fun recommendSourceIsPartOfShellConfig() {
        val config = ShellTabConfigOps.setRecommendSource(ShellTabConfig(), RecommendSource.Desktop)
        assertEquals(RecommendSource.Desktop, config.recommendSource)
        assertEquals(listOf(HomeChannelIds.Recommend, HomeChannelIds.Hot), config.visibleHomeIds().take(2))
    }

    @Test
    fun legacyHomeLiveBecomesLiveRootAfterHome() {
        val legacy = ShellTabConfig(
            rootOrder = listOf("home", "dynamics", "mine"),
            defaultRootId = RootTab.Home.id,
            homeOrder = listOf("recommend", "hot", "live", "category", "bangumi", "cinema"),
            defaultHomeId = HomeChannelIds.Recommend,
        )
        val migrated = legacy.migratedLegacy()
        assertEquals(listOf("home", "live", "dynamics", "mine"), migrated.rootOrder)
        assertEquals(listOf("home", "live", "dynamics", "mine"), migrated.visibleRootIds())
        assertEquals(listOf("recommend", "hot", "category", "bangumi", "cinema"), migrated.visibleHomeIds())
        assertEquals(RootTab.Home.id, migrated.resolvedDefaultRootId())
        assertEquals(HomeChannelIds.Recommend, migrated.defaultHomeId)
        assertTrue("live" !in migrated.homeOrder)
    }

    @Test
    fun legacyHiddenHomeLiveHidesLiveRoot() {
        val legacy = ShellTabConfig(
            homeOrder = listOf("recommend", "hot", "live", "category", "bangumi", "cinema"),
            hiddenHome = setOf("live"),
            defaultHomeId = HomeChannelIds.Recommend,
        )
        val migrated = legacy.migratedLegacy()
        assertTrue(RootTab.Live.id in migrated.hiddenRoots)
        assertFalse("live" in migrated.hiddenHome)
        assertFalse(RootTab.Live.id in migrated.visibleRootIds())
        assertEquals(listOf("recommend", "hot", "category", "bangumi", "cinema"), migrated.visibleHomeIds())
        assertEquals(RootTab.Home.id, migrated.resolvedDefaultRootId())
    }

    @Test
    fun legacyLiveDefaultHomeMovesHomeRootToLiveWhenVisible() {
        val legacy = ShellTabConfig(
            defaultRootId = RootTab.Home.id,
            homeOrder = listOf("recommend", "hot", "live", "category", "bangumi", "cinema"),
            defaultHomeId = "live",
        )
        val migrated = legacy.migratedLegacy()
        assertEquals(RootTab.Live.id, migrated.defaultRootId)
        assertEquals(RootTab.Live.id, migrated.resolvedDefaultRootId())
        assertEquals(HomeChannelIds.Recommend, migrated.defaultHomeId)

        val hiddenLegacy = legacy.copy(hiddenHome = setOf("live"), defaultHomeId = "live")
        val hiddenMigrated = hiddenLegacy.migratedLegacy()
        assertEquals(RootTab.Home.id, hiddenMigrated.defaultRootId)
    }

    @Test
    fun migrationIsIdempotentAndPreservesNewManualSettings() {
        val legacy = ShellTabConfig(
            rootOrder = listOf("home", "dynamics", "mine"),
            homeOrder = listOf("recommend", "hot", "live", "category", "bangumi", "cinema"),
            defaultHomeId = HomeChannelIds.Recommend,
        )
        val once = legacy.migratedLegacy()
        assertEquals(once, once.migratedLegacy())

        val manual = once.copy(
            rootOrder = listOf("mine", "home", "live", "dynamics"),
            hiddenRoots = setOf("dynamics"),
            defaultRootId = "mine",
            homeOrder = listOf("hot", "recommend", "category", "bangumi", "cinema"),
            hiddenHome = setOf("cinema"),
            defaultHomeId = "hot",
        )
        assertEquals(manual, manual.migratedLegacy())
    }

    @Test
    fun migrationPreservesExplicitDefaultRootOtherThanHome() {
        val legacy = ShellTabConfig(
            homeOrder = listOf("recommend", "hot", "live", "category", "bangumi", "cinema"),
            defaultRootId = RootTab.Dynamics.id,
            defaultHomeId = "live",
        )
        val migrated = legacy.migratedLegacy()
        assertEquals(RootTab.Dynamics.id, migrated.defaultRootId)
        assertEquals(RootTab.Dynamics.id, migrated.resolvedDefaultRootId())
        assertEquals(HomeChannelIds.Recommend, migrated.defaultHomeId)
    }
}
