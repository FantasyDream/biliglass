package dev.biliglass.feature.video.player

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.biliglass.data.playback.SubtitleCue
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStreamWriter

/**
 * Subtitle export controls shared by the more-options subtitle panel. The system document picker
 * handles destination selection, so no broad storage permission or manifest provider is required.
 */
@Composable
internal fun SubtitleExportSection(
    cues: List<SubtitleCue>,
    translatedCues: List<SubtitleCue>?,
    title: String?,
    language: String?,
    includeTranslationsDefault: Boolean,
) {
    val palette = playerPanelPalette()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val allPrepared = remember(cues, translatedCues) {
        SubtitleExportEncoder.prepareCues(
            cues = cues,
            translatedCues = translatedCues,
            includeTranslations = true,
        )
    }
    val hasTranslations = allPrepared.any { !it.translatedText.isNullOrBlank() }
    var selectedFormat by remember { mutableStateOf(SubtitleExportFormat.SRT) }
    var includeTranslations by remember(hasTranslations) {
        mutableStateOf(hasTranslations && includeTranslationsDefault)
    }
    var exportMessage by remember { mutableStateOf<String?>(null) }

    val handleResult: (Uri?, SubtitleExportFormat) -> Unit = { uri, format ->
        if (uri != null) {
            val document = SubtitleExportEncoder.createDocument(
                cues = cues,
                format = format,
                translatedCues = translatedCues,
                includeTranslations = includeTranslations && hasTranslations,
                title = title,
                language = language,
            )
            exportMessage = "正在导出 " + document.fileName + "…"
            scope.launch {
                exportMessage = withContext(Dispatchers.IO) {
                    writeSubtitleDocument(context, uri, document)
                }
            }
        }
    }

    val srtLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(SubtitleExportFormat.SRT.mimeType),
    ) { uri -> handleResult(uri, SubtitleExportFormat.SRT) }
    val assLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(SubtitleExportFormat.ASS.mimeType),
    ) { uri -> handleResult(uri, SubtitleExportFormat.ASS) }
    val vttLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(SubtitleExportFormat.VTT.mimeType),
    ) { uri -> handleResult(uri, SubtitleExportFormat.VTT) }
    val jsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(SubtitleExportFormat.JSON.mimeType),
    ) { uri -> handleResult(uri, SubtitleExportFormat.JSON) }

    val exportableCount = allPrepared.size

    PlayerSettingsSection(
        title = "导出字幕",
        description = "将当前已加载字幕保存为 SRT、ASS、VTT 或 JSON 文件",
        content = {
            PlayerPanelChoiceGrid(
                options = SubtitleExportFormat.entries.map { format ->
                    PlayerPanelTextOption(
                        label = format.label,
                        selected = selectedFormat == format,
                    )
                },
                columns = 4,
                onSelect = { index ->
                    selectedFormat = SubtitleExportFormat.entries[index]
                    exportMessage = null
                },
            )
            if (hasTranslations) {
                PlayerPanelSwitchRow(
                    label = "导出译文",
                    description = "SRT / ASS / VTT 同时写入原文与译文，JSON 保留独立的 translatedText 字段",
                    checked = includeTranslations,
                    onCheckedChange = {
                        includeTranslations = it
                        exportMessage = null
                    },
                )
            }
            PlayerPanelActionRow(
                label = "导出 " + selectedFormat.label + " 文件",
                description = if (exportableCount == 0) {
                    "当前没有可导出的字幕，请先选择并等待字幕加载完成"
                } else {
                    "将 " + exportableCount + " 条字幕保存为 ." + selectedFormat.extension + " 文件"
                },
                icon = PlayerPanelIcons.Download,
                enabled = exportableCount > 0,
                trailingText = "." + selectedFormat.extension,
                onClick = {
                    exportMessage = null
                    val name = SubtitleExportEncoder.fileName(title, language, selectedFormat)
                    when (selectedFormat) {
                        SubtitleExportFormat.SRT -> srtLauncher.launch(name)
                        SubtitleExportFormat.ASS -> assLauncher.launch(name)
                        SubtitleExportFormat.VTT -> vttLauncher.launch(name)
                        SubtitleExportFormat.JSON -> jsonLauncher.launch(name)
                    }
                },
            )
            exportMessage?.let { message ->
                Text(
                    text = message,
                    style = TextStyles.footnote,
                    color = palette.secondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        },
    )
}

private fun writeSubtitleDocument(
    context: Context,
    uri: Uri,
    document: SubtitleExportDocument,
): String = runCatching {
    val stream = context.contentResolver.openOutputStream(uri, "wt")
        ?: error("无法打开目标文件")
    OutputStreamWriter(stream, Charsets.UTF_8).buffered().use { writer ->
        writer.write(document.content)
    }
    "已导出 " + document.format.label + " 字幕（" + document.cueCount + " 条）"
}.getOrElse { error ->
    "导出失败：" + (error.message?.takeIf { it.isNotBlank() } ?: "无法写入目标文件")
}
