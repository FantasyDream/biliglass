package dev.biliglass.feature.library

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.biliglass.data.library.FavFolder
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassCheckbox
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.components.GlassTextField
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.media.AppImageLoader
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryRowCard(
    title: String,
    coverUrl: String?,
    coverFallback: String? = null,
    durationSeconds: Long? = null,
    author: String? = null,
    meta: String? = null,
    progress: Float? = null,
    selected: Boolean = false,
    selectionMode: Boolean = false,
    invalid: Boolean = false,
    badgeText: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .pressScale(interaction)
            .clip(Corners.md)
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        interactionSource = interaction,
                        indication = PressFeedback.overlay(Corners.md),
                        role = Role.Button,
                        onClick = onClick,
                        onLongClick = onLongClick,
                    )
                } else {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = PressFeedback.overlay(Corners.md),
                        role = Role.Button,
                        onClick = onClick,
                    )
                }
            )
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (selectionMode) {
            GlassCheckbox(checked = selected, onCheckedChange = null)
        }
        Box(
            modifier = Modifier
                .width(132.dp)
                .height(78.dp)
                .clip(Corners.sm)
                .background(colors.inset),
        ) {
            val fallbackLabel = coverFallback?.trim()?.takeIf { it.isNotEmpty() }?.take(1)
                ?: title.trim().take(1).ifEmpty { "?" }
            Text(
                text = fallbackLabel,
                style = TextStyles.title,
                color = colors.textSecondary,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center).clearAndSetSemantics {},
            )
            if (!coverUrl.isNullOrBlank()) {
                val context = LocalContext.current
                val imageLoader = remember(context) { AppImageLoader.get(context) }
                AsyncImage(
                    model = coverUrl,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            if (durationSeconds != null && durationSeconds > 0L) {
                Text(
                    text = formatLibraryDuration(durationSeconds),
                    style = TextStyles.footnote,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(Corners.xs)
                        .background(Color.Black.copy(alpha = 0.66f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (invalid) {
                Text(
                    text = "已失效",
                    style = TextStyles.footnote,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp)
                        .clip(Corners.xs)
                        .background(colors.warning)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (badgeText != null) {
                Text(
                    text = badgeText,
                    style = TextStyles.footnote,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .clip(Corners.xs)
                        .background(Color.Black.copy(alpha = 0.66f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (progress != null && progress > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.25f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(progress.coerceIn(0f, 1f))
                            .height(3.dp)
                            .background(colors.accent),
                    )
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title.ifBlank { "未命名内容" },
                style = TextStyles.videoTitle,
                color = if (invalid) colors.textDisabled else colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!author.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = author,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!meta.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = meta,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val trailingSlot = trailing
        if (trailingSlot != null) {
            Box(modifier = Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                trailingSlot()
            }
        }
    }
}

@Composable
fun LibraryLoginRequiredCard(
    message: String,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    dev.biliglass.feature.account.SignInPrompt(
        title = "登录后继续",
        message = message,
        modifier = modifier,
        onLogin = onLogin,
    )
}

@Composable
fun LibraryFolderCover(
    coverUrl: String?,
    modifier: Modifier = Modifier,
    fallbackText: String? = null,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier
            .clip(Corners.sm)
            .background(colors.inset),
    ) {
        val fallbackLabel = fallbackText?.trim()?.take(1).orEmpty()
        if (fallbackLabel.isNotEmpty()) {
            Text(
                text = fallbackLabel,
                style = TextStyles.title,
                color = colors.textSecondary,
                maxLines = 1,
                modifier = Modifier.align(Alignment.Center).clearAndSetSemantics {},
            )
        }
        if (!coverUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val imageLoader = remember(context) { AppImageLoader.get(context) }
            AsyncImage(
                model = coverUrl,
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun LibraryEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = title, style = TextStyles.title, color = colors.text)
            Text(
                text = message,
                textAlign = TextAlign.Center,
                style = TextStyles.bodyCompact,
                color = colors.textSecondary,
            )
            if (actionText != null && onAction != null) {
                GlassButton(text = actionText, prominent = false, onClick = onAction)
            }
        }
    }
}

@Composable
fun LibraryErrorCard(
    message: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    GlassCard(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = message, style = TextStyles.bodyCompact, color = colors.warning, textAlign = TextAlign.Center)
            GlassButton(text = "重试", prominent = false, onClick = onRetry)
        }
    }
}

@Composable
fun LibraryLoadMoreFooter(
    loadingMore: Boolean,
    appendError: String?,
    hasMore: Boolean,
    onLoadMore: () -> Unit,
    onRetryAppend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        when {
            loadingMore -> CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
                color = colors.accent,
            )
            appendError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(text = appendError, style = TextStyles.caption, color = colors.warning)
                GlassButton(text = "重试加载更多", prominent = false, onClick = onRetryAppend)
            }
            hasMore -> GlassButton(text = "加载更多", prominent = false, onClick = onLoadMore)
            else -> Text(
                text = "没有更多了",
                style = TextStyles.caption,
                color = colors.textSecondary,
            )
        }
    }
}

@Composable
fun LibraryLoadMoreEffect(
    listState: LazyListState,
    itemCount: Int,
    hasMore: Boolean,
    loading: Boolean,
    hasError: Boolean,
    onLoadMore: () -> Unit,
) {
    LaunchedEffect(listState, itemCount, hasMore, loading, hasError) {
        if (!hasMore || loading || hasError) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                if (last >= 0 && itemCount > 0 && last >= itemCount - 3) {
                    onLoadMore()
                }
            }
    }
}

@Composable
fun LibraryFolderEditDialog(
    title: String,
    initialName: String = "",
    initialIntro: String = "",
    initialCover: String = "",
    initialPublic: Boolean = true,
    confirmLabel: String = "保存",
    onDismiss: () -> Unit,
    onConfirm: (name: String, intro: String, isPublic: Boolean, cover: String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var name by remember { mutableStateOf(initialName) }
    var intro by remember { mutableStateOf(initialIntro) }
    var cover by remember { mutableStateOf(initialCover) }
    var isPublic by remember { mutableStateOf(initialPublic) }
    val coverValid = cover.isBlank() || cover.trim().startsWith("http://") ||
        cover.trim().startsWith("https://") || cover.trim().startsWith("//")
    GlassDialog(
        title = title,
        onDismiss = onDismiss,
        actions = {
            GlassButton(
                text = "取消",
                onClick = onDismiss,
                prominent = false,
            )
            GlassButton(
                text = confirmLabel,
                enabled = name.trim().isNotEmpty() && coverValid,
                onClick = { onConfirm(name.trim(), intro.trim(), isPublic, cover.trim()) },
            )
        },
    ) {
        Text("收藏夹名称（最多 20 字）", style = TextStyles.caption, color = colors.textSecondary)
        GlassTextField(
            value = name,
            onValueChange = { name = it.take(20) },
            placeholder = "收藏夹名称",
        )
        Text("简介（可选，最多 200 字）", style = TextStyles.caption, color = colors.textSecondary)
        GlassTextField(
            value = intro,
            onValueChange = { intro = it.take(200) },
            placeholder = "简介",
            singleLine = false,
            maxLines = 4,
            minHeight = 72.dp,
        )
        Text("封面地址（可选，http/https 或 // 开头）", style = TextStyles.caption, color = colors.textSecondary)
        GlassTextField(
            value = cover,
            onValueChange = { cover = it.take(500) },
            placeholder = "封面 URL",
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .toggleable(value = isPublic, role = Role.Checkbox) { isPublic = it },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassCheckbox(checked = isPublic, onCheckedChange = null)
            Text(
                text = if (isPublic) "公开收藏夹" else "私密收藏夹",
                style = TextStyles.bodyCompact,
                color = colors.text,
            )
        }
    }
}

@Composable
fun <T> LibraryReorderDialog(
    title: String,
    items: List<T>,
    itemKey: (T) -> Any,
    itemLabel: (T) -> String,
    confirmLabel: String = "保存排序",
    onDismiss: () -> Unit,
    onConfirm: (List<T>) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var order by remember(items) { mutableStateOf(items) }
    GlassDialog(
        title = title,
        onDismiss = onDismiss,
        scrollable = false,
        actions = {
            GlassButton(
                text = "取消",
                onClick = onDismiss,
                prominent = false,
            )
            GlassButton(
                text = confirmLabel,
                onClick = { onConfirm(order) },
            )
        },
    ) {
        LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
            itemsIndexed(order, key = { _, item -> itemKey(item) }) { index, item ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = itemLabel(item),
                        style = TextStyles.bodyCompact,
                        color = colors.text,
                        modifier = Modifier.weight(1f),
                        maxLines = 2,
                    )
                    GlassTextButton(
                        text = "上移",
                        enabled = index > 0,
                        onClick = {
                            val mutable = order.toMutableList()
                            val moved = mutable.removeAt(index)
                            mutable.add(index - 1, moved)
                            order = mutable
                        },
                    )
                    GlassTextButton(
                        text = "下移",
                        enabled = index < order.lastIndex,
                        onClick = {
                            val mutable = order.toMutableList()
                            val moved = mutable.removeAt(index)
                            mutable.add(index + 1, moved)
                            order = mutable
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun LibraryFolderPickerDialog(
    title: String,
    folders: List<FavFolder>,
    excludeId: Long? = null,
    requiredCount: Int = 0,
    onDismiss: () -> Unit,
    onPick: (FavFolder) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val available = folders.filter { it.id != excludeId }
    GlassDialog(
        title = title,
        onDismiss = onDismiss,
        scrollable = false,
        actions = {
            GlassButton(
                text = "取消",
                onClick = onDismiss,
                prominent = false,
            )
        },
    ) {
        if (available.isEmpty()) {
            Text(
                text = "没有其他可用的收藏夹。",
                style = TextStyles.bodyCompact,
                color = colors.textSecondary,
            )
        } else {
            LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                items(available, key = { it.id }) { folder ->
                    val remaining = (folder.capacity - folder.mediaCount).coerceAtLeast(0)
                    val insufficient = requiredCount > remaining
                    val blocked = folder.isFull || insufficient
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !blocked, role = Role.Button) { onPick(folder) }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(
                            text = folder.title + when {
                                insufficient -> "（容量不足）"
                                folder.isFull -> "（已满）"
                                else -> ""
                            },
                            style = TextStyles.bodyCompact,
                            color = if (blocked) colors.textDisabled else colors.text,
                        )
                        Text(
                            text = "${folder.mediaCount} 个内容 · 剩余 $remaining 个 · " +
                                (if (folder.isPublic) "公开" else "私密"),
                            style = TextStyles.footnote,
                            color = colors.textSecondary,
                        )
                    }
                    Divider(color = colors.divider)
                }
            }
        }
    }
}

@Composable
fun LibraryConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    destructive: Boolean = false,
) {
    GlassConfirmDialog(
        title = title,
        message = message,
        confirmText = confirmLabel,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = destructive,
    )
}

@Composable
fun LibrarySelectionChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    GlassChip(text = text, selected = selected, onClick = onClick)
}

fun formatLibraryDuration(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val secs = safe % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, secs)
    }
}

fun formatLibraryCount(count: Long): String = when {
    count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
    else -> count.coerceAtLeast(0L).toString()
}

fun formatLibraryDate(epochSeconds: Long): String {
    if (epochSeconds <= 0L) return ""
    val millis = if (epochSeconds < 10_000_000_000L) epochSeconds * 1000L else epochSeconds
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
    }.getOrDefault("")
}

fun progressFraction(positionMs: Long, durationMs: Long): Float? {
    if (durationMs <= 0L || positionMs <= 0L) return null
    return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
}
