package dev.biliglass.feature.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.BuildConfig
import dev.biliglass.data.archive.ArchiveAccountMetadata
import dev.biliglass.data.archive.ArchiveConflict
import dev.biliglass.data.archive.ArchiveConflictChoice
import dev.biliglass.data.archive.ArchiveImportResult
import dev.biliglass.data.archive.ArchiveInspectResult
import dev.biliglass.data.archive.ArchivePreview
import dev.biliglass.data.archive.SETTINGS_ARCHIVE_MAX_TOTAL_BYTES
import dev.biliglass.data.archive.SettingsArchive
import dev.biliglass.data.archive.WebDavClient
import dev.biliglass.data.archive.WebDavConfig
import dev.biliglass.data.archive.WebDavConfigStore
import dev.biliglass.data.archive.WebDavResult
import dev.biliglass.data.archive.WebDavResource
import dev.biliglass.data.archive.sha256Hex
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AndroidKeystoreCredentialCipher
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ArchiveSettingsTab(val label: String) {
    Export("导出"),
    Import("导入"),
    WebDav("WebDAV"),
}

@Composable
fun ArchiveSettingsPage(
    modifier: Modifier = Modifier,
    initialTab: ArchiveSettingsTab = ArchiveSettingsTab.Export,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val preferences = app.preferencesStore
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val mainId = sessions[AccountRole.Main]?.accountId
    val owner = CachePolicy.accountOwner(mainId)
    val archive = remember { SettingsArchive() }
    val configStore = remember {
        WebDavConfigStore(
            file = File(context.filesDir, "webdav/config.enc"),
            cipher = AndroidKeystoreCredentialCipher(alias = "biliglass.webdav.v1"),
        )
    }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(initialTab) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var exportUri by remember { mutableStateOf<Uri?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var pendingPreview by remember { mutableStateOf<ArchivePreview?>(null) }
    val conflictChoices = remember { mutableStateMapOf<String, ArchiveConflictChoice>() }

    var baseUrl by remember { mutableStateOf("") }
    var remotePath by remember { mutableStateOf("BiliGlass/settings.zip") }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var lastEtag by remember { mutableStateOf<String?>(null) }
    var lastUploadHash by remember { mutableStateOf<String?>(null) }
    var pendingUploadBytes by remember { mutableStateOf<ByteArray?>(null) }
    var uploadConflict by remember { mutableStateOf<WebDavResource?>(null) }

    fun showStatus(message: String, error: Boolean = false) {
        status = message
        statusError = error
    }

    fun webDavConfig(): WebDavConfig = WebDavConfig(
        baseUrl = baseUrl.trim(),
        remotePath = remotePath.trim().ifEmpty { "BiliGlass/settings.zip" },
        username = username.trim(),
        password = password,
        lastEtag = lastEtag,
        lastUploadHash = lastUploadHash,
    )

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri -> exportUri = uri }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> importUri = uri }

    LaunchedEffect(Unit) {
        val loaded = runCatching { configStore.load() }.getOrNull()
        if (loaded != null) {
            baseUrl = loaded.baseUrl
            remotePath = loaded.remotePath
            username = loaded.username
            password = loaded.password
            lastEtag = loaded.lastEtag
            lastUploadHash = loaded.lastUploadHash
        }
    }

    LaunchedEffect(exportUri) {
        val uri = exportUri ?: return@LaunchedEffect
        exportUri = null
        busy = true
        try {
            val bytes = withContext(Dispatchers.IO) { buildExportBytes(context, preferences, owner) }
            withContext(Dispatchers.IO) {
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IOException("无法打开导出文件")
            }
            showStatus("已导出设置归档（${bytes.size / 1024} KiB）；不包含账号凭据、Cookie、Token 与 WebDAV 密码")
        } catch (_: Throwable) {
            showStatus("导出失败，请检查存储权限后重试", error = true)
        } finally {
            busy = false
        }
    }

    LaunchedEffect(importUri) {
        val uri = importUri ?: return@LaunchedEffect
        importUri = null
        busy = true
        try {
            val bytes = withContext(Dispatchers.IO) { readUriBytesAuthorsized(context, uri) }
            when (val inspected = archive.inspect(bytes)) {
                is ArchiveInspectResult.Rejected -> showStatus(inspected.message, error = true)
                is ArchiveInspectResult.Success -> {
                    val local = preferences.exportArchiveSnapshot(owner)
                    pendingPreview = archive.preview(inspected.archive, local)
                    conflictChoices.clear()
                    tab = ArchiveSettingsTab.Import
                    showStatus("归档校验通过，请检查冲突项后选择导入方式")
                }
            }
        } catch (_: Throwable) {
            showStatus("无法读取归档文件", error = true)
        } finally {
            busy = false
        }
    }

    GlassPageScaffold(title = "归档与 WebDAV", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ArchiveTabSelector(
                current = tab,
                onSelect = { tab = it },
            )
            status?.let {
                StatusBanner(it, isError = statusError, containerColor = ExtendedTheme.colors.inset)
            }
            when (tab) {
                ArchiveSettingsTab.Export -> ExportTabContent(
                    busy = busy,
                    onExport = {
                        exportLauncher.launch("biliglass-settings-${System.currentTimeMillis()}.zip")
                    },
                )
                ArchiveSettingsTab.Import -> ImportTabContent(
                    preview = pendingPreview,
                    choices = conflictChoices,
                    busy = busy,
                    onPickArchive = {
                        importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
                    },
                    onChoose = { key, choice -> conflictChoices[key] = choice },
                    onDiscardPreview = {
                        pendingPreview = null
                        conflictChoices.clear()
                        showStatus("已取消本次导入预览")
                    },
                    onApply = {
                        val preview = pendingPreview
                        if (preview != null && !busy) {
                            busy = true
                            scope.launch {
                                val result = archive.import(
                                    preferencesStore = preferences,
                                    owner = owner,
                                    archive = preview.archive,
                                    choices = conflictChoices.toMap(),
                                    defaultChoice = ArchiveConflictChoice.KeepLocal,
                                    commitFont = { name, bytes ->
                                        withContext(Dispatchers.IO) { commitFontFile(context, name, bytes) }
                                    },
                                )
                                when (result) {
                                    is ArchiveImportResult.Success -> {
                                        pendingPreview = null
                                        conflictChoices.clear()
                                        val rejectedCount = result.report.rejected.size
                                        showStatus(
                                            "导入完成：应用 ${result.report.appliedKeys.size} 项，保留本地 ${result.conflictsKeptLocal.size} 项" +
                                                if (result.fontApplied) "，字体已更新" else "",
                                            error = rejectedCount > 0,
                                        )
                                    }
                                    is ArchiveImportResult.Rejected -> showStatus(result.message, error = true)
                                    is ArchiveImportResult.Failed -> showStatus(result.message, error = true)
                                }
                                busy = false
                            }
                        }
                    },
                )
                ArchiveSettingsTab.WebDav -> WebDavTabContent(
                    baseUrl = baseUrl,
                    remotePath = remotePath,
                    username = username,
                    password = password,
                    busy = busy,
                    uploadConflict = uploadConflict,
                    onBaseUrlChange = { baseUrl = it.take(2048) },
                    onRemotePathChange = { remotePath = it.take(512) },
                    onUsernameChange = { username = it.take(256) },
                    onPasswordChange = { password = it.take(512) },
                    onSaveConfig = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                val saved = runCatching { configStore.save(webDavConfig()) }.isSuccess
                                showStatus(
                                    if (saved) "WebDAV 配置已加密保存；密码不会以明文落盘" else "保存 WebDAV 配置失败",
                                    error = !saved,
                                )
                                busy = false
                            }
                        }
                    },
                    onTestConnection = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                val client = WebDavClient(webDavConfig())
                                when (val result = client.testConnection()) {
                                    is WebDavResult.Success -> showStatus("WebDAV 连接成功")
                                    is WebDavResult.Unauthorized -> showStatus(result.message, error = true)
                                    is WebDavResult.Failure -> showStatus(result.message, error = true)
                                    is WebDavResult.NotFound -> showStatus(result.message, error = true)
                                    is WebDavResult.Conflict -> showStatus(result.message, error = true)
                                }
                                busy = false
                            }
                        }
                    },
                    onUpload = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                val bytes = withContext(Dispatchers.IO) { buildExportBytes(context, preferences, owner) }
                                val config = webDavConfig()
                                val saved = runCatching { configStore.save(config) }.isSuccess
                                if (!saved) {
                                    showStatus("无法加密保存 WebDAV 配置，已取消上传", error = true)
                                    busy = false
                                } else {
                                    val client = WebDavClient(config)
                                    when (val result = client.upload(bytes, config.remotePath, overwrite = false)) {
                                        is WebDavResult.Success -> {
                                            lastEtag = result.value.etag
                                            lastUploadHash = sha256Hex(bytes)
                                            uploadConflict = null
                                            pendingUploadBytes = null
                                            runCatching {
                                                configStore.save(
                                                    config.copy(lastEtag = lastEtag, lastUploadHash = lastUploadHash),
                                                )
                                            }
                                            showStatus("已上传到 WebDAV：${result.value.href}（SHA-256 ${lastUploadHash?.take(12)}…）")
                                        }
                                        is WebDavResult.Conflict -> {
                                            uploadConflict = result.remote
                                            pendingUploadBytes = bytes
                                            showStatus("检测到远端已有文件；请确认是否覆盖上传", error = true)
                                        }
                                        is WebDavResult.Failure -> showStatus(result.message, error = true)
                                        is WebDavResult.Unauthorized -> showStatus(result.message, error = true)
                                        is WebDavResult.NotFound -> showStatus(result.message, error = true)
                                    }
                                    busy = false
                                }
                            }
                        }
                    },
                    onConfirmOverwrite = {
                        val bytes = pendingUploadBytes
                        if (bytes != null && !busy) {
                            busy = true
                            scope.launch {
                                val config = webDavConfig()
                                val seen = uploadConflict
                                val result = WebDavClient(config).upload(
                                    bytes = bytes,
                                    remotePath = config.remotePath,
                                    overwrite = true,
                                    expectedEtag = seen?.etag,
                                    expectedLastModified = if (seen?.etag == null) seen?.lastModified else null,
                                )
                                when (result) {
                                    is WebDavResult.Success -> {
                                        lastEtag = result.value.etag
                                        lastUploadHash = sha256Hex(bytes)
                                        uploadConflict = null
                                        pendingUploadBytes = null
                                        runCatching {
                                            configStore.save(
                                                config.copy(lastEtag = lastEtag, lastUploadHash = lastUploadHash),
                                            )
                                        }
                                        showStatus("已覆盖上传到 WebDAV：${result.value.href}（ETag ${lastEtag ?: "无"}）")
                                    }
                                    is WebDavResult.Conflict -> {
                                        uploadConflict = result.remote
                                        showStatus("上传期间远端再次变化，请重新确认覆盖", error = true)
                                    }
                                    is WebDavResult.Failure -> showStatus(result.message, error = true)
                                    is WebDavResult.Unauthorized -> showStatus(result.message, error = true)
                                    is WebDavResult.NotFound -> showStatus(result.message, error = true)
                                }
                                busy = false
                            }
                        }
                    },
                    onCancelOverwrite = {
                        uploadConflict = null
                        pendingUploadBytes = null
                        showStatus("已取消覆盖上传，远端文件保持不变")
                    },
                    onDownload = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                val config = webDavConfig()
                                when (val result = WebDavClient(config).download(config.remotePath)) {
                                    is WebDavResult.Success -> {
                                        val bytes = result.value.bytes
                                        val digest = result.value.sha256
                                        when (val inspected = archive.inspect(bytes)) {
                                            is ArchiveInspectResult.Rejected -> showStatus(inspected.message, error = true)
                                            is ArchiveInspectResult.Success -> {
                                                val local = preferences.exportArchiveSnapshot(owner)
                                                pendingPreview = archive.preview(inspected.archive, local)
                                                conflictChoices.clear()
                                                tab = ArchiveSettingsTab.Import
                                                val remoteChanged = !config.lastUploadHash.isNullOrBlank() &&
                                                    !config.lastUploadHash.equals(digest, ignoreCase = true)
                                                val suffix = if (remoteChanged) "；远端摘要与本地上次上传不同，已按新归档预览" else ""
                                                showStatus(
                                                    "已下载并校验远端归档（ETag ${result.value.resource.etag ?: "无"} · " +
                                                        "SHA-256 ${digest.take(12)}…）$suffix，请检查冲突后导入",
                                                    error = remoteChanged,
                                                )
                                            }
                                        }
                                    }
                                    is WebDavResult.NotFound -> showStatus(result.message, error = true)
                                    is WebDavResult.Unauthorized -> showStatus(result.message, error = true)
                                    is WebDavResult.Failure -> showStatus(result.message, error = true)
                                    is WebDavResult.Conflict -> showStatus(result.message, error = true)
                                }
                                busy = false
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun ArchiveTabSelector(
    current: ArchiveSettingsTab,
    onSelect: (ArchiveSettingsTab) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Corners.full)
            .background(colors.inset)
            .selectableGroup()
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ArchiveSettingsTab.entries.forEach { item ->
            val selected = item == current
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Dimens.MinTouchTarget)
                    .clip(Corners.full)
                    .background(if (selected) colors.emphasis else Color.Transparent, Corners.full)
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(item) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.label,
                    style = TextStyles.label,
                    color = if (selected) colors.onEmphasis else colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ExportTabContent(
    busy: Boolean,
    onExport: () -> Unit,
) {
    SettingsGroup(title = "导出设置归档") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("导出内容", style = TextStyles.title, color = ExtendedTheme.colors.text)
            Text(
                "将设置、黑名单、搜索历史和本地评论打包为 ZIP，可附带自定义字体。账号信息会脱敏，不包含登录凭据和 WebDAV 密码。",
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
            )
            GlassButton(
                text = if (busy) "处理中…" else "导出到文件",
                enabled = !busy,
                onClick = onExport,
            )
        }
    }
    SettingsGroup(title = "安全限制") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("• 展开总量上限 64 MiB，单文件上限 16 MiB", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
            Text("• 拒绝绝对路径、.. 穿越、重复条目与未知文件", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
            Text("• 导入前检查格式和版本，失败时恢复原设置", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
        }
    }
}

@Composable
private fun ImportTabContent(
    preview: ArchivePreview?,
    choices: Map<String, ArchiveConflictChoice>,
    busy: Boolean,
    onPickArchive: () -> Unit,
    onChoose: (String, ArchiveConflictChoice) -> Unit,
    onDiscardPreview: () -> Unit,
    onApply: () -> Unit,
) {
    SettingsGroup(title = "导入设置归档") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "选择 BiliGlass ZIP 归档进行校验。校验成功后会列出与本地设置不一致的冲突项，由你逐项选择保留本地或覆盖。",
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
            )
            GlassButton(
                text = "选择归档文件",
                enabled = !busy,
                onClick = onPickArchive,
            )
        }
    }
    if (preview == null) {
        EmptyStateCard(
            title = "尚未选择归档",
            message = "导入前不会修改任何本地设置。",
            containerColor = ExtendedTheme.colors.inset,
        )
    } else {
        val meta = preview.archive.meta
        SettingsGroup(title = "归档预览") {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text("版本 ${meta.version} · schema ${meta.schema}", style = TextStyles.label, color = ExtendedTheme.colors.text)
                Text(
                    "导出时间：${formatArchiveTime(meta.time)}" + if (meta.appVersion.isNotBlank()) " · 应用 ${meta.appVersion}" else "",
                    style = TextStyles.caption,
                    color = ExtendedTheme.colors.textSecondary,
                )
                Text(
                    "设置 ${preview.archive.snapshot.values.size} 项 · 冲突 ${preview.conflicts.size} 项" +
                        if (preview.archive.fontName != null) " · 字体 ${preview.archive.fontName}" else "",
                    style = TextStyles.caption,
                    color = ExtendedTheme.colors.textSecondary,
                )
                preview.archive.accountMetadata?.let { account ->
                    Text(account.note, style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                }
            }
        }
        if (preview.conflicts.isNotEmpty()) {
            SettingsGroup(title = "冲突项（默认保留本地）") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    preview.conflicts.forEach { conflict ->
                        ConflictChoiceCard(
                            conflict = conflict,
                            selected = choices[conflict.key] ?: ArchiveConflictChoice.KeepLocal,
                            onSelect = { onChoose(conflict.key, it) },
                        )
                    }
                }
            }
        } else {
            StatusBanner(
                "没有发现冲突项，将直接应用归档设置",
                containerColor = ExtendedTheme.colors.inset,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlassButton(
                text = if (busy) "正在应用…" else "应用导入",
                enabled = !busy,
                onClick = onApply,
            )
            GlassButton(
                text = "放弃预览",
                prominent = false,
                enabled = !busy,
                onClick = onDiscardPreview,
            )
        }
    }
}

@Composable
private fun ConflictChoiceCard(
    conflict: ArchiveConflict,
    selected: ArchiveConflictChoice,
    onSelect: (ArchiveConflictChoice) -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(conflict.title, style = TextStyles.label, color = ExtendedTheme.colors.text)
            Text("键：${conflict.key}", style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
            Text("本地：${conflict.localSummary}", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
            Text("归档：${conflict.archiveSummary}", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip(
                    text = "保留本地",
                    selected = selected == ArchiveConflictChoice.KeepLocal,
                    onClick = { onSelect(ArchiveConflictChoice.KeepLocal) },
                )
                GlassChip(
                    text = "使用归档",
                    selected = selected == ArchiveConflictChoice.Overwrite,
                    onClick = { onSelect(ArchiveConflictChoice.Overwrite) },
                )
            }
        }
    }
}

@Composable
private fun WebDavTabContent(
    baseUrl: String,
    remotePath: String,
    username: String,
    password: String,
    busy: Boolean,
    uploadConflict: WebDavResource?,
    onBaseUrlChange: (String) -> Unit,
    onRemotePathChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSaveConfig: () -> Unit,
    onTestConnection: () -> Unit,
    onUpload: () -> Unit,
    onConfirmOverwrite: () -> Unit,
    onCancelOverwrite: () -> Unit,
    onDownload: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    SettingsGroup(title = "WebDAV 配置") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlassInputField(
                value = baseUrl,
                onValueChange = onBaseUrlChange,
                label = "服务器地址",
                placeholder = "https://dav.example.com/dav/",
                modifier = Modifier.fillMaxWidth(),
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
                containerColor = colors.card,
            )
            GlassInputField(
                value = remotePath,
                onValueChange = onRemotePathChange,
                label = "远端文件路径",
                placeholder = "BiliGlass/settings.zip",
                modifier = Modifier.fillMaxWidth(),
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Next,
                containerColor = colors.card,
            )
            GlassInputField(
                value = username,
                onValueChange = onUsernameChange,
                label = "用户名（可选）",
                placeholder = "可留空（无认证服务器）",
                modifier = Modifier.fillMaxWidth(),
                imeAction = ImeAction.Next,
                containerColor = colors.card,
            )
            SecretInputField(
                value = password,
                onValueChange = onPasswordChange,
                label = "密码 / 应用专用密码",
                placeholder = "使用 Android Keystore 加密保存",
                modifier = Modifier.fillMaxWidth(),
                containerColor = colors.card,
            )
            Text(
                "账号和密码仅在本机加密保存，不写入归档或日志。验证信息只会发送到上方填写的服务器。",
                style = TextStyles.footnote,
                color = colors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(text = "保存配置", prominent = false, enabled = !busy, onClick = onSaveConfig)
                GlassButton(text = "测试连接", enabled = !busy, onClick = onTestConnection)
            }
        }
    }
    SettingsGroup(title = "同步操作") {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "覆盖远端文件前会请你确认。下载后先检查文件，再预览与本地设置的差异。",
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassButton(text = "上传当前设置", enabled = !busy, onClick = onUpload)
                GlassButton(text = "下载并预览", prominent = false, enabled = !busy, onClick = onDownload)
            }
            if (uploadConflict != null) {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text("远端文件冲突", style = TextStyles.label, color = ExtendedTheme.colors.warning)
                        Text("路径：${uploadConflict.href}", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                        Text("ETag：${uploadConflict.etag ?: "无"}", style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                        Text("Last-Modified：${uploadConflict.lastModified ?: "无"}", style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassButton(text = "确认覆盖上传", enabled = !busy, onClick = onConfirmOverwrite)
                            GlassButton(text = "取消", prominent = false, enabled = !busy, onClick = onCancelOverwrite)
                        }
                    }
                }
            }
        }
    }
}

private suspend fun buildExportBytes(
    context: Context,
    preferences: dev.biliglass.data.storage.PreferencesStore,
    owner: String,
): ByteArray {
    val snapshot = preferences.exportArchiveSnapshot(owner)
    val font = snapshot.customFontFamily.takeIf { it.isNotBlank() }?.let { name ->
        val safeName = name.substringAfterLast('/').substringAfterLast('\\')
        val file = File(File(context.filesDir, "fonts"), safeName)
        if (file.isFile && file.length() in 1L..(16L * 1024L * 1024L)) {
            runCatching { safeName to file.readBytes() }.getOrNull()
        } else {
            null
        }
    }
    return SettingsArchive().export(
        snapshot = snapshot,
        appVersion = BuildConfig.VERSION_NAME,
        accountMetadata = ArchiveAccountMetadata(redacted = true, mainAccountPresent = owner != "anon"),
        fontName = font?.first,
        fontBytes = font?.second,
        redactAccountMetadata = true,
    )
}

private fun commitFontFile(context: Context, name: String, bytes: ByteArray) {
    val safeName = name.substringAfterLast('/').substringAfterLast('\\')
    if (safeName.isEmpty() || safeName.startsWith('.') || safeName.contains("..") ||
        !Regex("[A-Za-z0-9._-]{1,96}").matches(safeName)
    ) {
        throw IOException("字体名称无效")
    }
    val dir = File(context.filesDir, "fonts").apply { mkdirs() }
    val target = File(dir, safeName)
    val temp = File(dir, "$safeName.import.tmp")
    val backup = File(dir, "$safeName.rollback.tmp")
    if (backup.exists()) backup.delete()
    val hadExisting = target.exists()
    if (hadExisting && !target.renameTo(backup)) {
        throw IOException("无法备份现有字体文件")
    }
    try {
        temp.writeBytes(bytes)
        if (!temp.renameTo(target)) {
            target.delete()
            if (!temp.renameTo(target)) {
                throw IOException("无法替换字体文件")
            }
        }
        backup.delete()
    } catch (error: Throwable) {
        runCatching { target.delete() }
        if (hadExisting && backup.exists()) {
            runCatching { backup.renameTo(target) }
        }
        temp.delete()
        throw error
    }
}

private fun readUriBytesAuthorsized(context: Context, uri: Uri): ByteArray {
    val maxBytes = SETTINGS_ARCHIVE_MAX_TOTAL_BYTES + 1024L * 1024L
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法打开归档")
    input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("归档文件超过大小上限")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}

private fun formatArchiveTime(millis: Long): String = runCatching {
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}.getOrDefault(millis.toString())
