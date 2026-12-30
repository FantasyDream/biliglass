package dev.biliglass.feature.discovery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.PagedState
import dev.biliglass.data.discovery.DiscoveryRepository
import dev.biliglass.data.dynamics.WbiSigner
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.feed.AnchorRestore

@Composable
internal fun rememberDiscoveryRepository(): DiscoveryRepository {
    val app = LocalContext.current.applicationContext as BiliGlassApp
    return remember(app) {
        DiscoveryRepository(
            api = app.apiClient,
            wbiSigner = WbiSigner(app.httpClients),
            sessionKey = { role ->
                val session = app.sessionRouter.snapshot(role)
                "${session.accountId ?: "anonymous"}:${session.epoch}"
            },
            buvidProvider = { role ->
                val credentials = app.sessionRouter.snapshot(role).credentials
                (credentials?.buvid ?: credentials?.cookies?.get("buvid3"))
                    ?.takeIf { it.isNotBlank() }
            },
        )
    }
}

internal fun resolveDiscoveryAnchor(
    keys: List<String>,
    savedIndex: Int,
    savedId: String?,
    savedOffset: Int,
): AnchorRestore {
    if (keys.isEmpty()) return AnchorRestore(0, 0)
    if (savedId != null) {
        val exact = keys.indexOf(savedId)
        if (exact >= 0) return AnchorRestore(exact, savedOffset.coerceAtLeast(0))
    }
    return AnchorRestore(savedIndex.coerceIn(0, keys.lastIndex), 0)
}

internal fun discoveryMessage(raw: String): String = when (raw.trim().toIntOrNull()) {
    -352, -412 -> "访问暂时受限，请稍后再试"
    null -> raw.ifBlank { "暂时无法加载，请稍后再试" }
    else -> "暂时无法加载，请稍后再试"
}

@Composable
internal fun DiscoveryStateBox(
    message: String,
    top: Dp,
    bottom: Dp,
    action: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = top, bottom = bottom, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(
            text = discoveryMessage(message),
            textAlign = TextAlign.Center,
            style = TextStyles.body,
            color = ExtendedTheme.colors.textSecondary,
        )
        action()
    }
}

@Composable
internal fun <T> DiscoveryFooter(
    state: PagedState<T>,
    onRetryAppend: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = Dimens.MinTouchTarget).padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            state.appending -> CircularProgressIndicator(
                modifier = Modifier.heightIn(max = 28.dp),
                strokeWidth = 2.dp,
                color = ExtendedTheme.colors.accent,
            )
            state.appendError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = discoveryMessage(state.appendError?.message.orEmpty()),
                    style = TextStyles.caption,
                    color = ExtendedTheme.colors.textSecondary,
                )
                GlassButton(text = "重试", onClick = onRetryAppend, prominent = false)
            }
            state.cursorStalled -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "加载受阻，游标未推进",
                    style = TextStyles.caption,
                    color = ExtendedTheme.colors.textSecondary,
                )
                GlassButton(text = "重试", onClick = onRetryAppend, prominent = false)
            }
            state.canRetryAppend -> GlassButton(text = "继续加载", onClick = onRetryAppend, prominent = false)
            !state.hasMore -> Text(
                text = "没有更多了",
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
internal fun DiscoveryRankLabel(
    rank: Int,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val rankColor = when (rank) {
        1 -> androidx.compose.ui.graphics.Color(0xFFE53935)
        2 -> androidx.compose.ui.graphics.Color(0xFFFB8C00)
        3 -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
        else -> colors.textDisabled
    }
    Text(
        text = rank.toString(),
        style = if (rank <= 3) TextStyles.title else TextStyles.name,
        color = rankColor,
        textAlign = TextAlign.Center,
        modifier = modifier.width(28.dp).padding(top = 4.dp),
    )
}

@Composable
internal fun DiscoveryMediaBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier
            .clip(Corners.xs)
            .background(Color.Black.copy(alpha = 0.60f))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = TextStyles.footnote,
            color = colors.mediaContent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
