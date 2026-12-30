package dev.biliglass.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.BuildConfig
import dev.biliglass.data.settings.UpdateCheckResult
import dev.biliglass.data.settings.UpdateChecker
import dev.biliglass.data.settings.UpdateCheckCenter
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.platform.android.SystemBrowser
import kotlinx.coroutines.launch

@Composable
fun AboutPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val device by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val checker = remember { UpdateChecker(app.httpClients) }
    val startupResult by UpdateCheckCenter.lastResult.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var updateUrl by remember(device.updateUrl) { mutableStateOf(device.updateUrl) }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    val versionName = BuildConfig.VERSION_NAME
    val versionCode = BuildConfig.VERSION_CODE

    fun checkForUpdate() {
        if (checking) return
        if (updateUrl.isBlank()) {
            result = UpdateCheckResult.Failed("尚未配置更新地址；可在下方填写 GitHub Release API 或自定义 JSON 地址")
            return
        }
        checking = true
        status = null
        scope.launch {
            try {
                runCatching {
                    app.preferencesStore.applyArchiveSnapshot(
                        "anon",
                        mapOf(PreferenceKeys.ABOUT_UPDATE_URL to updateUrl.trim()),
                    )
                }
                val checked = checker.check(versionName, updateUrl)
                result = checked
                UpdateCheckCenter.publish(checked)
            } finally {
                checking = false
            }
        }
    }

    fun openUrl(url: String?) {
        val safe = url?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return
        if (!SystemBrowser.open(context, safe)) status = "无法打开浏览器"
    }

    GlassPageScaffold(title = "关于", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SettingsGroup(title = "版本信息") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(text = "BiliGlass", style = TextStyles.display, color = ExtendedTheme.colors.text)
                    Text(
                        text = "版本 $versionName ($versionCode)",
                        style = TextStyles.bodyCompact,
                        color = ExtendedTheme.colors.textSecondary,
                    )
                    Text(
                        text = "原生 Android 哔哩哔哩客户端，采用 Kotlin / Jetpack Compose / Media3 / OkHttp 构建。",
                        style = TextStyles.bodyCompact,
                        color = ExtendedTheme.colors.text,
                    )
                    Text(
                        text = "开源组件遵循各自许可证；本页面仅展示版本与更新信息，不会自动下载或安装 APK。",
                        style = TextStyles.caption,
                        color = ExtendedTheme.colors.textSecondary,
                    )
                }
            }
            SettingsGroup(title = "检查更新") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "支持 GitHub Release API 或自定义 JSON（version/tag_name、notes/body、download_url）。失败时会保留当前离线提示。",
                        style = TextStyles.caption,
                        color = ExtendedTheme.colors.textSecondary,
                    )
                    GlassInputField(
                        value = updateUrl,
                        onValueChange = { updateUrl = it.take(2048) },
                        label = "更新地址",
                        placeholder = "https://api.github.com/repos/owner/repo/releases/latest",
                        modifier = Modifier.fillMaxWidth(),
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        onImeAction = { checkForUpdate() },
                        containerColor = ExtendedTheme.colors.card,
                    )
                    GlassButton(
                        text = if (checking) "检查中…" else "检查更新",
                        enabled = !checking,
                        onClick = { checkForUpdate() },
                    )
                    status?.let { StatusBanner(it, containerColor = ExtendedTheme.colors.inset) }
                    (result ?: startupResult)?.let { outcome ->
                        when (outcome) {
                            is UpdateCheckResult.UpToDate -> StatusBanner("已是最新版本 ${outcome.latestVersion}", containerColor = ExtendedTheme.colors.inset)
                            is UpdateCheckResult.Available -> {
                                StatusBanner("发现新版本 ${outcome.info.version}", containerColor = ExtendedTheme.colors.inset)
                                Text(
                                    text = outcome.info.name,
                                    style = TextStyles.label,
                                    color = ExtendedTheme.colors.text,
                                )
                                if (outcome.info.notes.isNotBlank()) {
                                    Text(
                                        text = outcome.info.notes.take(800),
                                        style = TextStyles.caption,
                                        color = ExtendedTheme.colors.textSecondary,
                                    )
                                }
                                GlassButton(
                                    text = "在浏览器查看发布页",
                                    prominent = false,
                                    onClick = {
                                        openUrl(outcome.info.downloadUrl ?: outcome.info.releaseUrl)
                                    },
                                )
                            }
                            is UpdateCheckResult.Offline -> StatusBanner(outcome.message, isError = true, containerColor = ExtendedTheme.colors.inset)
                            is UpdateCheckResult.Failed -> StatusBanner(outcome.message, isError = true, containerColor = ExtendedTheme.colors.inset)
                        }
                    }
                }
            }
        }
    }
}
