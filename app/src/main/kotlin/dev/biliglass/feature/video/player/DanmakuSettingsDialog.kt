package dev.biliglass.feature.video.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.danmaku.BilibiliDanmakuBlockRemoteSource
import dev.biliglass.data.danmaku.DanmakuBlockConflict
import dev.biliglass.data.danmaku.DanmakuBlockSyncCoordinator
import dev.biliglass.data.danmaku.DanmakuBlockSyncQueue
import dev.biliglass.data.danmaku.DanmakuBlockSyncState
import dev.biliglass.data.danmaku.DanmakuCsrf
import dev.biliglass.data.danmaku.DanmakuLayoutSettings
import dev.biliglass.data.danmaku.DanmakuRuleValidator
import dev.biliglass.data.danmaku.DanmakuSettings
import dev.biliglass.data.danmaku.DanmakuSettingsStore
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val BlockedColorOptions = listOf(
    PlayerPanelColorOption(0xFFFFFFFFL, "白色"),
    PlayerPanelColorOption(0xFFFE0302L, "红色"),
    PlayerPanelColorOption(0xFFFF7204L, "橙色"),
    PlayerPanelColorOption(0xFFFFFF00L, "黄色"),
    PlayerPanelColorOption(0xFF00CD00L, "绿色"),
    PlayerPanelColorOption(0xFF00A2FFL, "蓝色"),
    PlayerPanelColorOption(0xFFCC0273L, "紫色"),
)

@Composable
fun DanmakuSettingsDialog(
    settings: DanmakuSettings,
    isFullscreen: Boolean,
    onUpdate: ((DanmakuSettings) -> DanmakuSettings) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = playerPanelPalette()
    val context = LocalContext.current
    val app = context.applicationContext as? BiliGlassApp
    val scope = rememberCoroutineScope()
    val coordinator = remember(app) {
        app?.let { host ->
            DanmakuBlockSyncCoordinator(
                queue = DanmakuBlockSyncQueue(DanmakuSettingsStore.queueFile(host)),
                remoteSource = BilibiliDanmakuBlockRemoteSource(host.apiClient) {
                    DanmakuCsrf.from(host.sessionRouter.snapshot(AccountRole.Main))
                },
            )
        }
    }
    val emptySyncState = remember { MutableStateFlow(DanmakuBlockSyncState()) }
    val syncState by (coordinator?.state ?: emptySyncState).collectAsStateWithLifecycle()
    var editingFullscreen by remember(isFullscreen) { mutableStateOf(isFullscreen) }
    var keyword by remember { mutableStateOf("") }
    var regex by remember { mutableStateOf("") }
    var userHash by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    var resolvedConflicts by remember { mutableStateOf(emptySet<DanmakuBlockConflict>()) }
    val useFullscreen = settings.independentFullscreen && editingFullscreen
    val layout = if (useFullscreen) settings.fullscreen else settings.portrait

    fun updateLayout(transform: (DanmakuLayoutSettings) -> DanmakuLayoutSettings) {
        onUpdate { current ->
            if (useFullscreen) {
                current.copy(fullscreen = transform(current.fullscreen).sanitized())
            } else {
                current.copy(portrait = transform(current.portrait).sanitized())
            }
        }
    }

    fun addKeyword() {
        val error = DanmakuRuleValidator.keywordError(keyword)
        inputError = error
        if (error == null) {
            onUpdate {
                it.copy(filters = it.filters.copy(keywords = (it.filters.keywords + keyword.trim()).distinct()))
            }
            keyword = ""
        }
    }

    fun addRegex() {
        val error = DanmakuRuleValidator.regexError(regex)
        inputError = error
        if (error == null) {
            onUpdate {
                it.copy(filters = it.filters.copy(regexRules = (it.filters.regexRules + regex.trim()).distinct()))
            }
            regex = ""
        }
    }

    fun addUserHash() {
        val trimmed = userHash.trim()
        if (trimmed.isEmpty()) {
            inputError = "用户哈希不能为空"
            return
        }
        inputError = null
        onUpdate {
            it.copy(filters = it.filters.copy(blockedUserHashes = (it.filters.blockedUserHashes + trimmed).distinct()))
        }
        userHash = ""
    }

    PlayerSettingsDialog(
        title = "弹幕设置",
        subtitle = if (isFullscreen) "当前为全屏，可独立调整全屏布局" else "显示、过滤与屏蔽规则实时生效",
        onDismiss = onDismiss,
        actions = {
            PlayerPanelTextButton(text = "完成", onClick = onDismiss)
        },
    ) {
        PlayerSettingsSection(title = "总览") {
            PlayerPanelSwitchRow(
                label = "启用弹幕",
                checked = settings.enabled,
                onCheckedChange = { value -> onUpdate { it.copy(enabled = value) } },
                description = "关闭后保留加载结果和过滤设置",
            )
            PlayerPanelSwitchRow(
                label = "全屏使用独立配置",
                checked = settings.independentFullscreen,
                onCheckedChange = { value ->
                    editingFullscreen = value && isFullscreen
                    onUpdate { it.copy(independentFullscreen = value) }
                },
                description = "竖屏与全屏可分别设置字号、密度、速度和区域",
            )
            val scopeOptions = buildList {
                add(PlayerPanelTextOption("竖屏配置", selected = !useFullscreen))
                if (settings.independentFullscreen) {
                    add(PlayerPanelTextOption("全屏配置", selected = useFullscreen))
                }
            }
            PlayerPanelChoiceGrid(
                options = scopeOptions,
                columns = scopeOptions.size.coerceAtLeast(1),
                onSelect = { index ->
                    editingFullscreen = settings.independentFullscreen && index == 1
                },
            )
            val defaultLayout = if (useFullscreen) {
                DanmakuSettings().fullscreen
            } else {
                DanmakuSettings().portrait
            }
            PlayerPanelActionRow(
                label = "恢复当前布局默认值",
                description = if (useFullscreen) "恢复全屏的字号、密度、速度、区域与类型配置" else "恢复竖屏的字号、密度、速度、区域与类型配置",
                icon = BiliIcons.Refresh,
                onClick = { updateLayout { defaultLayout } },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(
            title = "尺寸与运动",
            description = if (useFullscreen) "正在编辑全屏弹幕布局" else "正在编辑竖屏弹幕布局",
        ) {
            PlayerPanelSliderRow(
                label = "密度",
                valueText = "%.1fx".format(layout.density),
                value = layout.density,
                range = 0.1f..2f,
                steps = 18,
                onValueChange = { value -> updateLayout { it.copy(density = value) } },
            )
            PlayerPanelSliderRow(
                label = "不透明度",
                valueText = "${(layout.opacity * 100f).roundToInt()}%",
                value = layout.opacity,
                range = 0.1f..1f,
                steps = 17,
                onValueChange = { value -> updateLayout { it.copy(opacity = value) } },
            )
            PlayerPanelSliderRow(
                label = "滚动速度",
                valueText = "%.2fx".format(layout.speed),
                value = layout.speed,
                range = 0.25f..2.5f,
                steps = 17,
                onValueChange = { value -> updateLayout { it.copy(speed = value) } },
            )
            PlayerPanelSliderRow(
                label = "字号",
                valueText = "${layout.fontSizeSp.roundToInt()} sp",
                value = layout.fontSizeSp,
                range = 10f..42f,
                steps = 31,
                onValueChange = { value -> updateLayout { it.copy(fontSizeSp = value) } },
            )
            PlayerPanelSliderRow(
                label = "描边",
                valueText = "%.1f".format(layout.strokeWidth),
                value = layout.strokeWidth,
                range = 0f..8f,
                steps = 15,
                onValueChange = { value -> updateLayout { it.copy(strokeWidth = value) } },
            )
            PlayerPanelSliderRow(
                label = "字重",
                valueText = layout.fontWeight.toString(),
                value = layout.fontWeight.toFloat(),
                range = 100f..900f,
                steps = 7,
                onValueChange = { value ->
                    updateLayout { it.copy(fontWeight = (value / 100f).roundToInt() * 100) }
                },
            )
            PlayerPanelSliderRow(
                label = "同屏上限",
                valueText = "${layout.maxOnScreen} 条",
                value = layout.maxOnScreen.toFloat(),
                range = 10f..400f,
                steps = 38,
                onValueChange = { value ->
                    updateLayout { it.copy(maxOnScreen = value.roundToInt()) }
                },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(title = "显示区域") {
            PlayerPanelSliderRow(
                label = "上边界",
                valueText = "${(layout.topFraction * 100f).roundToInt()}%",
                value = layout.topFraction,
                range = 0f..0.7f,
                steps = 6,
                onValueChange = { value -> updateLayout { it.copy(topFraction = value) } },
            )
            PlayerPanelSliderRow(
                label = "下边界",
                valueText = "${(layout.bottomFraction * 100f).roundToInt()}%",
                value = layout.bottomFraction,
                range = 0.35f..1f,
                steps = 12,
                onValueChange = { value -> updateLayout { it.copy(bottomFraction = value) } },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(title = "类型与合并") {
            PlayerPanelSwitchRow(
                label = "滚动弹幕",
                checked = layout.scrollEnabled,
                onCheckedChange = { value -> updateLayout { it.copy(scrollEnabled = value) } },
            )
            PlayerPanelSwitchRow(
                label = "顶部弹幕",
                checked = layout.topEnabled,
                onCheckedChange = { value -> updateLayout { it.copy(topEnabled = value) } },
            )
            PlayerPanelSwitchRow(
                label = "底部弹幕",
                checked = layout.bottomEnabled,
                onCheckedChange = { value -> updateLayout { it.copy(bottomEnabled = value) } },
            )
            PlayerPanelSwitchRow(
                label = "合并重复弹幕",
                checked = layout.mergeDuplicates,
                onCheckedChange = { value -> updateLayout { it.copy(mergeDuplicates = value) } },
                description = "普通滚动弹幕在短时间内内容相同时合并显示",
            )
            PlayerPanelSwitchRow(
                label = "彩色弹幕",
                checked = layout.colorDanmaku,
                onCheckedChange = { value -> updateLayout { it.copy(colorDanmaku = value) } },
                description = "关闭后使用白色显示普通弹幕",
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(title = "屏蔽规则") {
            PlayerPanelSwitchRow(
                label = "屏蔽 UP 主弹幕",
                checked = settings.filters.blockUp,
                onCheckedChange = { value ->
                    onUpdate { it.copy(filters = it.filters.copy(blockUp = value)) }
                },
            )
            Text("屏蔽弹幕类型", style = TextStyles.bodyCompact, color = palette.ink)
            val blockedModes = listOf(
                1 to "滚动",
                4 to "底部",
                5 to "顶部",
                6 to "逆向",
                7 to "高级",
            )
            PlayerPanelChoiceGrid(
                options = blockedModes.map { (mode, label) ->
                    PlayerPanelTextOption(label, selected = mode in settings.filters.blockedModes)
                },
                columns = 3,
                onSelect = { index ->
                    val mode = blockedModes[index].first
                    onUpdate { current ->
                        val next = if (mode in current.filters.blockedModes) {
                            current.filters.blockedModes - mode
                        } else {
                            current.filters.blockedModes + mode
                        }
                        current.copy(filters = current.filters.copy(blockedModes = next))
                    }
                },
            )
            Text(
                "屏蔽指定颜色",
                style = TextStyles.bodyCompact,
                color = palette.ink,
                modifier = Modifier.padding(top = 6.dp),
            )
            PlayerPanelColorRow(
                options = BlockedColorOptions,
                selectedArgb = 0L,
                multiSelect = true,
                selectedArgs = settings.filters.blockedColors.map { it.toLong() }.toSet(),
                onSelect = { argb ->
                    val rgb = (argb and 0xFFFFFFL).toInt()
                    onUpdate { current ->
                        val next = if (rgb in current.filters.blockedColors) {
                            current.filters.blockedColors - rgb
                        } else {
                            current.filters.blockedColors + rgb
                        }
                        current.copy(filters = current.filters.copy(blockedColors = next))
                    }
                },
            )
            Text(
                "最低用户等级",
                style = TextStyles.bodyCompact,
                color = palette.ink,
                modifier = Modifier.padding(top = 6.dp),
            )
            val levels = listOf<Int?>(null, 1, 2, 3, 4, 5, 6)
            PlayerPanelChoiceGrid(
                options = levels.map { level ->
                    PlayerPanelTextOption(
                        label = level?.let { "Lv$it" } ?: "不限",
                        selected = settings.filters.minUserLevel == level,
                    )
                },
                columns = 4,
                onSelect = { index ->
                    onUpdate {
                        it.copy(filters = it.filters.copy(minUserLevel = levels[index]))
                    }
                },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(
            title = "关键词、正则与用户",
            description = "屏蔽规则会立即应用到当前已加载弹幕",
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPanelTextField(
                    value = keyword,
                    onValueChange = {
                        keyword = it.take(64)
                        inputError = null
                    },
                    placeholder = "输入关键词",
                    contentDescription = "弹幕关键词屏蔽",
                    modifier = Modifier.weight(1f),
                )
                PlayerPanelTextButton(text = "添加", onClick = ::addKeyword)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPanelTextField(
                    value = regex,
                    onValueChange = {
                        regex = it.take(128)
                        inputError = null
                    },
                    placeholder = "输入正则表达式",
                    contentDescription = "弹幕正则屏蔽",
                    modifier = Modifier.weight(1f),
                )
                PlayerPanelTextButton(text = "添加", onClick = ::addRegex)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPanelTextField(
                    value = userHash,
                    onValueChange = {
                        userHash = it.take(128)
                        inputError = null
                    },
                    placeholder = "输入用户哈希",
                    contentDescription = "弹幕用户哈希屏蔽",
                    modifier = Modifier.weight(1f),
                )
                PlayerPanelTextButton(text = "添加", onClick = ::addUserHash)
            }
            inputError?.let { error ->
                Text(
                    text = error,
                    style = TextStyles.footnote,
                    color = palette.accent,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            PlayerRuleList(
                title = "已屏蔽关键词",
                rules = settings.filters.keywords,
                onRemove = { value ->
                    resolvedConflicts = resolvedConflicts +
                        syncState.conflicts.filter { it.kind == "keyword" && it.localValue == value }
                    onUpdate {
                        it.copy(filters = it.filters.copy(keywords = it.filters.keywords - value))
                    }
                },
            )
            PlayerRuleList(
                title = "已屏蔽正则",
                rules = settings.filters.regexRules,
                onRemove = { value ->
                    resolvedConflicts = resolvedConflicts +
                        syncState.conflicts.filter { it.kind == "regex" && it.localValue == value }
                    onUpdate {
                        it.copy(filters = it.filters.copy(regexRules = it.filters.regexRules - value))
                    }
                },
            )
            PlayerRuleList(
                title = "已屏蔽用户",
                rules = settings.filters.blockedUserHashes,
                onRemove = { value ->
                    resolvedConflicts = resolvedConflicts +
                        syncState.conflicts.filter { it.kind == "user" && it.localValue == value }
                    onUpdate {
                        it.copy(
                            filters = it.filters.copy(
                                blockedUserHashes = it.filters.blockedUserHashes - value,
                            ),
                        )
                    }
                },
            )
        }
        PlayerPanelDivider()
        PlayerSettingsSection(
            title = "云端屏蔽同步",
            description = "在多端之间同步关键词、正则与用户规则",
        ) {
            PlayerPanelSwitchRow(
                label = "屏蔽同步",
                checked = settings.filters.syncBlocking,
                onCheckedChange = { value ->
                    onUpdate { it.copy(filters = it.filters.copy(syncBlocking = value)) }
                },
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerPanelTextButton(
                    text = if (syncState.running) "同步中…" else "立即同步",
                    enabled = coordinator != null && settings.filters.syncBlocking && !syncState.running,
                    onClick = {
                        if (coordinator != null && !syncState.running) {
                            resolvedConflicts = emptySet()
                            scope.launch { coordinator.sync(settings.filters) }
                        }
                    },
                )
                syncState.message?.let { message ->
                    Text(message, style = TextStyles.footnote, color = palette.secondary)
                }
            }
            syncState.conflicts
                .filterNot { it in resolvedConflicts }
                .forEach { conflict ->
                    ConflictRow(
                        conflict = conflict,
                        onAdoptRemote = {
                            resolvedConflicts = resolvedConflicts + conflict
                            onUpdate { current -> applyConflict(current, conflict, adoptRemote = true) }
                        },
                        onKeepLocal = {
                            resolvedConflicts = emptySet()
                            if (coordinator != null) {
                                scope.launch {
                                    coordinator.uploadLocalRule(
                                        conflict.kind,
                                        conflict.localValue.ifBlank { conflict.remoteValue },
                                    )
                                    coordinator.sync(settings.filters)
                                }
                            }
                        },
                        onRemoveLocal = {
                            resolvedConflicts = resolvedConflicts + conflict
                            onUpdate { current -> applyConflict(current, conflict, adoptRemote = false) }
                        },
                    )
                }
        }
    }
}

@Composable
private fun PlayerRuleList(
    title: String,
    rules: List<String>,
    onRemove: (String) -> Unit,
) {
    if (rules.isEmpty()) return
    val palette = playerPanelPalette()
    Text(
        text = "$title（${rules.size}）",
        style = TextStyles.footnote,
        color = palette.secondary,
        modifier = Modifier.padding(top = 8.dp),
    )
    rules.forEach { rule ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = rule,
                style = TextStyles.caption,
                color = palette.ink,
                modifier = Modifier.weight(1f),
            )
            PlayerPanelIconButton(
                icon = BiliIcons.Close,
                contentDescription = "移除 $rule",
                onClick = { onRemove(rule) },
            )
        }
    }
}

@Composable
private fun ConflictRow(
    conflict: DanmakuBlockConflict,
    onAdoptRemote: () -> Unit,
    onKeepLocal: () -> Unit,
    onRemoveLocal: () -> Unit,
) {
    val palette = playerPanelPalette()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(conflict.message, style = TextStyles.caption, color = palette.secondary)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (conflict.remoteValue.isNotBlank()) {
                Text(
                    text = "云端：${conflict.remoteValue}",
                    style = TextStyles.footnote,
                    color = palette.ink,
                )
                PlayerPanelTextButton(text = "采用云端", onClick = onAdoptRemote)
            }
            if (conflict.localValue.isNotBlank()) {
                Text(
                    text = "本地：${conflict.localValue}",
                    style = TextStyles.footnote,
                    color = palette.ink,
                )
                PlayerPanelTextButton(text = "上传本地", onClick = onKeepLocal)
                PlayerPanelTextButton(text = "移除本地", onClick = onRemoveLocal)
            }
        }
    }
}

internal fun applyConflict(
    settings: DanmakuSettings,
    conflict: DanmakuBlockConflict,
    adoptRemote: Boolean,
): DanmakuSettings {
    val local = conflict.localValue.trim()
    val remote = conflict.remoteValue.trim()
    if (local.isEmpty() && (!adoptRemote || remote.isEmpty())) return settings

    fun reconciled(values: List<String>): List<String> {
        val withoutLocal = if (local.isEmpty()) values else values - local
        return if (adoptRemote && remote.isNotEmpty()) {
            (withoutLocal + remote).distinct()
        } else {
            withoutLocal.distinct()
        }
    }

    val filters = settings.filters
    val next = when (conflict.kind) {
        "regex" -> filters.copy(regexRules = reconciled(filters.regexRules))
        "user" -> filters.copy(blockedUserHashes = reconciled(filters.blockedUserHashes))
        else -> filters.copy(keywords = reconciled(filters.keywords))
    }
    return settings.copy(filters = next)
}
