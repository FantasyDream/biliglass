package dev.biliglass.feature.settings

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.defaultMinSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.Divider
import androidx.compose.material.Icon
import androidx.compose.material.Slider
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.SettingControl
import dev.biliglass.data.settings.SettingEntry
import dev.biliglass.data.settings.SettingsSection
import dev.biliglass.data.settings.SettingsCatalog
import dev.biliglass.data.storage.AccountSettings
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.data.storage.PreferencesArchiveSnapshot
import dev.biliglass.data.storage.toStableKey
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Radius
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.scaffold.pageScroll
import dev.biliglass.designsystem.scaffold.verticalScrollUnderBar
import dev.biliglass.feature.message.MessageSettingsPage
import dev.biliglass.navigation.DiscoveryFilterSettings
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.RootTab
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface SettingsSubpage {
    data class Archive(val tab: ArchiveSettingsTab) : SettingsSubpage
    data object Messages : SettingsSubpage
    data object Fonts : SettingsSubpage
    data object Logs : SettingsSubpage
    data object Speed : SettingsSubpage
    data object About : SettingsSubpage
}

@Composable
fun SettingsRoute(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val preferences = app.preferencesStore
    val navigator = LocalNavigator.current
    val device by preferences.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val localData by preferences.localData.collectAsStateWithLifecycle(initialValue = dev.biliglass.data.storage.LocalDataSettings())
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainId = sessions[AccountRole.Main]?.accountId
    val owner = CachePolicy.accountOwner(mainId)
    val accountFlow = remember(owner) { preferences.accountSettings(owner) }
    val accountSettings by accountFlow.collectAsStateWithLifecycle(initialValue = AccountSettings())
    val snapshotState = remember { mutableStateOf<PreferencesArchiveSnapshot?>(null) }
    val snapshot = snapshotState.value
    val queryState = rememberSaveable { mutableStateOf("") }
    val selectedSectionId = rememberSaveable { mutableStateOf<String?>(null) }
    val highlightKey = rememberSaveable { mutableStateOf<String?>(null) }
    val searchFocusedState = remember { mutableStateOf(false) }
    var subpage by remember { mutableStateOf<SettingsSubpage?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val writeMutex = remember { Mutex() }
    val directoryScroll = rememberScrollState()
    val sectionListState = rememberLazyListState()
    val searchFocusRequester = remember { FocusRequester() }
    var restoreSearchFocus by rememberSaveable { mutableStateOf(false) }
    var pendingSearchFocus by remember { mutableStateOf(false) }
    var sectionScrollToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(device, accountSettings, localData, owner, subpage, selectedSectionId.value) {
        snapshotState.value = preferences.exportArchiveSnapshot(owner)
    }

    LaunchedEffect(pendingSearchFocus, selectedSectionId.value) {
        if (pendingSearchFocus && selectedSectionId.value == null) {
            pendingSearchFocus = false
            runCatching { searchFocusRequester.requestFocus() }
        }
    }

    fun write(key: String, rawValue: String, successMessage: String? = null) {
        scope.launch {
            val result = runCatching {
                writeMutex.withLock {
                    preferences.applyArchiveSnapshot(owner, mapOf(key to rawValue))
                }
            }.getOrNull()
            if (result == null) {
                statusMessage = "保存失败，请稍后重试"
                statusError = true
            } else if (result.rejected.isNotEmpty()) {
                statusMessage = result.rejected.values.firstOrNull() ?: "无法保存该设置"
                statusError = true
            } else if (successMessage != null) {
                statusMessage = successMessage
                statusError = false
            }
        }
    }

    val selectedSection = selectedSectionId.value?.let { id ->
        SettingsSection.entries.firstOrNull { it.id == id }
    }

    fun openSection(section: SettingsSection, highlight: String? = null) {
        restoreSearchFocus = searchFocusedState.value
        selectedSectionId.value = section.id
        highlightKey.value = highlight
        sectionScrollToken += 1
    }

    fun closeSection() {
        selectedSectionId.value = null
        highlightKey.value = null
        if (restoreSearchFocus) {
            restoreSearchFocus = false
            searchFocusedState.value = true
            pendingSearchFocus = true
        } else {
            searchFocusedState.value = false
        }
    }

    fun dispatchAction(key: String) {
        when (key) {
            "discovery_filter_settings" -> navigator.navigate(DiscoveryFilterSettings)
            "action.archive_export" -> subpage = SettingsSubpage.Archive(ArchiveSettingsTab.Export)
            "action.archive_import" -> subpage = SettingsSubpage.Archive(ArchiveSettingsTab.Import)
            "action.webdav" -> subpage = SettingsSubpage.Archive(ArchiveSettingsTab.WebDav)
            "action.message_settings" -> subpage = SettingsSubpage.Messages
            "action.font_manage" -> subpage = SettingsSubpage.Fonts
            "action.logs" -> subpage = SettingsSubpage.Logs
            "action.speed_test" -> subpage = SettingsSubpage.Speed
            "action.about" -> subpage = SettingsSubpage.About
            else -> Unit
        }
    }

    BackHandler(enabled = subpage != null || selectedSection != null) {
        when {
            subpage != null -> subpage = null
            selectedSection != null -> closeSection()
        }
    }

    when (val page = subpage) {
        is SettingsSubpage.Archive -> ArchiveSettingsPage(
            modifier = modifier,
            initialTab = page.tab,
            onBack = { subpage = null },
        )
        SettingsSubpage.Messages -> MessageSettingsPage(
            modifier = modifier,
            onBack = { subpage = null },
        )
        SettingsSubpage.Fonts -> FontSettingsPage(
            modifier = modifier,
            onBack = { subpage = null },
        )
        SettingsSubpage.Logs -> LogsPage(
            modifier = modifier,
            onBack = { subpage = null },
        )
        SettingsSubpage.Speed -> NetworkSpeedPage(
            modifier = modifier,
            onBack = { subpage = null },
        )
        SettingsSubpage.About -> AboutPage(
            modifier = modifier,
            onBack = { subpage = null },
        )
        null -> if (selectedSection == null) {
            SettingsDirectory(
                modifier = modifier,
                snapshot = snapshot,
                device = device,
                accountSettings = accountSettings,
                queryState = queryState,
                searchFocusedState = searchFocusedState,
                searchFocusRequester = searchFocusRequester,
                directoryScroll = directoryScroll,
                statusMessage = statusMessage,
                statusError = statusError,
                onOpenSection = { section, highlight -> openSection(section, highlight) },
            )
        } else {
            SettingsSectionSubpage(
                modifier = modifier,
                section = selectedSection,
                highlightKey = highlightKey.value,
                snapshot = snapshot,
                device = device,
                listState = sectionListState,
                scrollToken = sectionScrollToken,
                onScrollConsumed = { sectionScrollToken = 0 },
                onHighlightConsumed = { highlightKey.value = null },
                onBack = { closeSection() },
                onWrite = { key, raw, message -> write(key, raw, message) },
                onWriteKey = { key, raw -> write(key, raw) },
                onAction = { key -> dispatchAction(key) },
            )
        }
    }
}

@Composable
fun SettingsPage(modifier: Modifier = Modifier) = SettingsRoute(modifier)

@Composable
private fun SettingsDirectory(
    modifier: Modifier,
    snapshot: PreferencesArchiveSnapshot?,
    device: DeviceSettings,
    accountSettings: AccountSettings,
    queryState: MutableState<String>,
    searchFocusedState: MutableState<Boolean>,
    searchFocusRequester: FocusRequester,
    directoryScroll: ScrollState,
    statusMessage: String?,
    statusError: Boolean,
    onOpenSection: (SettingsSection, String?) -> Unit,
) {
    val query = queryState.value
    val colors = ExtendedTheme.colors
    val matched = remember(query) { SettingsCatalog.search(query) }
    GlassPageScaffold(
        title = "设置",
        modifier = modifier,
        largeTitle = true,
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            SettingsSearchField(
                value = query,
                onValueChange = { queryState.value = it },
                focusRequester = searchFocusRequester,
                onFocusChanged = { searchFocusedState.value = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScrollUnderBar(directoryScroll)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SettingsDirectoryContent(
                    snapshot = snapshot,
                    device = device,
                    accountSettings = accountSettings,
                    query = query,
                    matched = matched,
                    statusMessage = statusMessage,
                    statusError = statusError,
                    onOpenSection = onOpenSection,
                    onClearQuery = { queryState.value = "" },
                )
            }
        }
    }
}

@Composable
private fun SettingsSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    GlassInputField(
        value = value,
        onValueChange = onValueChange,
        placeholder = "搜索设置",
        modifier = modifier.fillMaxWidth(),
        leadingIcon = BiliIcons.Search,
        focusRequester = focusRequester,
        onFocusChange = onFocusChanged,
        trailing = if (value.isNotEmpty()) {
            {
                GlassIconButton(
                    icon = BiliIcons.Close,
                    contentDescription = "清空搜索",
                    onClick = { onValueChange("") },
                )
            }
        } else {
            null
        },
        imeAction = androidx.compose.ui.text.input.ImeAction.Search,
        containerColor = colors.inset,
    )
}

@Composable
private fun SettingsDirectoryContent(
    snapshot: PreferencesArchiveSnapshot?,
    device: DeviceSettings,
    accountSettings: AccountSettings,
    query: String,
    matched: List<SettingEntry>,
    statusMessage: String?,
    statusError: Boolean,
    onOpenSection: (SettingsSection, String?) -> Unit,
    onClearQuery: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val queryActive = query.isNotBlank()
    statusMessage?.let { message ->
        StatusBanner(text = message, isError = statusError, containerColor = colors.inset)
    }
    if (queryActive) {
        if (matched.isEmpty()) {
            EmptyStateCard(
                title = "没有匹配的设置",
                message = "换一个名称、稳定键或别名试试，例如“主题”、“playback.quality”、“theme”。",
                actionText = "清空搜索",
                onAction = onClearQuery,
                containerColor = colors.inset,
            )
        } else {
            Text(
                text = "找到 ${matched.size} 项设置",
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            SettingsCatalog.sectionsWith(matched).forEach { (section, entries) ->
                SettingsGroup(title = section.title) {
                    entries.forEachIndexed { index, entry ->
                        GlassSettingsRow(
                            title = entry.title,
                            subtitle = entry.subtitle,
                            showDivider = index != entries.lastIndex,
                            onClick = { onOpenSection(entry.section, entry.key) },
                            trailing = {
                                Icon(
                                    imageVector = BiliIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            },
                        )
                    }
                }
            }
        }
    } else {
        val currentSnapshot = snapshot
        if (currentSnapshot == null) {
            EmptyStateCard(
                title = "正在读取设置",
                message = "偏好数据准备就绪后会显示全部设置项。",
                containerColor = colors.inset,
            )
        } else {
            SettingsCatalog.groups().forEach { group ->
                SettingsGroup(title = group.title) {
                    group.sections.forEachIndexed { index, section ->
                        val summary = settingsSectionValueSummary(section, currentSnapshot.values, device, accountSettings)
                        val fallback = settingsSectionSummary(section)
                        GlassSettingsRow(
                            title = section.title,
                            subtitle = if (summary != null) fallback else null,
                            showDivider = index != group.sections.lastIndex,
                            onClick = { onOpenSection(section, null) },
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        text = summary ?: fallback,
                                        style = TextStyles.footnote,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 136.dp),
                                    )
                                    Icon(
                                        imageVector = BiliIcons.ChevronRight,
                                        contentDescription = null,
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionSubpage(
    modifier: Modifier,
    section: SettingsSection,
    highlightKey: String?,
    snapshot: PreferencesArchiveSnapshot?,
    device: DeviceSettings,
    listState: LazyListState,
    scrollToken: Int,
    onScrollConsumed: () -> Unit,
    onHighlightConsumed: () -> Unit,
    onBack: () -> Unit,
    onWrite: (String, String, String?) -> Unit,
    onWriteKey: (String, String) -> Unit,
    onAction: (String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val entries = remember(section) { SettingsCatalog.forSection(section) }
    val values = snapshot?.values.orEmpty()
    val previewItemCount = if (section == SettingsSection.Appearance) 2 else 0

    LaunchedEffect(scrollToken, section) {
        if (scrollToken > 0) {
            val targetItem = if (highlightKey != null) {
                val entryIndex = entries.indexOfFirst { it.key == highlightKey }
                if (entryIndex >= 0) entryIndex + previewItemCount else 0
            } else {
                0
            }
            runCatching { listState.scrollToItem(targetItem) }
            onScrollConsumed()
        }
    }
    LaunchedEffect(highlightKey) {
        if (highlightKey != null) {
            delay(1_200)
            onHighlightConsumed()
        }
    }

    GlassPageScaffold(
        title = section.title,
        modifier = modifier,
        onBack = onBack,
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .pageScroll(listState)
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        ) {
            if (section == SettingsSection.Appearance) {
                item(key = "appearance.theme_preview") {
                    ThemeModePreviewSelector(
                        currentMode = values[PreferenceKeys.THEME_MODE] ?: device.themeMode.toStableKey(),
                        onSelect = { mode -> onWrite(PreferenceKeys.THEME_MODE, mode, null) },
                    )
                }
                item(key = "appearance.theme_preview_gap") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
            }
            itemsIndexed(entries, key = { _, entry -> entry.key }) { index, entry ->
                val top = index == 0
                val bottom = index == entries.lastIndex
                val shape = remember(top, bottom) {
                    SmoothCornerShape(Radius.lg, top = top, bottom = bottom)
                }
                val background = if (entry.key == highlightKey) {
                    colors.accent.copy(alpha = 0.14f)
                } else {
                    colors.inset
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(background),
                ) {
                    SettingRow(
                        entry = entry,
                        rawValue = values[entry.key],
                        deviceSettings = device,
                        rowEnabled = entry.enabledFor(values),
                        showDivider = index != entries.lastIndex,
                        onWrite = { raw, message -> onWrite(entry.key, raw, message) },
                        onWriteKey = { key, raw -> onWriteKey(key, raw) },
                        onAction = onAction,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemeModePreviewSelector(
    currentMode: String,
    onSelect: (String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val systemDark = isSystemInDarkTheme()
    val modes = listOf(
        "system" to "跟随系统",
        "light" to "浅色",
        "dark" to "深色",
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "主题预览",
            style = TextStyles.label,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            modes.forEach { (mode, label) ->
                val darkPreview = when (mode) {
                    "dark" -> true
                    "light" -> false
                    else -> systemDark
                }
                ThemePreviewCard(
                    label = label,
                    dark = darkPreview,
                    selected = currentMode == mode,
                    onClick = { onSelect(mode) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private data class ThemePreviewPalette(
    val background: Color,
    val surface: Color,
    val text: Color,
    val accent: Color,
)

private val LightPreviewPalette = ThemePreviewPalette(
    background = Color(0xFFF4F6F8),
    surface = Color(0xFFFFFFFF),
    text = Color(0xFF1F2328),
    accent = Color(0xFF2F6FED),
)

private val DarkPreviewPalette = ThemePreviewPalette(
    background = Color(0xFF111315),
    surface = Color(0xFF1D2024),
    text = Color(0xFFE8EAED),
    accent = Color(0xFF7AA7F8),
)

@Composable
private fun ThemePreviewCard(
    label: String,
    dark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val palette = if (dark) DarkPreviewPalette else LightPreviewPalette
    val shape = Corners.md
    Column(
        modifier = modifier
            .clip(shape)
            .background(colors.card, shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) colors.accent else colors.divider, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Corners.sm)
                .background(palette.background)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 18.dp, height = 5.dp)
                        .clip(Corners.full)
                        .background(palette.accent),
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(5.dp)
                        .clip(Corners.full)
                        .background(palette.text.copy(alpha = 0.25f)),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .clip(Corners.xs)
                    .background(palette.surface),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(5.dp)
                    .clip(Corners.full)
                    .background(palette.text.copy(alpha = 0.7f)),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    .height(5.dp)
                    .clip(Corners.full)
                    .background(palette.text.copy(alpha = 0.35f)),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = TextStyles.caption,
                color = if (selected) colors.accent else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (selected) {
                Text(
                    text = "✓",
                    style = TextStyles.caption,
                    color = colors.accent,
                )
            }
        }
    }
}

@Composable
private fun SettingRow(
    entry: SettingEntry,
    rawValue: String?,
    deviceSettings: DeviceSettings,
    rowEnabled: Boolean,
    showDivider: Boolean,
    onWrite: (String, String?) -> Unit,
    onWriteKey: (String, String) -> Unit,
    onAction: (String) -> Unit,
) {
    val subtitle = if (rowEnabled) entry.subtitle else "${entry.subtitle}（需先满足前置设置）"
    when (entry.control) {
        SettingControl.Toggle -> {
            val checked = rawValue.equals("true", ignoreCase = true) || rawValue == "1"
            GlassSettingsRow(
                title = entry.title,
                subtitle = subtitle,
                showDivider = showDivider,
                modifier = Modifier.toggleable(
                    value = checked, enabled = rowEnabled, role = Role.Switch,
                    onValueChange = { onWrite(it.toString(), null) },
                ),
                trailing = { GlassSwitch(checked, onCheckedChange = null, enabled = rowEnabled) },
            )
        }
        SettingControl.Choice -> ChoiceSettingRow(entry, rawValue, subtitle, rowEnabled, showDivider, onWrite)
        SettingControl.Action -> GlassSettingsRow(
            title = entry.title,
            subtitle = subtitle,
            showDivider = showDivider,
            trailing = {
                Icon(
                    imageVector = BiliIcons.ChevronRight,
                    contentDescription = null,
                    tint = ExtendedTheme.colors.textSecondary,
                )
            },
            onClick = { onAction(entry.key) },
        )
        SettingControl.Slider -> SliderSettingRow(entry, rawValue, subtitle, rowEnabled, showDivider, onWrite)
        SettingControl.Number -> NumberSettingRow(entry, rawValue, subtitle, rowEnabled, showDivider, onWrite)
        SettingControl.Text -> TextSettingRow(entry, rawValue, subtitle, rowEnabled, showDivider, onWrite)
        SettingControl.TabOrder -> TabOrderSettingRow(entry, deviceSettings, showDivider, onWriteKey)
        SettingControl.HomeTabOrder -> HomeTabOrderSettingRow(entry, deviceSettings, showDivider, onWriteKey)
    }
}

@Composable
private fun ChoiceSettingRow(
    entry: SettingEntry,
    rawValue: String?,
    subtitle: String,
    rowEnabled: Boolean,
    showDivider: Boolean,
    onWrite: (String, String?) -> Unit,
) {
    var expanded by remember(entry.key) { mutableStateOf(false) }
    val colors = ExtendedTheme.colors
    val currentValue = rawValue ?: entry.options.firstOrNull()?.value.orEmpty()
    val label = entry.options.firstOrNull { it.value == currentValue }?.label ?: currentValue.ifBlank { "未设置" }
    GlassSettingsRow(
        title = entry.title,
        subtitle = subtitle,
        showDivider = showDivider,
        onClick = if (rowEnabled) ({ expanded = true }) else null,
        trailing = {
            Box {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        modifier = Modifier.widthIn(max = 128.dp),
                        overflow = TextOverflow.Ellipsis,
                        text = label,
                        style = TextStyles.label,
                        color = if (rowEnabled) colors.textSecondary else colors.textDisabled,
                        maxLines = 1,
                    )
                    Icon(
                        imageVector = BiliIcons.ChevronRight,
                        contentDescription = null,
                        tint = if (rowEnabled) colors.textSecondary else colors.textDisabled,
                        modifier = Modifier.size(20.dp).rotate(90f),
                    )
                }
                GlassDropdownMenu(
                    expanded = expanded && rowEnabled,
                    onDismissRequest = { expanded = false },
                ) {
                    entry.options.forEach { option ->
                        GlassDropdownItem(
                            text = option.label,
                            selected = option.value == currentValue,
                            onClick = {
                                expanded = false
                                onWrite(option.value, null)
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun SliderSettingRow(
    entry: SettingEntry,
    rawValue: String?,
    subtitle: String,
    rowEnabled: Boolean,
    showDivider: Boolean,
    onWrite: (String, String?) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val initial = rawValue?.toFloatOrNull()?.coerceIn(entry.min, entry.max) ?: 1f.coerceIn(entry.min, entry.max)
    var localValue by remember(entry.key, rawValue) { mutableStateOf(initial) }
    val intervals = (((entry.max - entry.min) / entry.step).roundToInt() - 1).coerceAtLeast(0)
    val display = when {
        entry.nullable && rawValue.isNullOrBlank() -> "跟随系统"
        entry.key == PreferenceKeys.DISPLAY_CARD_WIDTH -> {
            val width = localValue.roundToInt()
            if (width <= 0) "自适应" else "$width dp"
        }
        entry.key == PreferenceKeys.PLAYBACK_BUFFER_SECONDS || entry.key == PreferenceKeys.PLAYBACK_LIVE_BUFFER_SECONDS -> {
            val sec = localValue.roundToInt()
            if (sec <= 0) "默认" else "$sec 秒"
        }
        entry.key == PreferenceKeys.FILTER_MIN_LIKE_RATIO ->
            "${localValue.roundToInt()}%"
        entry.key == PreferenceKeys.DANMAKU_OPACITY || entry.key == PreferenceKeys.DANMAKU_SHOW_AREA ->
            "${(localValue * 100f).roundToInt()}%"
        entry.key == PreferenceKeys.DANMAKU_FONT_SCALE ->
            String.format(Locale.US, "%.2fx", localValue)
        entry.key == PreferenceKeys.DANMAKU_SPEED_SECONDS ->
            String.format(Locale.US, "%.1f 秒", localValue)
        entry.step >= 1f -> localValue.roundToInt().toString()
        entry.key == PreferenceKeys.THEME_TEXT_SCALE ->
            String.format(Locale.US, "%.2fx", localValue)
        entry.key.startsWith("playback.") && (entry.key.contains("speed")) ->
            String.format(Locale.US, "%.2fx", localValue)
        else -> String.format(Locale.US, "%.2f", localValue)
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSettingsRow(
            title = entry.title,
            subtitle = if (entry.nullable && !rawValue.isNullOrBlank()) "$subtitle · 当前 $display" else subtitle,
            trailing = {
                if (entry.nullable) {
                    GlassChip(
                        text = "跟随系统",
                        selected = rawValue.isNullOrBlank(),
                        onClick = if (rowEnabled) ({ onWrite("", null) }) else null,
                    )
                } else {
                    Text(text = display, style = TextStyles.caption, color = colors.textSecondary)
                }
            },
        )
        dev.biliglass.designsystem.components.GlassSlider(
            value = localValue,
            onValueChange = { localValue = it },
            enabled = rowEnabled,
            valueRange = entry.min..entry.max,
            steps = intervals,
            onValueChangeFinished = {
                val raw = if (entry.step >= 1f) localValue.roundToInt().toString() else localValue.toString()
                onWrite(raw, null)
            },
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        if (showDivider) {
            Divider(color = colors.divider, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun NumberSettingRow(
    entry: SettingEntry,
    rawValue: String?,
    subtitle: String,
    rowEnabled: Boolean,
    showDivider: Boolean,
    onWrite: (String, String?) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val initial = rawValue?.toIntOrNull()?.coerceIn(entry.min.toInt(), entry.max.toInt())
        ?: entry.min.toInt()
    var text by remember(entry.key, rawValue) { mutableStateOf(initial.toString()) }
    fun step(delta: Int) {
        val current = text.toIntOrNull() ?: initial
        val next = (current + (delta * entry.step.roundToInt())).coerceIn(entry.min.toInt(), entry.max.toInt())
        text = next.toString()
        onWrite(next.toString(), null)
    }
    val isDirty = text != initial.toString()
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSettingsRow(
            title = entry.title,
            subtitle = subtitle,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val current = text.toIntOrNull() ?: initial
                    SettingActionChip("−", enabled = rowEnabled && current > entry.min.toInt()) { step(-1) }
                    SettingActionChip("+", enabled = rowEnabled && current < entry.max.toInt()) { step(1) }
                }
            },
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassInputField(
                value = text,
                onValueChange = { value -> text = value.filter { it.isDigit() || it == '-' }.take(12) },
                modifier = Modifier.weight(1f),
                placeholder = "${entry.min.toInt()} - ${entry.max.toInt()}",
                enabled = rowEnabled,
                containerColor = colors.card,
            )
            GlassButton(
                text = "保存",
                enabled = rowEnabled && isDirty,
                onClick = {
                    val parsed = text.toIntOrNull()
                    if (parsed == null) {
                        text = initial.toString()
                    } else {
                        val clamped = parsed.coerceIn(entry.min.toInt(), entry.max.toInt())
                        text = clamped.toString()
                        onWrite(clamped.toString(), null)
                    }
                },
            )
        }
        if (showDivider) {
            Divider(color = colors.divider, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun TextSettingRow(
    entry: SettingEntry,
    rawValue: String?,
    subtitle: String,
    rowEnabled: Boolean,
    showDivider: Boolean,
    onWrite: (String, String?) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var text by remember(entry.key, rawValue) { mutableStateOf(rawValue.orEmpty()) }
    val isDirty = text != rawValue.orEmpty()
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSettingsRow(title = entry.title, subtitle = subtitle)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlassInputField(
                value = text,
                onValueChange = { text = it.take(2048) },
                enabled = rowEnabled,
                modifier = Modifier.weight(1f),
                placeholder = "输入${entry.title}",
                containerColor = colors.card,
            )
            GlassButton(
                text = "保存",
                enabled = rowEnabled && isDirty,
                onClick = { onWrite(text, "已保存") },
            )
        }
        if (showDivider) {
            Divider(color = colors.divider, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun SettingActionChip(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    GlassChip(
        text = text,
        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .then(if (enabled) Modifier else Modifier.alpha(0.38f).semantics { disabled() }),
        onClick = if (enabled) onClick else null,
    )
}

@Composable
private fun TabOrderSettingRow(
    entry: SettingEntry,
    device: DeviceSettings,
    showDivider: Boolean,
    onWriteKey: (String, String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val order = device.orderedRootTabs().ifEmpty { RootTab.entries }
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSettingsRow(title = entry.title, subtitle = entry.subtitle)
        order.forEachIndexed { index, tab ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = tab.label,
                    style = TextStyles.label,
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                )
                SettingActionChip(
                    text = "上移",
                    enabled = index > 0,
                    onClick = {
                        val next = order.toMutableList().apply { add(index - 1, removeAt(index)) }
                        onWriteKey(entry.key, next.joinToString(",") { it.id })
                    },
                )
                SettingActionChip(
                    text = "下移",
                    enabled = index < order.lastIndex,
                    onClick = {
                        val next = order.toMutableList().apply { add(index + 1, removeAt(index)) }
                        onWriteKey(entry.key, next.joinToString(",") { it.id })
                    },
                )
                GlassSwitch(
                    checked = tab.id !in device.hiddenRootTabs,
                    onCheckedChange = { visible ->
                        val hidden = device.hiddenRootTabs.toMutableSet().apply {
                            if (visible) remove(tab.id) else add(tab.id)
                        }
                        onWriteKey(PreferenceKeys.NAV_HIDDEN_ROOT_TABS, hidden.joinToString(","))
                    },
                )
            }
        }
        if (showDivider) {
            Divider(color = colors.divider, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

@Composable
private fun HomeTabOrderSettingRow(
    entry: SettingEntry,
    device: DeviceSettings,
    showDivider: Boolean,
    onWriteKey: (String, String) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val labels = mapOf(
        "recommend" to "推荐",
        "hot" to "热门",
        "category" to "分区",
        "bangumi" to "番剧",
        "cinema" to "影视",
    )
    val order = device.orderedHomeTabs()
    Column(modifier = Modifier.fillMaxWidth()) {
        GlassSettingsRow(title = entry.title, subtitle = entry.subtitle)
        order.forEachIndexed { index, tabId ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = labels[tabId] ?: tabId,
                    style = TextStyles.label,
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                )
                SettingActionChip(
                    text = "上移",
                    enabled = index > 0,
                    onClick = {
                        val next = order.toMutableList().apply { add(index - 1, removeAt(index)) }
                        onWriteKey(PreferenceKeys.NAV_HOME_TAB_ORDER, next.joinToString(","))
                    },
                )
                SettingActionChip(
                    text = "下移",
                    enabled = index < order.lastIndex,
                    onClick = {
                        val next = order.toMutableList().apply { add(index + 1, removeAt(index)) }
                        onWriteKey(PreferenceKeys.NAV_HOME_TAB_ORDER, next.joinToString(","))
                    },
                )
                GlassSwitch(
                    checked = tabId !in device.hiddenHomeTabs,
                    onCheckedChange = { visible ->
                        val hidden = device.hiddenHomeTabs.toMutableSet().apply {
                            if (visible) remove(tabId) else add(tabId)
                        }
                        onWriteKey(PreferenceKeys.NAV_HIDDEN_HOME_TABS, hidden.joinToString(","))
                    },
                )
            }
        }
        if (showDivider) {
            Divider(color = colors.divider, modifier = Modifier.padding(horizontal = 16.dp))
        }
    }
}

private fun settingsSectionSummary(section: SettingsSection): String = when (section) {
    SettingsSection.Appearance -> "主题、动态取色、半透明与刷新率"
    SettingsSection.Typography -> "字体大小、字重与卡片宽度"
    SettingsSection.Navigation -> "底栏、默认首页与频道排序"
    SettingsSection.Playback -> "画质、倍速、手势与后台播放"
    SettingsSection.Danmaku -> "显示、透明度、字号与滚动时长"
    SettingsSection.Network -> "重试、代理、HTTP/2 与证书"
    SettingsSection.Privacy -> "历史、无痕、推荐与过滤"
    SettingsSection.Storage -> "缓存、归档、WebDAV 与同步"
    SettingsSection.Diagnostics -> "日志、网络测速与关于"
}

private fun settingsOptionLabel(key: String, value: String?): String? {
    val entry = SettingsCatalog.find(key) ?: return value
    return entry.options.firstOrNull { it.value == value }?.label ?: value
}

private fun settingsSectionValueSummary(
    section: SettingsSection,
    values: Map<String, String>?,
    device: DeviceSettings,
    accountSettings: AccountSettings,
): String? = when (section) {
    SettingsSection.Appearance -> settingsOptionLabel(
        PreferenceKeys.THEME_MODE,
        values?.get(PreferenceKeys.THEME_MODE) ?: device.themeMode.toStableKey(),
    )
    SettingsSection.Typography -> {
        val raw = values?.get(PreferenceKeys.THEME_TEXT_SCALE) ?: device.textScale?.toString()
        if (raw.isNullOrBlank()) {
            "跟随系统"
        } else {
            raw.toFloatOrNull()?.let { String.format(Locale.US, "字号 %.2fx", it) } ?: raw
        }
    }
    SettingsSection.Navigation -> {
        val homeId = values?.get(PreferenceKeys.NAV_HOME_TAB) ?: device.homeTabId
        val label = settingsOptionLabel(PreferenceKeys.NAV_HOME_TAB, homeId) ?: "推荐"
        "首页 · $label"
    }
    SettingsSection.Playback -> {
        val quality = values?.get(PreferenceKeys.PLAYBACK_QUALITY) ?: accountSettings.playback.quality.stableKey
        settingsOptionLabel(PreferenceKeys.PLAYBACK_QUALITY, quality)?.let { "${it}画质" }
    }
    SettingsSection.Danmaku -> {
        val enabled = values?.get(PreferenceKeys.DANMAKU_ENABLED)?.equals("true", ignoreCase = true)
            ?: device.danmaku.enabled
        if (enabled) "已开启" else "已关闭"
    }
    SettingsSection.Network -> settingsOptionLabel(
        PreferenceKeys.NETWORK_PROXY_MODE,
        values?.get(PreferenceKeys.NETWORK_PROXY_MODE) ?: device.proxyMode.stableKey,
    )
    SettingsSection.Privacy -> if (values == null) {
        null
    } else {
        val enabledCount = SettingsCatalog.forSection(SettingsSection.Privacy).count { entry ->
            entry.control == SettingControl.Toggle && values[entry.key]?.equals("true", ignoreCase = true) == true
        }
        "已启用 $enabledCount 项"
    }
    SettingsSection.Storage -> {
        val limit = values?.get(PreferenceKeys.STORAGE_CACHE_LIMIT_MB)?.toIntOrNull() ?: device.cacheLimitMb
        "$limit MiB"
    }
    SettingsSection.Diagnostics -> {
        val logging = values?.get(PreferenceKeys.LOGGING_ENABLED)?.equals("true", ignoreCase = true)
            ?: device.loggingEnabled
        if (!logging) {
            "日志已关闭"
        } else {
            settingsOptionLabel(
                PreferenceKeys.LOGGING_LEVEL,
                values?.get(PreferenceKeys.LOGGING_LEVEL) ?: device.logLevel.stableKey,
            )
        }
    }
}
