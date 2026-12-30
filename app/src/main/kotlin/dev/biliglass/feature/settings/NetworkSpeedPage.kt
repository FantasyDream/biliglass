package dev.biliglass.feature.settings

import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.settings.NetworkSpeedTester
import dev.biliglass.data.settings.SpeedEndpoint
import dev.biliglass.data.settings.SpeedFormat
import dev.biliglass.data.settings.SpeedProgress
import dev.biliglass.data.settings.SpeedTestResult
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun NetworkSpeedPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val tester = remember { NetworkSpeedTester(app.httpClients) }
    val endpoints = remember { tester.endpoints }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val scope = rememberCoroutineScope()
    var selectedEndpoint by remember { mutableStateOf<SpeedEndpoint?>(endpoints.firstOrNull()) }
    var customUrl by remember { mutableStateOf("") }
    var useCustom by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<SpeedProgress?>(null) }
    var result by remember { mutableStateOf<SpeedTestResult?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    val targetUrl = if (useCustom) customUrl.trim() else selectedEndpoint?.url.orEmpty()

    fun startTest() {
        if (testing) return
        val url = targetUrl
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            status = "请输入有效的 http/https 测速地址"
            return
        }
        status = null
        result = null
        progress = null
        testing = true
        job = scope.launch {
            try {
                val outcome = tester.test(url) { update ->
                    mainHandler.post {
                        if (testing) progress = update
                    }
                }
                result = outcome
            } finally {
                testing = false
            }
        }
    }

    fun cancelTest() {
        job?.cancel()
        job = null
        mainHandler.removeCallbacksAndMessages(null)
        testing = false
        status = "已取消测速"
    }

    GlassPageScaffold(title = "网络测速", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val colors = ExtendedTheme.colors
            SettingsGroup(title = "测速目标") {
                endpoints.forEach { endpoint ->
                    val selected = !useCustom && selectedEndpoint?.id == endpoint.id
                    GlassSettingsRow(
                        title = endpoint.label,
                        subtitle = endpoint.url,
                        showDivider = true,
                        trailing = { SelectionMark(selected) },
                        onClick = {
                            useCustom = false
                            selectedEndpoint = endpoint
                            result = null
                        },
                    )
                }
                GlassSettingsRow(
                    title = "自定义测速地址",
                    subtitle = "使用自己的 HTTP / HTTPS 资源",
                    showDivider = useCustom,
                    trailing = { SelectionMark(useCustom) },
                    onClick = { useCustom = true },
                )
                if (useCustom) {
                    GlassInputField(
                        value = customUrl,
                        onValueChange = { customUrl = it.take(2048) },
                        label = "自定义地址",
                        placeholder = "https://example.com/test.bin",
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Done,
                        onImeAction = { startTest() },
                        containerColor = colors.card,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GlassButton(
                    text = if (testing) "测速中…" else "开始测速",
                    enabled = !testing,
                    onClick = { startTest() },
                )
                if (testing) {
                    GlassButton(text = "取消", prominent = false, onClick = { cancelTest() })
                }
            }
            status?.let { StatusBanner(it, containerColor = ExtendedTheme.colors.inset) }
            progress?.let { current ->
                SettingsGroup(title = "实时进度") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "已读取 ${SpeedFormat.bytes(current.bytesRead)} · 用时 ${SpeedFormat.latency(current.elapsedMillis)}",
                            style = TextStyles.bodyCompact,
                            color = ExtendedTheme.colors.text,
                        )
                        val total = current.totalBytes
                        if (total != null && total > 0L) {
                            val percentage = ((current.bytesRead * 100L) / total).coerceIn(0L, 100L)
                            Text(
                                text = "总大小 ${SpeedFormat.bytes(total)} · $percentage%",
                                style = TextStyles.caption,
                                color = ExtendedTheme.colors.textSecondary,
                            )
                        }
                    }
                }
            }
            result?.let { outcome ->
                SettingsGroup(title = "测速结果") {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        when (outcome) {
                            is SpeedTestResult.Success -> {
                                Text("完成 · HTTP ${outcome.statusCode}", style = TextStyles.title, color = ExtendedTheme.colors.text)
                                Text("延迟：${SpeedFormat.latency(outcome.latencyMillis)}", style = TextStyles.bodyCompact, color = ExtendedTheme.colors.text)
                                Text("吞吐：${SpeedFormat.throughput(outcome.bytesPerSecond)}", style = TextStyles.bodyCompact, color = ExtendedTheme.colors.text)
                                Text("读取：${SpeedFormat.bytes(outcome.bytesRead)} / ${SpeedFormat.latency(outcome.durationMillis)}", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            }
                            is SpeedTestResult.Failure -> {
                                Text("测速失败", style = TextStyles.title, color = ExtendedTheme.colors.warning)
                                Text(outcome.message, style = TextStyles.bodyCompact, color = ExtendedTheme.colors.text)
                            }
                        }
                    }
                }
            }
            Text(
                text = "测速复用应用现有 OkHttp 下载客户端，不携带 Bilibili Cookie；最大读取量有上限，取消后立即中止请求。",
                style = TextStyles.footnote,
                color = ExtendedTheme.colors.textSecondary,
            )
        }
    }
}

@Composable
private fun SelectionMark(selected: Boolean) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .size(22.dp)
            .clip(CircleShape)
            .border(2.dp, if (selected) colors.emphasis else colors.divider, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(colors.emphasis),
            )
        }
    }
}
