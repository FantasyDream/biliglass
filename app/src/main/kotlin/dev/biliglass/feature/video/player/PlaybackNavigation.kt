package dev.biliglass.feature.video.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage

@Composable
internal fun PlaybackNavigation(
    fullscreen: Boolean,
    sections: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    close: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ProvidePlayerPanelDarkTheme(fullscreen) {
            val colors = playerPanelPalette()
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val side = maxWidth >= 600.dp && maxWidth > maxHeight
                Box(Modifier.matchParentSize().clickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = close,
                ))
                val panel = if (side) Modifier.align(Alignment.CenterEnd).width(380.dp).fillMaxHeight()
                    else Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = maxHeight * .69f)
                Column(panel.clip(if (side) RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp)
                    else RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(colors.surfaceBrush).navigationBarsPadding().padding(bottom = 10.dp)) {
                    if (!side) Spacer(Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)
                        .size(34.dp, 4.dp).background(colors.secondary.copy(.28f), RoundedCornerShape(2.dp)))
                    PlayerSettingsHeader(title = "播放导航", onClose = close)
                    if (sections.size > 1) {
                        Row(Modifier.padding(horizontal = 16.dp).fillMaxWidth()
                            .background(colors.surface, RoundedCornerShape(12.dp)).padding(3.dp)) {
                            sections.forEach { tab ->
                                val active = tab == selected
                                Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(10.dp))
                                    .background(if (active) colors.selectedSurface else Color.Transparent)
                                    .clickable(role = Role.Tab) { onSelect(tab) }, contentAlignment = Alignment.Center) {
                                    Text(tab, color = if (active) colors.accent else colors.secondary,
                                        fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                    Column(Modifier.fillMaxWidth().weight(1f, fill = false).padding(horizontal = 14.dp), content = content)
                }
            }
        }
    }
}

@Composable
internal fun ChapterRow(mark: TimelineMark, image: String?, active: Boolean, onClick: () -> Unit) {
    val colors = playerPanelPalette()
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (active) colors.selectedSurface else Color.Transparent)
        .clickable(role = Role.Button, onClick = onClick).padding(9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!image.isNullOrBlank()) AsyncImage(
            model = image, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = Modifier.width(86.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(7.dp)).background(colors.surface),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(mark.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 14.sp,
                fontWeight = FontWeight.Medium, color = if (active) colors.accent else colors.ink)
            Text(formatTime(mark.position), fontSize = 12.sp, color = colors.secondary)
        }
        if (active) Text("当前", color = colors.accent, fontSize = 12.sp)
    }
}
