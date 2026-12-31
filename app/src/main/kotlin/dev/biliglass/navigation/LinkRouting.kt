package dev.biliglass.navigation

import android.content.Context
import dev.biliglass.platform.android.SystemBrowser

/**
 * Routes an in-app link through the shared resolver so supported Bilibili web URLs open their
 * native destination instead of being handed to the system browser.
 */
fun openAppLink(
    context: Context,
    navigator: Navigator,
    raw: String,
    unknownPolicy: UnknownLinkPolicy = UnknownLinkPolicy.Web,
): Boolean = when (val resolution = LinkResolver.resolve(raw, unknownPolicy)) {
    is LinkResolution.Open -> {
        when (val destination = resolution.destination) {
            HomeRoot -> navigator.selectRootTab(RootTab.Home)
            LiveRoot -> navigator.selectRootTab(RootTab.Live)
            DynamicsRoot -> navigator.selectRootTab(RootTab.Dynamics)
            MineRoot -> navigator.selectRootTab(RootTab.Mine)
            else -> {
                navigator.navigate(destination)
                true
            }
        }
    }
    is LinkResolution.ControlledWeb -> {
        navigator.navigate(Web(resolution.url))
        true
    }
    is LinkResolution.External -> SystemBrowser.open(context, resolution.url)
    is LinkResolution.Rejected -> false
}
