package dev.biliglass.feature.shell

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.biliglass.data.storage.AppNavigationStyle
import dev.biliglass.designsystem.theme.BiliGlassTheme
import dev.biliglass.designsystem.theme.LocalHapticsEnabled
import dev.biliglass.designsystem.theme.ThemeOptions
import dev.biliglass.feature.feed.FeedAnchorConfig
import dev.biliglass.navigation.UnknownLinkPolicy

@Composable
fun BiliGlassRoot(
    options: ThemeOptions = ThemeOptions(),
    initialLink: String? = null,
    onLinkConsumed: () -> Unit = {},
    initialRootTabId: String? = null,
    initialHomeTabId: String? = null,
    initialFeedAnchor: FeedAnchorConfig? = null,
    navigationStyle: AppNavigationStyle = AppNavigationStyle.Auto,
    tabConfig: ShellTabConfig = ShellTabConfig(),
    linkUnknownPolicy: UnknownLinkPolicy = UnknownLinkPolicy.Web,
    hapticsEnabled: Boolean = true,
    onNavigationPreferenceChanged: ((rootTabId: String, homeTabId: String) -> Unit)? = null,
    onFeedAnchorChanged: ((index: Int, id: String?, offset: Int) -> Unit)? = null,
) {
    val view = LocalView.current
    SideEffect {
        val activity = view.context.findActivity() ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(activity.window, view)
        controller.isAppearanceLightStatusBars = !options.dark
        controller.isAppearanceLightNavigationBars = !options.dark
    }
    CompositionLocalProvider(LocalHapticsEnabled provides hapticsEnabled) {
        BiliGlassTheme(options) {
            MainShell(
                initialLink = initialLink,
                onLinkConsumed = onLinkConsumed,
                initialRootTabId = initialRootTabId,
                initialHomeTabId = initialHomeTabId,
                initialFeedAnchor = initialFeedAnchor,
                navigationStyle = navigationStyle,
                tabConfig = tabConfig,
                linkUnknownPolicy = linkUnknownPolicy,
                onNavigationPreferenceChanged = onNavigationPreferenceChanged,
                onFeedAnchorChanged = onFeedAnchorChanged,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
