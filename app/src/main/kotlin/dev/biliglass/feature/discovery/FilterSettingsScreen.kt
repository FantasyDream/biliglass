package dev.biliglass.feature.discovery

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Divider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.discovery.DiscoveryFilter
import dev.biliglass.data.discovery.DiscoveryRuntime
import dev.biliglass.data.discovery.DiscoveryStorage
import dev.biliglass.data.settings.recommendFilterFlow
import dev.biliglass.data.settings.updateRecommendFilter
import dev.biliglass.data.discovery.NegativeFeedbackState
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun FilterSettingsScreen(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onSaved: (() -> Unit)? = null,
) {
    val navigator = LocalNavigator.current
    GlassScaffold(
        modifier = modifier.fillMaxSize().testTag("filter_settings_page"),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("内容过滤") },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { if (onBack != null) onBack() else navigator.navigateUp() },
                    )
                },
            )
        },
    ) { padding ->
        FilterSettingsContent(
            modifier = Modifier.fillMaxSize().testTag("filter_settings_content"),
            scaffoldPadding = padding,
            onSaved = onSaved,
        )
    }
}

@Composable
fun FilterSettingsDialog(
    onDismiss: () -> Unit,
    onSaved: (() -> Unit)? = null,
) {
    val state = rememberFilterSettingsUiState()
    val feedback by rememberFilterFeedback()
    val scrollState = rememberScrollState()
    val colors = ExtendedTheme.colors
    GlassDialog(
        title = "内容过滤",
        onDismiss = onDismiss,
        modifier = Modifier.imePadding(),
        scrollable = false,
        actions = {
            FilterSettingsActionButtons(
                state = state,
                scrollState = scrollState,
                onSaved = onSaved,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(scrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterSettingsPanel(
                state = state,
                feedback = feedback,
            )
        }
        if (state.message != null) {
            Text(
                text = state.message ?: "",
                style = TextStyles.caption,
                color = colors.accent,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun rememberFilterFeedback(): State<NegativeFeedbackState> {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val storage = remember(app) { DiscoveryStorage.get(app) }
    return storage.feedbackRepository.state.collectAsStateWithLifecycle()
}

private class FilterSettingsUiState(
    initialFilter: DiscoveryFilter,
    private val app: BiliGlassApp,
    private val storage: DiscoveryStorage,
    private val scope: CoroutineScope,
) {
    var draft by mutableStateOf(initialFilter)
    var message by mutableStateOf<String?>(null)
    var resetSignal by mutableIntStateOf(0)

    fun updateDraft(filter: DiscoveryFilter) {
        draft = filter
    }

    fun reset(scrollState: ScrollState) {
        draft = DiscoveryFilter()
        resetSignal++
        message = null
        scope.launch { scrollState.scrollTo(0) }
    }

    fun clearFeedback() {
        scope.launch {
            storage.feedbackRepository.clear().fold(
                onSuccess = { message = "已清空反馈记录" },
                onFailure = { message = "清空失败，请重试" },
            )
        }
    }

    fun save(onSaved: (() -> Unit)?) {
        val regexText = draft.banRegex.trim()
        if (regexText.isNotEmpty() && runCatching { Regex(regexText) }.isFailure) {
            message = "正则表达式语法无效，请检查后再保存"
            return
        }
        scope.launch {
            runCatching { app.preferencesStore.updateRecommendFilter(draft) }.fold(
                onSuccess = {
                    DiscoveryRuntime.updateFilter(draft)
                    message = "已保存并生效"
                    onSaved?.invoke()
                },
                onFailure = { error ->
                    message = "保存失败：${error.message ?: "无法写入本地文件"}"
                },
            )
        }
    }
}

@Composable
private fun rememberFilterSettingsUiState(): FilterSettingsUiState {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val storage = remember(app) { DiscoveryStorage.get(app) }
    val current by app.preferencesStore.recommendFilterFlow().collectAsStateWithLifecycle(
        initialValue = DiscoveryFilter(),
    )
    val scope = rememberCoroutineScope()
    val state = remember(app, storage) {
        FilterSettingsUiState(current, app, storage, scope)
    }
    LaunchedEffect(current) {
        state.draft = current
    }
    return state
}

@Composable
private fun FilterSettingsPanel(
    state: FilterSettingsUiState,
    feedback: NegativeFeedbackState,
    modifier: Modifier = Modifier,
) {
    FilterPanel(
        filter = state.draft,
        onFilterChange = state::updateDraft,
        feedback = feedback,
        modifier = modifier,
        resetSignal = state.resetSignal,
        onClearFeedback = state::clearFeedback,
    )
}

@Composable
private fun RowScope.FilterSettingsActionButtons(
    state: FilterSettingsUiState,
    scrollState: ScrollState,
    onSaved: (() -> Unit)?,
) {
    GlassButton(
        text = "恢复默认",
        prominent = false,
        onClick = { state.reset(scrollState) },
        modifier = Modifier.weight(1f),
    )
    GlassButton(
        text = "保存并生效",
        onClick = { state.save(onSaved) },
        modifier = Modifier.weight(1f).testTag("filter_save"),
    )
}

@Composable
fun FilterSettingsContent(
    modifier: Modifier = Modifier,
    scaffoldPadding: PaddingValues = PaddingValues(0.dp),
    onSaved: (() -> Unit)? = null,
) {
    val state = rememberFilterSettingsUiState()
    val feedback by rememberFilterFeedback()
    val scrollState = rememberScrollState()
    val colors = ExtendedTheme.colors

    Column(modifier = modifier.padding(scaffoldPadding).imePadding()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilterSettingsPanel(
                state = state,
                feedback = feedback,
            )
        }
        if (state.message != null) {
            Divider(color = colors.divider)
            Text(
                text = state.message ?: "",
                style = TextStyles.caption,
                color = colors.accent,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        Divider(color = colors.divider)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterSettingsActionButtons(
                state = state,
                scrollState = scrollState,
                onSaved = onSaved,
            )
        }
    }
}

@Composable
fun FilterPanel(
    filter: DiscoveryFilter,
    onFilterChange: (DiscoveryFilter) -> Unit,
    feedback: NegativeFeedbackState,
    modifier: Modifier = Modifier,
    resetSignal: Int = 0,
    message: String? = null,
    onSave: (() -> Unit)? = null,
    onReset: (() -> Unit)? = null,
    onClearFeedback: (() -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        GlassCard(modifier = Modifier.fillMaxWidth(), shape = Corners.lg) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SwitchRow(
                    title = "启用内容过滤",
                    subtitle = "对推荐、热门、榜单、分区与相关推荐生效",
                    checked = filter.enabled,
                    onCheckedChange = { onFilterChange(filter.copy(enabled = it)) },
                )
                Divider(color = colors.divider)
                NumberField(
                    label = "最短时长",
                    value = filter.minDurationSec.toLong(),
                    suffix = "秒",
                    resetSignal = resetSignal,
                    onValueChange = { onFilterChange(filter.copy(minDurationSec = it.coerceIn(0, 24 * 3600).toInt())) },
                )
                Divider(color = colors.divider)
                NumberField(
                    label = "最低播放量",
                    value = filter.minPlayCount,
                    suffix = "播放",
                    resetSignal = resetSignal,
                    onValueChange = { onFilterChange(filter.copy(minPlayCount = it.coerceAtLeast(0))) },
                )
                Divider(color = colors.divider)
                NumberField(
                    label = "最低点赞播放比",
                    value = filter.minLikeRatioPercent.toLong(),
                    suffix = "%",
                    resetSignal = resetSignal,
                    onValueChange = { onFilterChange(filter.copy(minLikeRatioPercent = it.coerceIn(0, 100).toInt())) },
                )
                Divider(color = colors.divider)
                SwitchRow(
                    title = "关注白名单豁免",
                    subtitle = "推荐中已关注的 UP 主跳过内容过滤",
                    checked = filter.exemptFollowed,
                    onCheckedChange = { onFilterChange(filter.copy(exemptFollowed = it)) },
                )
                Divider(color = colors.divider)
                SwitchRow(
                    title = "同时过滤相关推荐",
                    subtitle = "关闭时相关推荐不应用内容过滤",
                    checked = filter.applyToRelated,
                    onCheckedChange = { onFilterChange(filter.copy(applyToRelated = it)) },
                )
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth(), shape = Corners.lg) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(text = "屏蔽词与正则", style = TextStyles.name, color = colors.text)
                Text(
                    text = "匹配标题、UP 主与分区名，忽略大小写；每行一个屏蔽词",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
                var banText by remember(resetSignal, filter.banWords) { mutableStateOf(filter.banWords.joinToString("\n")) }
                InputSurface {
                    BasicTextField(
                        value = banText,
                        onValueChange = { value ->
                            banText = value
                            onFilterChange(
                                filter.copy(
                                    banWords = value.split('\n').map(String::trim).filter(String::isNotEmpty),
                                ),
                            )
                        },
                        textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).testTag("filter_ban_words"),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.TopStart) {
                                if (banText.isEmpty()) {
                                    Text(
                                        text = "例如：切片\n标题党",
                                        style = TextStyles.bodyCompact,
                                        color = colors.textSecondary,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                Text(text = "正则表达式（可选）", style = TextStyles.label, color = colors.text)
                var regexText by remember(resetSignal, filter.banRegex) { mutableStateOf(filter.banRegex) }
                val regexValid = regexText.isBlank() || runCatching { Regex(regexText) }.isSuccess
                InputSurface {
                    BasicTextField(
                        value = regexText,
                        onValueChange = { value ->
                            regexText = value
                            onFilterChange(filter.copy(banRegex = value.trim()))
                        },
                        singleLine = true,
                        textStyle = TextStyles.bodyCompact.copy(color = colors.text),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth().testTag("filter_ban_regex"),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (regexText.isEmpty()) {
                                    Text(
                                        text = "例如：(标题党|震惊).*",
                                        style = TextStyles.bodyCompact,
                                        color = colors.textSecondary,
                                    )
                                }
                                inner()
                            }
                        },
                    )
                }
                if (!regexValid) {
                    Text(
                        text = "正则表达式语法无效，请修正后再保存",
                        style = TextStyles.caption,
                        color = colors.warning,
                    )
                }
            }
        }

        GlassCard(modifier = Modifier.fillMaxWidth(), shape = Corners.lg) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text = "反馈记录", style = TextStyles.name, color = colors.text)
                val hiddenCount = feedback.hiddenBvids.size + feedback.hiddenAids.size +
                    feedback.hiddenCvids.size + feedback.hiddenRoomIds.size + feedback.hiddenSeasonIds.size
                Text(
                    text = "已标记不感兴趣 $hiddenCount 条，已屏蔽 UP 主 ${feedback.blockedOwnerMids.size + feedback.blockedOwnerNames.size} 位",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
                if (onClearFeedback != null) {
                    GlassButton(
                        text = "清空负反馈",
                        prominent = false,
                        enabled = !feedback.isEmpty,
                        onClick = onClearFeedback,
                    )
                }
            }
        }
        if (onSave != null || onReset != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onSave != null) GlassButton(text = "保存并生效", onClick = onSave)
                if (onReset != null) GlassButton(text = "恢复默认", prominent = false, onClick = onReset)
            }
        }
        if (message != null) {
            Text(text = message, style = TextStyles.caption, color = colors.accent)
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = TextStyles.label, color = ExtendedTheme.colors.text)
            Text(text = subtitle, style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
        }
        GlassSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun NumberField(
    label: String,
    value: Long,
    suffix: String,
    resetSignal: Int,
    onValueChange: (Long) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var text by remember(resetSignal, label) { mutableStateOf(value.toString()) }
    LaunchedEffect(value) {
        val parsed = text.toLongOrNull() ?: 0L
        if (parsed != value) text = value.toString()
    }
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = TextStyles.bodyCompact,
            color = colors.text,
            modifier = Modifier.weight(1f),
        )
        Row(
            modifier = Modifier
                .width(128.dp)
                .height(40.dp)
                .clip(Corners.full)
                .background(colors.background, Corners.full)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = text,
                onValueChange = { raw ->
                    val digits = raw.filter(Char::isDigit).take(9)
                    text = digits
                    val parsed = digits.toLongOrNull() ?: 0L
                    onValueChange(parsed)
                },
                singleLine = true,
                textStyle = TextStyles.label.copy(color = colors.text),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) {
                            Text(text = "0", style = TextStyles.label, color = colors.textSecondary)
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(4.dp))
            Text(text = suffix, style = TextStyles.caption, color = colors.textSecondary)
        }
    }
}

@Composable
private fun InputSurface(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Corners.md)
            .background(ExtendedTheme.colors.background, Corners.md)
            .padding(12.dp),
    ) {
        content()
    }
}
