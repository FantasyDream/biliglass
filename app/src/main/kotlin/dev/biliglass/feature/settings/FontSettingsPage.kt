package dev.biliglass.feature.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.settings.FontImportResult
import dev.biliglass.data.settings.FontLibrary
import dev.biliglass.data.storage.CachePolicy
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

private val FONT_MIME_TYPES = arrayOf(
    "font/ttf",
    "font/otf",
    "font/collection",
    "application/x-font-ttf",
    "application/x-font-opentype",
    "application/octet-stream",
    "*/*",
)

@Composable
fun FontSettingsPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val preferences = app.preferencesStore
    val device by preferences.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val owner = CachePolicy.accountOwner(sessions[AccountRole.Main]?.accountId)
    val selected = device.customFontFamily.trim()
    val fontLibrary = remember(context) { FontLibrary(File(context.filesDir, "fonts")) }
    val scope = rememberCoroutineScope()
    val colors = ExtendedTheme.colors
    var fonts by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var confirmDeleteName by remember { mutableStateOf<String?>(null) }
    var selectedMissing by remember { mutableStateOf(false) }

    fun showStatus(message: String, error: Boolean = false) {
        status = message
        statusError = error
    }

    suspend fun refreshFonts(): Boolean = try {
        fonts = withContext(Dispatchers.IO) { fontLibrary.listFonts() }
        true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        false
    }

    suspend fun writeSelection(name: String): String? {
        val report = try {
            preferences.applyArchiveSnapshot(owner, mapOf(PreferenceKeys.FONT_CUSTOM_FAMILY to name))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            return "保存字体设置失败"
        }
        return if (report.rejected.isEmpty()) null else {
            report.rejected.values.firstOrNull() ?: "无法保存字体设置"
        }
    }

    fun selectFont(name: String) {
        if (busy || name == selected) return
        scope.launch {
            busy = true
            try {
                val error = writeSelection(name)
                if (error == null) {
                    showStatus(if (name.isEmpty()) "已恢复默认字体" else "已设为当前字体：$name")
                } else {
                    showStatus(error, error = true)
                }
            } finally {
                busy = false
            }
        }
    }

    fun deleteFont(fontName: String) {
        if (busy) return
        val wasSelected = selected == fontName
        scope.launch {
            busy = true
            try {
                val removed = withContext(Dispatchers.IO) { fontLibrary.deleteFont(fontName) }
                if (!removed) {
                    showStatus("删除字体失败", error = true)
                    return@launch
                }
                val clearError = if (wasSelected) writeSelection("") else null
                val refreshed = refreshFonts()
                status = when {
                    clearError != null -> "已删除字体，但恢复默认字体失败：$clearError"
                    !refreshed -> "已删除字体，但刷新字体列表失败"
                    wasSelected -> "已删除字体并恢复默认字体"
                    else -> "已删除字体：$fontName"
                }
                statusError = clearError != null || !refreshed
            } finally {
                busy = false
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) {
            showStatus("已取消导入字体")
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            busy = true
            try {
                val result = try {
                    withContext(Dispatchers.IO) {
                        val name = queryFontDisplayName(context, uri)
                            ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')
                            ?: "font.ttf"
                        val input = context.contentResolver.openInputStream(uri)
                            ?: throw IOException("无法打开所选字体文件")
                        input.use { stream -> fontLibrary.importFont(name, stream) }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: IOException) {
                    FontImportResult.Failure(error.message?.takeIf { it.isNotBlank() } ?: "读取字体文件失败")
                } catch (_: Throwable) {
                    FontImportResult.Failure("读取字体文件失败")
                }
                when (result) {
                    is FontImportResult.Success -> {
                        val refreshed = refreshFonts()
                        showStatus(
                            when {
                                !refreshed -> "字体已导入，但刷新字体列表失败"
                                result.replaced -> "已替换字体 ${result.fileName}"
                                else -> "已导入字体 ${result.fileName}，点击列表即可使用"
                            },
                            error = !refreshed,
                        )
                    }
                    is FontImportResult.Failure -> showStatus(result.message, error = true)
                }
            } finally {
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        val refreshed = refreshFonts()
        loading = false
        if (!refreshed) showStatus("读取字体列表失败", error = true)
    }

    LaunchedEffect(selected, fonts) {
        selectedMissing = if (selected.isBlank()) {
            false
        } else {
            withContext(Dispatchers.IO) { !fontLibrary.selectedFontExists(selected) }
        }
    }

    GlassPageScaffold(title = "字体管理", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsGroup(title = "当前字体") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = if (selected.isBlank()) "正在使用系统默认字体" else "当前字体：$selected",
                        style = TextStyles.bodyCompact,
                        color = colors.text,
                    )
                    Text(
                        text = "仅支持 TTF、OTF、TTC，单个文件最大 ${FontLibrary.MAX_FONT_BYTES / (1024L * 1024L)} MiB。",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassButton(
                            text = if (busy) "处理中…" else "从文件导入",
                            enabled = !busy,
                            onClick = {
                                runCatching { importLauncher.launch(FONT_MIME_TYPES) }.onFailure {
                                    showStatus("无法打开文件选择器", error = true)
                                }
                            },
                        )
                        if (selected.isNotBlank()) {
                            GlassButton(
                                text = "恢复默认",
                                prominent = false,
                                enabled = !busy,
                                onClick = { selectFont("") },
                            )
                        }
                    }
                    if (!loading && selected.isNotBlank() && selectedMissing) {
                        Text(
                            text = "当前选择的字体文件不存在或已损坏，将回退到系统默认字体。",
                            style = TextStyles.caption,
                            color = colors.warning,
                        )
                    }
                }
            }
            status?.let {
                StatusBanner(it, isError = statusError, containerColor = colors.inset)
            }
            if (loading) {
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = colors.accent)
                }
            } else if (fonts.isEmpty()) {
                EmptyStateCard(
                    title = "暂无自定义字体",
                    message = "从设备选择 TTF、OTF 或 TTC 字体导入后，可在此选择和删除。",
                    containerColor = colors.inset,
                )
            } else {
                SettingsGroup(title = "已导入字体（${fonts.size}）") {
                    fonts.forEachIndexed { index, file ->
                        val isCurrent = file.name == selected
                        GlassSettingsRow(
                            title = file.name,
                            subtitle = buildString {
                                append(formatFontSize(file.length()))
                                append(if (isCurrent) " · 当前使用" else " · 点击设为当前字体")
                            },
                            showDivider = index != fonts.lastIndex,
                            onClick = if (busy || isCurrent) null else { { selectFont(file.name) } },
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (isCurrent) {
                                        Text(
                                            text = "当前",
                                            style = TextStyles.footnote,
                                            color = colors.accent,
                                        )
                                    }
                                    GlassTextButton(
                                        text = "删除",
                                        color = colors.warning,
                                        onClick = { confirmDeleteName = file.name },
                                        enabled = !busy,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    confirmDeleteName?.let { fontName ->
        GlassConfirmDialog(
            title = "删除字体",
            message = "将删除本地字体文件“$fontName”" +
                if (selected == fontName) "，并恢复系统默认字体。" else "。",
            confirmText = "删除",
            onConfirm = {
                confirmDeleteName = null
                deleteFont(fontName)
            },
            onDismiss = { if (!busy) confirmDeleteName = null },
            destructive = true,
            confirmEnabled = !busy,
        )
    }
}

private fun queryFontDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
    }
}.getOrNull()?.takeIf { it.isNotBlank() }

private fun formatFontSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MiB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.1f KiB", bytes / 1024.0)
    else -> "$bytes B"
}
