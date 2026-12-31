package dev.biliglass.feature.search

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.glass.TranslucentSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.LocalReduceMotion
import dev.biliglass.designsystem.theme.Motion

private val DockPadding = 12.dp
internal val SearchDockHeight = 48.dp + DockPadding * 2

/** Keep one editable field mounted while the keyboard moves and while results replace suggestions. */
@Composable
internal fun SearchDock(onClose: () -> Unit, field: @Composable () -> Unit) {
    var opened by rememberSaveable { mutableStateOf(false) }
    val reduce = LocalReduceMotion.current
    val reveal = remember { Animatable(if (opened || reduce) 1f else 0f) }
    LaunchedEffect(reduce) {
        opened = true
        if (reduce) reveal.snapTo(1f) else reveal.animateTo(1f, Motion.morph())
    }
    Row(
        modifier = Modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime).union(WindowInsets.displayCutout))
            .padding(DockPadding),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.weight(1f).graphicsLayer {
                // Reveal the field from the search side without scaling the text or changing its layout.
                val p = reveal.value.coerceIn(0f, 1f)
                translationX = (1f - p) * 32.dp.toPx()
                alpha = p
            },
        ) { field() }
        TranslucentSurface(
            shape = Corners.full,
            modifier = Modifier.graphicsLayer {
                alpha = reveal.value.coerceIn(0f, 1f)
                scaleX = 0.6f + 0.4f * reveal.value
                scaleY = scaleX
            },
        ) {
            GlassTextButton(
                text = "取消",
                modifier = Modifier.semantics { contentDescription = "关闭搜索" },
                onClick = onClose,
            )
        }
    }
}
