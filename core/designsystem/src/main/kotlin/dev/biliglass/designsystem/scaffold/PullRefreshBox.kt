package dev.biliglass.designsystem.scaffold

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.ExtendedTheme

/**
 * True while the enclosing horizontal pager owns a drag or settle animation. Pull-to-refresh in
 * nested pages reads this so a horizontal channel swipe cannot arm a vertical refresh.
 */
val LocalPagerGestureInProgress = compositionLocalOf { false }

internal fun pullRefreshEnabled(enabled: Boolean, pagerScrolling: Boolean): Boolean =
    enabled && !pagerScrolling

/** Prevents re-entrant release callbacks while a refresh action is being dispatched. */
internal class RefreshRequestGate {
    private var dispatching = false

    fun start(enabled: Boolean, refreshing: Boolean): Boolean {
        if (!enabled || refreshing || dispatching) return false
        dispatching = true
        return true
    }

    fun finish() {
        dispatching = false
    }
}

/**
 * Shared pull-to-refresh container. The indicator docks below [indicatorTop], and pulls are
 * suppressed while an enclosing pager is moving so horizontal and vertical gestures stay separate.
 */
@OptIn(ExperimentalMaterialApi::class)
@Composable
fun PullRefreshBox(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    indicatorTop: Dp = 0.dp,
    indicatorBackground: Color = ExtendedTheme.colors.card,
    indicatorContent: Color = ExtendedTheme.colors.accent,
    content: @Composable BoxScope.() -> Unit,
) {
    val pagerScrolling = LocalPagerGestureInProgress.current
    val refreshEnabled = pullRefreshEnabled(enabled, pagerScrolling)
    val currentEnabled by rememberUpdatedState(refreshEnabled)
    val currentRefreshing by rememberUpdatedState(refreshing)
    val currentOnRefresh by rememberUpdatedState(onRefresh)
    val gate = remember { RefreshRequestGate() }
    val refreshState = rememberPullRefreshState(
        refreshing = refreshing,
        onRefresh = {
            if (gate.start(currentEnabled, currentRefreshing)) {
                try {
                    currentOnRefresh()
                } finally {
                    gate.finish()
                }
            }
        },
    )
    Box(
        modifier = modifier
            .fillMaxSize()
            .pullRefresh(state = refreshState, enabled = refreshEnabled),
    ) {
        content()
        PullRefreshIndicator(
            refreshing = refreshing,
            state = refreshState,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = indicatorTop),
            backgroundColor = indicatorBackground,
            contentColor = indicatorContent,
        )
    }
}
