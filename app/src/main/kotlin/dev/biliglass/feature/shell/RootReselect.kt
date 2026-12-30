package dev.biliglass.feature.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import dev.biliglass.designsystem.scaffold.PageScrollState
import dev.biliglass.navigation.RootTab
import androidx.compose.runtime.mutableStateOf

/** A one-shot root-tab reselect event, addressed to the tab that received the tap. */
data class RootReselectEvent(val rootId: String, val token: Int = 0)

val LocalRootReselect = compositionLocalOf { mutableStateOf(RootReselectEvent("home")) }

/** Ignore the last event when a page is restored after search or a tab change. */
@Composable
internal fun OnRootReselect(tab: RootTab, page: PageScrollState, atTop: () -> Unit = {}) {
    val event by LocalRootReselect.current
    val initialToken = remember(tab) { event.token }
    val latestAtTop by rememberUpdatedState(atTop)
    LaunchedEffect(event) {
        if (event.token == initialToken || event.rootId != tab.id) return@LaunchedEffect
        if ((page.scrolled ?: 0) > 0) page.scrollToTop() else latestAtTop()
    }
}
