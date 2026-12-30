package dev.biliglass.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey

/** Root tabs keep independent back stacks. */
enum class RootTab(val id: String, val label: String) {
    Home("home", "首页"),
    Live("live", "直播"),
    Dynamics("dynamics", "动态"),
    Mine("mine", "我的"),
}

/** Dedicated live search lives on the live root stack; other roots open global search. */
fun searchDestinationFor(rootTabId: String, keyword: String = ""): Destination =
    if (rootTabId == RootTab.Live.id) LiveSearch(keyword) else Search(keyword)

/** Moves between pages. Callers say where to go; presentation is the shell's concern. */
interface Navigator {
    fun navigate(destination: Destination)
    fun replaceTop(destination: Destination) = navigate(destination)
    fun navigateUp(): Boolean
    fun selectRootTab(tab: RootTab): Boolean = false
}

object NoOpNavigator : Navigator {
    override fun navigate(destination: Destination) = Unit
    override fun navigateUp(): Boolean = false
}

/**
 * Owns each root tab's independent back stack and the active tab. Selecting a hidden tab falls
 * back to the first visible one.
 */
@Stable
class ShellNavigator(
    val stacks: Map<String, NavBackStack<NavKey>>,
    visibleTabs: List<RootTab>,
    initialTab: RootTab = visibleTabs.firstOrNull() ?: RootTab.Home,
) : Navigator {
    var visibleTabs by mutableStateOf(visibleTabs)
        private set

    var activeTabId by mutableStateOf(
        initialTab.takeIf { tab -> visibleTabs.any { it.id == tab.id } }?.id
            ?: visibleTabs.firstOrNull()?.id
            ?: RootTab.Home.id
    )
        private set

    val activeTab: RootTab
        get() = visibleTabs.firstOrNull { it.id == activeTabId } ?: visibleTabs.firstOrNull() ?: RootTab.Home

    val activeStack: NavBackStack<NavKey>
        get() = stacks.getValue(activeTab.id)

    override fun navigate(destination: Destination) {
        val stack = activeStack
        if (stack.lastOrNull()?.destination == destination) return
        stack.add(NavPage(destination))
    }

    override fun replaceTop(destination: Destination) {
        val stack = activeStack
        if (stack.size <= 1) {
            navigate(destination)
            return
        }
        if (stack.lastOrNull()?.destination == destination) return
        stack[stack.lastIndex] = NavPage(destination)
    }

    override fun navigateUp(): Boolean {
        val stack = activeStack
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Drops every pushed destination for the active root tab, preserving its root and stack. */
    fun popToRoot(): Boolean {
        val stack = activeStack
        if (stack.size <= 1) return false
        while (stack.size > 1) stack.removeAt(stack.lastIndex)
        return true
    }

    override fun selectRootTab(tab: RootTab): Boolean {
        if (visibleTabs.none { it.id == tab.id }) return false
        selectTab(tab.id)
        return true
    }

    fun selectTab(id: String) {
        if (visibleTabs.none { it.id == id }) return
        activeTabId = id
    }

    fun updateTabs(tabs: List<RootTab>, defaultTabId: String?) {
        val visible = tabs.ifEmpty { RootTab.entries }
        visibleTabs = visible
        if (visible.none { it.id == activeTabId }) {
            activeTabId = defaultTabId?.takeIf { id -> visible.any { it.id == id } }?.let { id ->
                visible.first { it.id == id }.id
            } ?: visible.first().id
        }
    }

    /** Reselecting the current tab returns its root page to the top. */
    fun reselectTab(id: String): Boolean {
        if (id != activeTabId) {
            selectTab(id)
            return false
        }
        return activeStack.size == 1
    }

    fun stackOf(tab: RootTab): NavBackStack<NavKey> = stacks.getValue(tab.id)
}

val LocalNavigator = compositionLocalOf<Navigator> { NoOpNavigator }

@Composable
fun ProvideNavigator(navigator: Navigator, content: @Composable () -> Unit) {
    androidx.compose.runtime.CompositionLocalProvider(LocalNavigator provides navigator, content = content)
}

/** True only for the current back stack entry, including during transitions. */
internal val LocalNavPageActive = compositionLocalOf { true }
