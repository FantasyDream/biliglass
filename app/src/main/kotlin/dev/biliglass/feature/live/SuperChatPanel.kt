package dev.biliglass.feature.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import dev.biliglass.data.live.LiveMedal
import dev.biliglass.data.live.SuperChatMessage
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.TextStyles

@Composable
fun SuperChatPanel(
    queue: List<SuperChatMessage>,
    modifier: Modifier = Modifier,
    onUserClick: ((SuperChatMessage) -> Unit)? = null,
    onBlockUser: ((SuperChatMessage) -> Unit)? = null,
) {
    if (queue.isEmpty()) {
        Box(modifier = modifier.padding(16.dp), contentAlignment = Alignment.Center) {
            Text("暂无进行中的 SuperChat", style = TextStyles.caption, color = Color.Gray)
        }
        return
    }
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
    ) {
        items(queue, key = { it.id }) { item ->
            SuperChatCard(
                item = item,
                modifier = Modifier.fillMaxWidth(),
                onUserClick = onUserClick?.let { callback -> { callback(item) } },
                onBlockUser = onBlockUser?.let { callback -> { callback(item) } },
            )
        }
    }
}

@Composable
fun SuperChatCard(
    item: SuperChatMessage,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onUserClick: (() -> Unit)? = null,
    onBlockUser: (() -> Unit)? = null,
) {
    val background = parseLiveColor(item.backgroundColor, Color(0xFF2A60B2))
    val bottom = parseLiveColor(item.backgroundBottomColor, Color(0xFF2A60B2))
    val priceColor = parseLiveColor(item.backgroundPriceColor, Color.White)
    val fontColor = parseLiveColor(item.messageFontColor, Color.White)
    val nameColor = parseLiveColor(item.nameColor, fontColor)
    var nowSec by remember(item.id, item.endTimeSec) {
        mutableStateOf(System.currentTimeMillis() / 1000L)
    }
    LaunchedEffect(item.id, item.endTimeSec) {
        while (nowSec < item.endTimeSec) {
            delay(500L)
            nowSec = System.currentTimeMillis() / 1000L
        }
    }
    Box(
        modifier = modifier
            .clip(Corners.md)
            .background(background),
    ) {
        if (!item.backgroundImage.isNullOrBlank()) {
            AsyncImage(
                model = item.backgroundImage,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier.size(if (compact) 24.dp else 30.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (!item.faceFrame.isNullOrBlank()) {
                        AsyncImage(
                            model = item.faceFrame,
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(if (item.faceFrame.isNullOrBlank()) (if (compact) 24.dp else 30.dp) else (if (compact) 18.dp else 22.dp))
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!item.face.isNullOrBlank()) {
                            AsyncImage(
                                model = item.face,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(CircleShape),
                            )
                        } else {
                            Text(
                                text = item.uname.take(1),
                                style = TextStyles.caption,
                                color = fontColor,
                            )
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        item.medal?.let { MedalBadge(it) }
                        if (item.medal != null) Spacer(Modifier.width(4.dp))
                        Text(
                            text = item.uname,
                            style = TextStyles.nameCompact,
                            color = nameColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = if (onUserClick != null) Modifier.clickable(onClick = onUserClick) else Modifier,
                        )
                    }
                    Text(
                        text = "¥${item.price}",
                        style = TextStyles.caption.copy(fontWeight = FontWeight.Bold),
                        color = priceColor,
                    )
                }
                if (onBlockUser != null) {
                    Box(
                        modifier = Modifier.size(48.dp).clickable(role = Role.Button, onClick = onBlockUser),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("屏蔽", style = TextStyles.footnote, color = fontColor.copy(alpha = 0.82f))
                    }
                }
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = item.message,
                style = if (compact) TextStyles.caption else TextStyles.replyDense,
                color = fontColor,
                maxLines = if (compact) 3 else 6,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.size(4.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Corners.full)
                    .background(bottom.copy(alpha = 0.78f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "SuperChat · 剩余 ${item.remainingSec(nowSec)}s",
                    style = TextStyles.footnote,
                    color = fontColor.copy(alpha = 0.9f),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun MedalBadge(
    medal: LiveMedal,
    modifier: Modifier = Modifier,
) {
    val background = parseLiveColor(medal.colorStart, Color(0xFF4C7DFF))
    val textColor = parseLiveColor(medal.colorText, Color.White)
    Row(
        modifier = modifier
            .clip(Corners.xs)
            .background(background.copy(alpha = 0.9f))
            .padding(horizontal = 4.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (medal.guardLevel != null && medal.guardLevel > 0) {
            Text("舰", style = TextStyles.micro, color = Color(0xFFFFE082))
        }
        Text(
            text = medal.name.orEmpty(),
            style = TextStyles.micro,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        medal.level?.let {
            Text(" $it", style = TextStyles.micro, color = textColor)
        }
    }
}

internal fun parseLiveColor(raw: String?, fallback: Color): Color {
    val value = raw?.trim()?.takeIf { it.startsWith("#") } ?: return fallback
    return runCatching {
        val hex = value.removePrefix("#")
        when (hex.length) {
            6 -> Color(("FF$hex").toLong(16))
            8 -> Color(hex.toLong(16))
            else -> fallback
        }
    }.getOrDefault(fallback)
}
