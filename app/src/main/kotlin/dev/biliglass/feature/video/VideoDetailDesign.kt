package dev.biliglass.feature.video

import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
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
    strokeWidth: Dp = 1.75.dp,
) {
    val semanticsModifier = if (contentDescription == null) {
        Modifier
    } else {
        Modifier.semantics { this.contentDescription = contentDescription }
    }
    val sharedIcon = when (glyph) {
        DetailGlyph.Back -> BiliIcons.ArrowBack
        DetailGlyph.Play -> BiliIcons.PlayArrow
        DetailGlyph.Pause -> BiliIcons.Pause
        DetailGlyph.Comment -> BiliIcons.Comment
        DetailGlyph.Danmaku -> BiliIcons.Danmaku
        DetailGlyph.Share -> BiliIcons.Share
        DetailGlyph.Favorite -> BiliIcons.Bookmark
        DetailGlyph.Clock -> BiliIcons.History
        DetailGlyph.ChevronDown -> BiliIcons.ChevronDown
        DetailGlyph.ChevronUp -> BiliIcons.ChevronUp
        DetailGlyph.List -> BiliIcons.Sort
        DetailGlyph.Close -> BiliIcons.Close
        DetailGlyph.Check -> BiliIcons.Check
        DetailGlyph.Expand -> BiliIcons.Fullscreen
        else -> null
    }
    if (sharedIcon != null) {
        Icon(sharedIcon, null, modifier.then(semanticsModifier), tint = tint)
        return
    }
    Canvas(modifier = modifier.then(semanticsModifier)) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(
            width = strokeWidth.toPx(),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        fun p(x: Float, y: Float) = Offset(x * w, y * h)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, p(x1, y1), p(x2, y2), stroke.width, StrokeCap.Round)
        }
        fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false) {
            drawCircle(
                color = tint,
                radius = r * size.minDimension,
                center = p(cx, cy),
                style = if (filled) androidx.compose.ui.graphics.drawscope.Fill else stroke,
            )
        }
        fun polyline(vararg points: Pair<Float, Float>, close: Boolean = false) {
            val path = Path().apply {
                points.forEachIndexed { index, point ->
                    if (index == 0) moveTo(point.first * w, point.second * h)
                    else lineTo(point.first * w, point.second * h)
                }
                if (close) close()
            }
            drawPath(path, tint, style = stroke)
        }

        when (glyph) {
            DetailGlyph.Back -> polyline(0.62f to 0.18f, 0.30f to 0.50f, 0.62f to 0.82f)
            DetailGlyph.Play -> {
                val path = Path().apply {
                    moveTo(0.34f * w, 0.23f * h)
                    lineTo(0.76f * w, 0.50f * h)
                    lineTo(0.34f * w, 0.77f * h)
                    close()
                }
                drawPath(path, tint)
            }
            DetailGlyph.Pause -> {
                line(0.38f, 0.25f, 0.38f, 0.75f)
                line(0.62f, 0.25f, 0.62f, 0.75f)
            }
            DetailGlyph.Comment -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(0.16f, 0.19f),
                    size = Size(0.68f * w, 0.52f * h),
                    cornerRadius = CornerRadius(0.16f * size.minDimension),
                    style = stroke,
                )
                polyline(0.34f to 0.71f, 0.29f to 0.86f, 0.48f to 0.71f)
                line(0.34f, 0.42f, 0.66f, 0.42f)
                line(0.34f, 0.55f, 0.56f, 0.55f)
            }
            DetailGlyph.Danmaku -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(0.10f, 0.24f),
                    size = Size(0.80f * w, 0.52f * h),
                    cornerRadius = CornerRadius(0.13f * size.minDimension),
                    style = stroke,
                )
                line(0.27f, 0.43f, 0.73f, 0.43f)
                line(0.27f, 0.57f, 0.59f, 0.57f)
                circle(0.72f, 0.58f, 0.035f, filled = true)
            }
            DetailGlyph.Send -> polyline(0.14f to 0.48f, 0.86f to 0.17f, 0.64f to 0.85f, 0.48f to 0.57f, close = true)
            DetailGlyph.More -> {
                circle(0.24f, 0.50f, 0.055f, filled = true)
                circle(0.50f, 0.50f, 0.055f, filled = true)
                circle(0.76f, 0.50f, 0.055f, filled = true)
            }
            DetailGlyph.Like, DetailGlyph.Dislike -> {
                fun y(value: Float) = if (glyph == DetailGlyph.Like) value else 1f - value
                polyline(.13f to y(.42f), .29f to y(.42f), .46f to y(.24f),
                    .50f to y(.12f), .58f to y(.12f), .62f to y(.20f), .58f to y(.38f),
                    .81f to y(.38f), .87f to y(.45f), .79f to y(.78f), .72f to y(.84f),
                    .13f to y(.84f), close = true)
                line(.29f, y(.42f), .29f, y(.84f))
            }
            DetailGlyph.Coin -> {
                circle(0.50f, 0.50f, 0.32f)
                line(0.39f, 0.38f, 0.61f, 0.38f)
                line(0.50f, 0.38f, 0.50f, 0.64f)
                line(0.39f, 0.55f, 0.61f, 0.55f)
                line(0.56f, 0.60f, 0.61f, 0.65f)
            }
            DetailGlyph.Favorite -> polyline(.23f to .15f, .77f to .15f,
                .77f to .85f, .50f to .67f, .23f to .85f, close = true)
            DetailGlyph.Download -> {
                line(0.50f, 0.16f, 0.50f, 0.64f)
                polyline(0.32f to 0.47f, 0.50f to 0.65f, 0.68f to 0.47f)
                polyline(0.20f to 0.68f, 0.20f to 0.82f, 0.80f to 0.82f, 0.80f to 0.68f)
            }
            DetailGlyph.Clock -> {
                circle(0.50f, 0.50f, 0.33f)
                polyline(0.50f to 0.29f, 0.50f to 0.52f, 0.67f to 0.62f)
            }
            DetailGlyph.Share -> {
                val arrow = Path().apply {
                    moveTo(.12f * w, .81f * h)
                    quadraticTo(.14f * w, .38f * h, .54f * w, .32f * h)
                    lineTo(.54f * w, .13f * h)
                    lineTo(.89f * w, .46f * h)
                    lineTo(.54f * w, .76f * h)
                    lineTo(.54f * w, .58f * h)
                    quadraticTo(.30f * w, .58f * h, .12f * w, .81f * h)
                    close()
                }
                drawPath(arrow, tint, style = stroke)
            }
            DetailGlyph.Eye -> {
                polyline(0.12f to 0.50f, 0.30f to 0.33f, 0.50f to 0.27f, 0.70f to 0.33f, 0.88f to 0.50f)
                polyline(0.12f to 0.50f, 0.30f to 0.67f, 0.50f to 0.73f, 0.70f to 0.67f, 0.88f to 0.50f)
                circle(0.50f, 0.50f, 0.10f)
            }
            DetailGlyph.ChevronDown -> polyline(0.22f to 0.37f, 0.50f to 0.65f, 0.78f to 0.37f)
            DetailGlyph.ChevronUp -> polyline(0.22f to 0.63f, 0.50f to 0.35f, 0.78f to 0.63f)
            DetailGlyph.Spark -> {
                line(0.50f, 0.12f, 0.50f, 0.88f)
                line(0.12f, 0.50f, 0.88f, 0.50f)
                line(0.24f, 0.24f, 0.36f, 0.36f)
                line(0.64f, 0.64f, 0.76f, 0.76f)
                line(0.76f, 0.24f, 0.64f, 0.36f)
                line(0.36f, 0.64f, 0.24f, 0.76f)
            }
            DetailGlyph.List -> {
                line(0.20f, 0.29f, 0.24f, 0.29f)
                line(0.35f, 0.29f, 0.82f, 0.29f)
                line(0.20f, 0.50f, 0.24f, 0.50f)
                line(0.35f, 0.50f, 0.82f, 0.50f)
                line(0.20f, 0.71f, 0.24f, 0.71f)
                line(0.35f, 0.71f, 0.82f, 0.71f)
            }
            DetailGlyph.Close -> {
                line(0.26f, 0.26f, 0.74f, 0.74f)
                line(0.74f, 0.26f, 0.26f, 0.74f)
            }
            DetailGlyph.Check -> polyline(0.20f to 0.53f, 0.42f to 0.74f, 0.82f to 0.28f)
            DetailGlyph.Expand -> {
                polyline(0.26f to 0.42f, 0.26f to 0.26f, 0.42f to 0.26f)
                polyline(0.58f to 0.26f, 0.74f to 0.26f, 0.74f to 0.42f)
                polyline(0.74f to 0.58f, 0.74f to 0.74f, 0.58f to 0.74f)
                polyline(0.42f to 0.74f, 0.26f to 0.74f, 0.26f to 0.58f)
            }
            DetailGlyph.Collapse -> {
                polyline(0.26f to 0.42f, 0.42f to 0.42f, 0.42f to 0.26f)
                polyline(0.58f to 0.26f, 0.58f to 0.42f, 0.74f to 0.42f)
                polyline(0.74f to 0.58f, 0.58f to 0.58f, 0.58f to 0.74f)
                polyline(0.42f to 0.74f, 0.42f to 0.58f, 0.26f to 0.58f)
            }
        }
    }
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

