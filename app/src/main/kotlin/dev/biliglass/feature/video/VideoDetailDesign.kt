package dev.biliglass.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.components.GlassAvatar
import dev.biliglass.media.AppImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.remember
import androidx.compose.foundation.layout.fillMaxSize

internal val DetailEmphasis: Color
    @Composable
    get() = ExtendedTheme.colors.emphasis

internal val DetailNightGradient = Brush.verticalGradient(
    colors = listOf(
        Color(0xFF050505),
        Color(0xFF111111),
        Color(0xFF070707),
    ),
)
internal val DetailTabGradient = Brush.verticalGradient(
    colors = listOf(
        Color(0xFF050505),
        Color(0xFF0B0B0B),
        Color(0xFF0B0B0B),
    ),
)
internal val DetailWhiteMuted = Color.White.copy(alpha = 0.68f)
internal val DetailWhiteHairline = Color.White.copy(alpha = 0.10f)

internal enum class DetailGlyph {
    Back,
    Play,
    Pause,
    Comment,
    Danmaku,
    Send,
    More,
    Like,
    Dislike,
    Coin,
    Favorite,
    Download,
    Clock,
    Share,
    Eye,
    ChevronDown,
    ChevronUp,
    Spark,
    List,
    Close,
    Check,
    Expand,
    Collapse,
}

@Composable
internal fun DetailLineIcon(
    glyph: DetailGlyph,
    contentDescription: String?,
    tint: Color,
    modifier: Modifier = Modifier.size(20.dp),
) {
    val icon = when (glyph) {
        DetailGlyph.Back -> BiliIcons.ArrowBack
        DetailGlyph.Play -> BiliIcons.PlayArrow
        DetailGlyph.Pause -> BiliIcons.Pause
        DetailGlyph.Comment -> BiliIcons.Comment
        DetailGlyph.Danmaku -> BiliIcons.Danmaku
        DetailGlyph.Send -> BiliIcons.Send
        DetailGlyph.More -> BiliIcons.More
        DetailGlyph.Like -> BiliIcons.ThumbUp
        DetailGlyph.Dislike -> BiliIcons.ThumbDown
        DetailGlyph.Coin -> BiliIcons.Coin
        DetailGlyph.Favorite -> BiliIcons.Star
        DetailGlyph.Download -> BiliIcons.Download
        DetailGlyph.Clock -> BiliIcons.History
        DetailGlyph.Share -> BiliIcons.Share
        DetailGlyph.Eye -> BiliIcons.Eye
        DetailGlyph.ChevronDown -> BiliIcons.ChevronDown
        DetailGlyph.ChevronUp -> BiliIcons.ChevronUp
        DetailGlyph.Spark -> BiliIcons.Spark
        DetailGlyph.List -> BiliIcons.List
        DetailGlyph.Close -> BiliIcons.Close
        DetailGlyph.Check -> BiliIcons.Check
        DetailGlyph.Expand -> BiliIcons.Fullscreen
        DetailGlyph.Collapse -> BiliIcons.Collapse
    }
    Icon(icon, contentDescription, modifier, tint = tint)
}

@Composable
internal fun DetailIconButton(
    glyph: DetailGlyph,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.size(DETAIL_MIN_TOUCH_DP.dp),
    enabled: Boolean = true,
    tint: Color = Color.White,
    selected: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.38f)
            .clip(Corners.full)
            .background(
                if (selected) colors.emphasis.copy(alpha = 0.12f) else Color.Transparent,
                Corners.full,
            )
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            )
            .semantics {
                this.contentDescription = contentDescription
                if (selected) stateDescription = "已选中"
            },
        contentAlignment = Alignment.Center,
    ) {
        DetailLineIcon(
            glyph = glyph,
            contentDescription = null,
            tint = if (selected) colors.emphasis else tint,
        )
    }
}

@Composable
internal fun DetailTextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier.heightIn(min = DETAIL_MIN_TOUCH_DP.dp),
    enabled: Boolean = true,
    accent: Color = DetailEmphasis,
    tint: Color = ExtendedTheme.colors.text,
) {
    Box(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.38f)
            .clip(Corners.sm)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.caption.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium),
            color = if (enabled) tint else accent.copy(alpha = 0.5f),
            maxLines = 1,
        )
    }
}

@Composable
internal fun DetailPanel(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    shape: RoundedCornerShape = RoundedCornerShape(18.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.card, shape)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
internal fun DetailSectionHeader(
    title: String,
    eyebrow: String? = null,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            if (!eyebrow.isNullOrBlank()) {
                Text(
                    text = eyebrow,
                    style = TextStyles.micro,
                    color = colors.textSecondary,
                )
            }
            Text(
                text = title,
                style = TextStyles.name,
                color = colors.text,
                maxLines = 1,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
        if (trailing != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                trailing()
            }
        }
    }
}

@Composable
internal fun DetailNotice(
    text: String,
    modifier: Modifier = Modifier,
    tint: Color = ExtendedTheme.colors.textSecondary,
    onClick: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .then(
                if (onClick != null) {
                    Modifier.clickable(role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = TextStyles.caption,
            color = tint,
            modifier = Modifier.weight(1f),
        )
        if (onClick != null) {
            DetailLineIcon(
                glyph = DetailGlyph.Close,
                contentDescription = "关闭提示",
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun DetailUnderlineTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = ExtendedTheme.colors.text,
    selectedTint: Color = DetailEmphasis,
    unselectedTint: Color = ExtendedTheme.colors.textSecondary,
) {
    Box(
        modifier = modifier
            .height(DETAIL_MIN_TOUCH_DP.dp)
            .clip(Corners.xs)
            .clickable(
                role = Role.Tab,
                onClickLabel = text,
                onClick = onClick,
            )
            .semantics { stateDescription = if (selected) "已选中" else "未选中" }
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = if (selected) {
                TextStyles.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
            } else {
                TextStyles.label
            },
            color = if (selected) selectedTint else unselectedTint,
            maxLines = 1,
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .size(width = 24.dp, height = 2.5.dp)
                    .clip(Corners.full)
                    .background(tint),
            )
        }
    }
}

@Composable
internal fun DetailHairline(modifier: Modifier = Modifier, tint: Color = ExtendedTheme.colors.divider) {
    Box(modifier.fillMaxWidth().height(0.5.dp).background(tint))
}

@Composable
internal fun DetailRootBottomInset() {
    Spacer(Modifier.windowInsetsPadding(WindowInsets.navigationBars))
}

@Composable
internal fun DetailNetworkAvatar(
    face: String?,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    if (face.isNullOrBlank()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            GlassAvatar(initials = name.ifBlank { "?" }, size = size)
        }
        return
    }
    val context = LocalContext.current
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.chip),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.ifBlank { "?" }.take(1),
            style = TextStyles.caption,
            color = colors.textSecondary,
        )
        AsyncImage(
            model = ImageRequest.Builder(context).data(face).crossfade(false).build(),
            imageLoader = imageLoader,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(CircleShape),
        )
    }
}

