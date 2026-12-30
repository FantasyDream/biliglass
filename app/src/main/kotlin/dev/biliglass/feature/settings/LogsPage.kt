package dev.biliglass.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.settings.DiagnosticLogEntry
import dev.biliglass.data.settings.DiagnosticRedactor
import dev.biliglass.data.settings.DiagnosticsRepository
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.LogLevel
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LogsPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val entries by DiagnosticsRepository.Shared.entries.collectAsStateWithLifecycle(initialValue = emptyList())
    val device by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    var levelFilter by remember { mutableStateOf(LogLevel.Debug) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var pendingExportText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScopeSafe()
    val formatter = remember { SimpleDateFormat("HH:mm:ss.SSS", Locale.getDefault()) }
    val filtered = entries.filter { it.level.priority() >= levelFilter.priority() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        val text = pendingExportText
        pendingExportText = null
        if (uri == null) {
            status = "已取消导出日志"
            statusError = false
            return@rememberLauncherForActivityResult
        }
        if (text == null) {
            status = "没有可导出的日志"
            statusError = true
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            val errorMessage = try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri)
                        ?: throw IOException("无法打开导出文件")
                    output.use { stream -> stream.write(text.toByteArray(Charsets.UTF_8)) }
                }
                null
            } catch (error: CancellationException) {
                throw error
            } catch (error: IOException) {
                error.message?.takeIf { it.isNotBlank() } ?: "导出日志失败，请重试"
            } catch (_: Throwable) {
                "导出日志失败，请重试"
            }
            val resultMessage = errorMessage ?: "已导出脱敏日志"
            status = resultMessage
            statusError = errorMessage != null
            Toast.makeText(context, resultMessage, Toast.LENGTH_SHORT).show()
        }
    }

    GlassPageScaffold(title = "诊断日志", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsGroup(title = "日志记录") {
                GlassSettingsRow(
                    title = "记录诊断日志",
                    subtitle = "关闭后仍可查看本次运行已有的内存日志；日志仅保存在内存并自动脱敏",
                    trailing = {
                        GlassSwitch(
                            checked = device.loggingEnabled,
                            onCheckedChange = { enabled ->
                                scope.launch {
                                    runCatching {
                                        app.preferencesStore.applyArchiveSnapshot(
                                            "anon",
                                            mapOf(PreferenceKeys.LOGGING_ENABLED to enabled.toString()),
                                        )
                                    }.onFailure {
                                        status = "保存失败"
                                        statusError = true
                                    }
                                }
                            },
                        )
                    },
                )
            }
            if (!device.loggingEnabled) {
                StatusBanner(
                    "日志记录当前已关闭；下面显示的是本次进程内存中的历史日志。",
                    containerColor = ExtendedTheme.colors.inset,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LogLevel.entries.forEach { level ->
                    GlassChip(
                        text = if (level == LogLevel.Debug) "全部" else level.label,
                        selected = levelFilter == level,
                        onClick = { levelFilter = level },
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassButton(
                    text = "复制已脱敏日志",
                    prominent = true,
                    enabled = filtered.isNotEmpty(),
                    onClick = {
                        val text = buildSanitizedLogText(filtered, formatter)
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("BiliGlass 日志", text))
                            Toast.makeText(context, "已复制脱敏日志", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(context, "剪贴板不可用", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                GlassButton(
                    text = "导出脱敏日志",
                    prominent = false,
                    enabled = filtered.isNotEmpty(),
                    onClick = {
                        pendingExportText = buildSanitizedLogText(filtered, formatter)
                        runCatching {
                            exportLauncher.launch("biliglass-logs-${System.currentTimeMillis()}.txt")
                        }.onFailure {
                            pendingExportText = null
                            status = "无法打开文件选择器"
                            statusError = true
                        }
                    },
                )
                GlassButton(
                    text = "清空",
                    prominent = false,
                    enabled = entries.isNotEmpty(),
                    onClick = {
                        DiagnosticsRepository.Shared.clear()
                        status = "已清空内存日志"
                        statusError = false
                    },
                )
            }
            status?.let { StatusBanner(it, isError = statusError, containerColor = ExtendedTheme.colors.inset) }
            if (filtered.isEmpty()) {
                EmptyStateCard(
                    title = "暂无日志",
                    message = "网络、归档与设置等操作产生的脱敏诊断信息会显示在这里。",
                    containerColor = ExtendedTheme.colors.inset,
                )
            } else {
                SettingsGroup {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        filtered.asReversed().forEach { entry ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = formatter.format(Date(entry.timestampMillis)),
                                        style = TextStyles.footnote,
                                        color = ExtendedTheme.colors.textSecondary,
                                    )
                                    Text(
                                        text = "${entry.level.label} · ${entry.tag}",
                                        style = TextStyles.footnote,
                                        color = when (entry.level) {
                                            LogLevel.Error -> ExtendedTheme.colors.warning
                                            LogLevel.Warn -> ExtendedTheme.colors.warning
                                            else -> ExtendedTheme.colors.accent
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Text(
                                    text = entry.message,
                                    style = TextStyles.footnote.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                    color = ExtendedTheme.colors.text,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberCoroutineScopeSafe() = androidx.compose.runtime.rememberCoroutineScope()

private fun LogLevel.priority(): Int = when (this) {
    LogLevel.Error -> 3
    LogLevel.Warn -> 2
    LogLevel.Info -> 1
    LogLevel.Debug -> 0
}

private fun buildSanitizedLogText(entries: List<DiagnosticLogEntry>, formatter: SimpleDateFormat): String =
    DiagnosticRedactor.sanitize(
        entries.joinToString("\n") { entry ->
            "${formatter.format(Date(entry.timestampMillis))} ${entry.level.label}/${entry.tag}: ${entry.message}"
        },
    )
