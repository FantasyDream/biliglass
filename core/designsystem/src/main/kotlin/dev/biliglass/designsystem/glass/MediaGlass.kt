package dev.biliglass.designsystem.glass

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.ExtendedColors
import dev.biliglass.designsystem.theme.LocalExtendedColors
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.chrisbanes.haze.HazeState

/** Glass on black takes its tone from the page and would be black itself: lift it to a grey. */
private val MediaChromeTone = Color(0xFF3A3B40)

fun mediaChromeColors(colors: ExtendedColors): ExtendedColors = colors.copy(
    theme = "media_dark",
    isNightMode = true,
    background = MediaChromeTone,
    text = Color.White,
    textSecondary = Color.White.copy(alpha = 0.72f),
    topBarContent = Color.White,
    topBarContentSecondary = Color.White.copy(alpha = 0.72f),
)

/**
 * Glass in [content] samples what [state] captures, a viewer's picture or video: [mediaGlass],
 * clear and dimmed, in the dark appearance whatever the app's.
 */
@Composable
fun ProvideMediaGlass(state: HazeState, content: @Composable () -> Unit) {
    val colors = LocalExtendedColors.current
    val chrome = remember(colors) { mediaChromeColors(colors) }
    val source = remember(state) { GlassSource(state) }
    CompositionLocalProvider(LocalExtendedColors provides chrome, LocalGlassSource provides source) {
        ProvideGlassAppearance(content)
    }
}

@Composable
fun MediaGlassActions(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.mediaGlass(SmoothCornerShape.Capsule, pressable = true),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White, LocalPressedByGlass provides true) { content() }
    }
}

@Composable
fun MediaGlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    enabled: Boolean = true,
    onClickLabel: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .size(size)
            .mediaGlass(CircleShape, pressable = enabled)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClickLabel = onClickLabel,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

@Composable
fun MediaGlassIconButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
) {
    MediaGlassButton(onClick = onClick, modifier = modifier, size = size) {
        Icon(imageVector = icon, contentDescription = description, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

@Composable
fun MediaGlassPill(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .mediaGlass(SmoothCornerShape.Capsule, pressable = onClick != null)
            .then(
                if (onClick == null) Modifier
                else Modifier.clickable(
                    interactionSource = interaction,
                    indication = null,
                    onClickLabel = onClickLabel,
                    role = Role.Button,
                    onClick = onClick,
                ),
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White, content = { content() })
    }
}
