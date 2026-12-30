package dev.biliglass.navigation

import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellNavigatorTest {
    private fun navigator(): ShellNavigator {
        val stacks = mapOf(
            RootTab.Home.id to NavBackStack<NavKey>().apply { add(NavPage(HomeRoot, "home-root")) },
            RootTab.Live.id to NavBackStack<NavKey>().apply { add(NavPage(LiveRoot, "live-root")) },
            RootTab.Dynamics.id to NavBackStack<NavKey>().apply { add(NavPage(DynamicsRoot, "dyn-root")) },
            RootTab.Mine.id to NavBackStack<NavKey>().apply { add(NavPage(MineRoot, "mine-root")) },
        )
        return ShellNavigator(stacks, RootTab.entries.toList())
    }

    @Test
    fun rootStacksStayIndependent() {
        val nav = navigator()
        nav.navigate(VideoDetail(bvid = "BV1"))
        assertEquals(2, nav.stackOf(RootTab.Home).size)
        assertEquals(1, nav.stackOf(RootTab.Live).size)
        assertEquals(1, nav.stackOf(RootTab.Dynamics).size)
        assertEquals(1, nav.stackOf(RootTab.Mine).size)

        nav.selectTab(RootTab.Dynamics.id)
        assertEquals(1, nav.activeStack.size)
        nav.navigate(Search("x"))
        assertEquals(2, nav.stackOf(RootTab.Dynamics).size)

        nav.selectTab(RootTab.Home.id)
        assertEquals(VideoDetail(bvid = "BV1"), nav.activeStack.last().destination)
        assertTrue(nav.navigateUp())
        assertEquals(1, nav.activeStack.size)
        assertFalse(nav.navigateUp())
    }

    @Test
    fun duplicateDestinationIsNotPushedAgain() {
        val nav = navigator()
        nav.navigate(Search("same"))
        nav.navigate(Search("same"))
        assertEquals(2, nav.activeStack.size)
    }

    @Test
    fun hiddenActiveTabFallsBackToVisibleDefault() {
        val nav = navigator()
        nav.selectTab(RootTab.Mine.id)
        nav.updateTabs(listOf(RootTab.Home, RootTab.Dynamics), RootTab.Dynamics.id)
        assertEquals(RootTab.Dynamics.id, nav.activeTabId)
        nav.updateTabs(listOf(RootTab.Home, RootTab.Mine), "unknown")
        assertEquals(RootTab.Home.id, nav.activeTabId)
    }

    @Test
    fun reselectOnlyReportsRootStack() {
        val nav = navigator()
        assertTrue(nav.reselectTab(RootTab.Home.id))
        nav.navigate(Search("x"))
        assertFalse(nav.reselectTab(RootTab.Home.id))
        assertEquals(2, nav.activeStack.size)
        assertFalse(nav.reselectTab(RootTab.Dynamics.id))
        assertEquals(RootTab.Dynamics.id, nav.activeTabId)
    }

    @Test
    fun popToRootDropsEveryPushedPageForCurrentTabOnly() {
        val nav = navigator()
        nav.navigate(Search("x"))
        nav.navigate(VideoDetail(bvid = "BV1"))
        assertEquals(3, nav.activeStack.size)
        nav.selectTab(RootTab.Dynamics.id)
        nav.navigate(Search("dyn"))

        nav.selectTab(RootTab.Home.id)
        assertTrue(nav.popToRoot())
        assertEquals(1, nav.activeStack.size)
        assertEquals(HomeRoot, nav.activeStack.single().destination)
        assertEquals(2, nav.stackOf(RootTab.Dynamics).size)
        assertFalse(nav.popToRoot())
    }

    @Test
    fun liveRootStackHostsDedicatedLiveSearch() {
        val nav = navigator()
        nav.selectTab(RootTab.Live.id)
        nav.navigate(LiveSearch("music"))
        assertEquals(2, nav.stackOf(RootTab.Live).size)
        assertEquals(LiveSearch("music"), nav.activeStack.last().destination)
        assertEquals(1, nav.stackOf(RootTab.Home).size)
        assertEquals(2, nav.activeStack.size)
        assertTrue(nav.navigateUp())
        assertEquals(LiveRoot, nav.activeStack.single().destination)
    }

    @Test
    fun searchRoutingSplitsLiveRootFromOtherRoots() {
        assertEquals(LiveSearch(), searchDestinationFor(RootTab.Live.id))
        assertEquals(LiveSearch("主播"), searchDestinationFor(RootTab.Live.id, "主播"))
        assertEquals(Search(), searchDestinationFor(RootTab.Home.id))
        assertEquals(Search("keyword"), searchDestinationFor(RootTab.Home.id, "keyword"))
        assertEquals(Search("keyword"), searchDestinationFor(RootTab.Dynamics.id, "keyword"))
        assertEquals(Search("keyword"), searchDestinationFor(RootTab.Mine.id, "keyword"))
    }

    @Test
    fun replaceTopSwapsCurrentDetailWithoutGrowingStack() {
        val nav = navigator()
        nav.navigate(VideoDetail(bvid = "BV1first", playlistMode = true))
        assertEquals(2, nav.activeStack.size)
        val firstPageId = (nav.activeStack.last() as NavPage).id

        nav.replaceTop(VideoDetail(bvid = "BV1second", playlistMode = true))
        assertEquals(2, nav.activeStack.size)
        assertEquals(VideoDetail(bvid = "BV1second", playlistMode = true), nav.activeStack.last().destination)
        assertTrue((nav.activeStack.last() as NavPage).id != firstPageId)

        // Replacing with the same destination is a no-op.
        val secondPageId = (nav.activeStack.last() as NavPage).id
        nav.replaceTop(VideoDetail(bvid = "BV1second", playlistMode = true))
        assertEquals(secondPageId, (nav.activeStack.last() as NavPage).id)

        // Root stack with a single entry pushes instead of replacing root.
        nav.popToRoot()
        assertEquals(1, nav.activeStack.size)
        nav.replaceTop(VideoDetail(bvid = "BV1third", playlistMode = true))
        assertEquals(2, nav.activeStack.size)
        assertEquals(HomeRoot, nav.activeStack.first().destination)
        assertEquals(VideoDetail(bvid = "BV1third", playlistMode = true), nav.activeStack.last().destination)
    }
}
