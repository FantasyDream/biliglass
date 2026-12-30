package dev.biliglass.feature.cast

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.cast.CastCompatibilityPolicy
import dev.biliglass.data.cast.CastResource
import dev.biliglass.data.cast.DlnaCommandResult
import dev.biliglass.data.cast.DlnaDevice
import dev.biliglass.data.cast.DlnaDiscovery
import dev.biliglass.data.cast.DlnaDiscoveryEvent
import dev.biliglass.data.cast.DlnaHandover
import dev.biliglass.data.cast.DlnaRepository
import dev.biliglass.data.cast.DlnaSessionHost
import dev.biliglass.data.cast.DlnaSessionPhase
import dev.biliglass.data.cast.DlnaSessionState
import dev.biliglass.data.cast.DlnaSoapClient
import dev.biliglass.data.cast.SsdpSocketFactory
import dev.biliglass.data.cast.UdpSsdpSocket
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CastSheet(
    resource: CastResource,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onHandover: (DlnaHandover) -> Unit = {},
    onSessionState: (DlnaSessionState) -> Unit = {},
    showHeader: Boolean = true,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val colors = ExtendedTheme.colors
    val socketFactory = remember(context) { multicastSocketFactory(context) }
    val repository = remember(app, socketFactory) {
        DlnaRepository(app.httpClients.download, socketFactory = socketFactory)
    }
    val soapClient = remember(app) { DlnaSoapClient(app.httpClients.download) }
    val discovery = remember(repository) { repository.newDiscovery() }
    val scope = rememberCoroutineScope()
    val sessionState by DlnaSessionHost.state.collectAsStateWithLifecycle()

    val compatibility = remember(resource) {
        CastCompatibilityPolicy.evaluate(resource, nowMillis = System.currentTimeMillis())
    }
    var devices by remember { mutableStateOf<List<DlnaDevice>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }
    var searchToken by remember { mutableIntStateOf(0) }
    var localNetworkGranted by remember { mutableStateOf(hasLocalNetworkAccess(context)) }
    var permissionRequested by remember { mutableStateOf(false) }
    var permissionAttempts by remember { mutableIntStateOf(0) }
    var connectingDevice by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionRequested = true
        localNetworkGranted = granted || hasLocalNetworkAccess(context)
        if (localNetworkGranted) {
            permissionAttempts = 0
            permissionDenied = false
            searchError = null
            searchToken++
        }
    }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && !localNetworkGranted && hasLocalNetworkAccess(context)) {
                localNetworkGranted = true
                permissionDenied = false
                searchError = null
                searchToken++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(discovery) {
        onDispose {
            discovery.cancel()
        }
    }
    LaunchedEffect(sessionState) {
        sessionState?.let(onSessionState)
    }
    LaunchedEffect(searchToken, resource.uri, compatibility.compatible, localNetworkGranted) {
        if (!compatibility.compatible) {
            searching = false
            searchError = compatibility.reason
            devices = emptyList()
            return@LaunchedEffect
        }
        if (!localNetworkGranted) {
            searching = false
            permissionDenied = true
            searchError = "需要允许使用附近的设备/本地网络权限才能搜索投屏设备"
            devices = emptyList()
            if (!permissionRequested) {
                permissionRequested = true
                requiredLocalNetworkPermission()?.let { permission ->
                    permissionAttempts++
                    runCatching { permissionLauncher.launch(permission) }
                }
            }
            return@LaunchedEffect
        }
        val token = searchToken
        discovery.cancel()
        devices = emptyList()
        searchError = null
        permissionDenied = false
        searching = true
        try {
            discovery.search(timeoutMillis = SEARCH_TIMEOUT_MILLIS).collect { event ->
                if (token != searchToken) return@collect
                when (event) {
                    is DlnaDiscoveryEvent.Devices -> devices = event.devices
                    is DlnaDiscoveryEvent.Finished -> devices = event.devices
                    is DlnaDiscoveryEvent.PermissionDenied -> {
                        permissionDenied = true
                        searchError = event.message
                    }
                    is DlnaDiscoveryEvent.NetworkError -> searchError = event.message
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            if (token == searchToken) searching = false
        }
    }

    fun connectTo(device: DlnaDevice) {
        if (busy || !compatibility.compatible) return
        busy = true
        connectingDevice = device.stableId
        actionMessage = null
        scope.launch {
            try {
                val session = DlnaSessionHost.start(device, resource, soapClient, repository)
                val connected = session.connect()
                val outcome = if (connected is DlnaCommandResult.Success) session.play() else connected
                if (outcome !is DlnaCommandResult.Success) {
                    actionMessage = commandMessage(outcome)
                }
            } catch (error: Throwable) {
                actionMessage = error.message ?: "连接接收端失败"
            } finally {
                busy = false
                connectingDevice = null
            }
        }
    }

    fun disconnectAndHandover() {
        if (busy) return
        busy = true
        actionMessage = null
        scope.launch {
            try {
                val session = DlnaSessionHost.session()
                val snapshot = sessionState
                val handover = session?.disconnect() ?: DlnaHandover(
                    deviceUdn = snapshot?.deviceUdn.orEmpty(),
                    positionMs = snapshot?.positionMs ?: 0L,
                    durationMs = snapshot?.durationMs ?: 0L,
                    wasPlaying = snapshot?.phase == DlnaSessionPhase.Playing,
                    remoteStopped = false,
                    reason = "未找到活动投屏会话",
                )
                DlnaSessionHost.close()
                onHandover(handover)
            } catch (error: Throwable) {
                actionMessage = error.message ?: "断开投屏失败"
            } finally {
                busy = false
            }
        }
    }

    fun runSessionCommand(block: suspend (dev.biliglass.data.cast.DlnaSession) -> DlnaCommandResult) {
        if (busy) return
        val session = DlnaSessionHost.session() ?: return
        busy = true
        actionMessage = null
        scope.launch {
            try {
                val result = block(session)
                if (result !is DlnaCommandResult.Success) actionMessage = commandMessage(result)
            } catch (error: Throwable) {
                actionMessage = error.message ?: "投屏控制失败"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("cast_sheet"),
    ) {
        if (showHeader) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("投屏", style = TextStyles.title, color = colors.text)
                    Text("选择局域网内的 DLNA 接收端", style = TextStyles.caption, color = colors.textSecondary)
                }
                GlassIconButton(
                    icon = BiliIcons.Refresh,
                    contentDescription = "刷新设备",
                    enabled = compatibility.compatible && !searching,
                    onClick = { searchToken++ },
                )
                if (onDismiss != null) {
                    GlassIconButton(
                        icon = BiliIcons.Close,
                        contentDescription = "关闭",
                        onClick = onDismiss,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        if (!compatibility.compatible) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = Corners.lg,
                color = colors.chip,
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text("当前内容无法投屏", style = TextStyles.label, color = colors.warning)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = compatibility.reason ?: "资源格式不受接收端支持",
                        style = TextStyles.caption,
                        color = colors.text,
                    )
                }
            }
        } else {
            compatibility.warnings.forEach { warning ->
            Text(
                text = warning,
                style = TextStyles.footnote,
                color = colors.warning,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }

        actionMessage?.let { message ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(Corners.md)
                    .background(colors.chip)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = message,
                    style = TextStyles.caption,
                    color = colors.text,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "关闭",
                    style = TextStyles.footnote,
                    color = colors.accent,
                    modifier = Modifier.padding(start = 8.dp).clip(Corners.xs)
                        .background(colors.card)
                        .clickable { actionMessage = null }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                )
            }
        }

        sessionState?.let { session ->
            if (session.phase != DlnaSessionPhase.Idle) {
                CastSessionCard(
                    state = session,
                    busy = busy,
                    onPlay = { runSessionCommand { it.play() } },
                    onPause = { runSessionCommand { it.pause() } },
                    onDisconnect = ::disconnectAndHandover,
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("接收端设备", style = TextStyles.label, color = colors.text, modifier = Modifier.weight(1f))
            GlassChip(
                text = if (searching) "搜索中" else "重新搜索",
                selected = searching,
                onClick = { if (!searching) searchToken++ },
            )
        }
        Spacer(Modifier.height(6.dp))
        if (searching) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
                Spacer(Modifier.width(10.dp))
                Text("正在搜索局域网设备…（最多 20 秒）", style = TextStyles.caption, color = colors.textSecondary)
            }
        }
        if (permissionDenied) {
            CastStateMessage(
                message = "需要在系统设置中允许 BiliGlass 使用附近的设备/本地网络权限",
                detail = searchError,
                actionText = when {
                    localNetworkGranted -> "重试"
                    permissionAttempts >= 2 -> "前往设置"
                    else -> "授予权限"
                },
                onAction = {
                    if (!localNetworkGranted && permissionAttempts >= 2) {
                        openAppSettings(context)
                    } else if (!localNetworkGranted) {
                        requiredLocalNetworkPermission()?.let { permission ->
                            permissionAttempts++
                            runCatching { permissionLauncher.launch(permission) }
                        }
                    } else {
                        searchToken++
                    }
                },
            )
        } else if (searchError != null && devices.isEmpty() && !searching) {
            CastStateMessage(
                message = searchError ?: "搜索设备失败",
                detail = "请确认手机与接收端处于同一 Wi-Fi，且路由未开启 AP 隔离",
                actionText = "重试",
                onAction = { searchToken++ },
            )
        } else if (devices.isEmpty() && !searching) {
            CastStateMessage(
                message = "未发现可用投屏设备",
                detail = "确认电视/音箱已开启 DLNA 投屏并连接同一局域网",
                actionText = "重新搜索",
                onAction = { searchToken++ },
            )
        } else {
            devices.forEach { device ->
                CastDeviceCard(
                    device = device,
                    connecting = connectingDevice == device.stableId,
                    enabled = !busy,
                    onClick = { connectTo(device) },
                )
                Spacer(Modifier.height(8.dp))
            }
        }
        }
    }
}

private fun multicastSocketFactory(context: Context): SsdpSocketFactory {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    return SsdpSocketFactory {
        val lock = runCatching { wifi?.createMulticastLock("biliglass-dlna") }.getOrNull()
        val acquired = runCatching {
            lock?.acquire()
            lock != null
        }.getOrDefault(false)
        try {
            UdpSsdpSocket(
                onClose = {
                    if (acquired) runCatching { lock?.release() }
                },
            )
        } catch (error: Throwable) {
            if (acquired) runCatching { lock?.release() }
            throw error
        }
    }
}

private fun requiredLocalNetworkPermission(): String? = when {
    Build.VERSION.SDK_INT >= 37 -> Manifest.permission.ACCESS_LOCAL_NETWORK
    else -> null
}

private fun hasLocalNetworkAccess(context: Context): Boolean {
    val permission = requiredLocalNetworkPermission() ?: return true
    return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.parse("package:${context.packageName}"),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

@Composable
private fun CastDeviceCard(
    device: DlnaDevice,
    connecting: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = if (enabled) onClick else null,
        shape = Corners.lg,
        color = colors.card,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = device.friendlyName,
                    style = TextStyles.nameCompact,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = listOfNotNull(device.manufacturer, device.modelName)
                    .joinToString(" · ")
                    .ifBlank { device.deviceType ?: "DLNA 接收端" }
                Text(
                    text = subtitle,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = device.udn,
                    style = TextStyles.micro,
                    color = colors.textDisabled,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (connecting) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.accent)
            } else {
                Icon(
                    imageVector = BiliIcons.ChevronRight,
                    contentDescription = "连接设备",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
    }
}

@Composable
private fun CastSessionCard(
    state: DlnaSessionState,
    busy: Boolean,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = Corners.lg,
        color = colors.card,
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = state.deviceName ?: "DLNA 接收端",
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = sessionPhaseLabel(state),
                        style = TextStyles.caption,
                        color = if (state.phase == DlnaSessionPhase.Failed) colors.warning else colors.textSecondary,
                    )
                }
                if (state.phase == DlnaSessionPhase.Playing ||
                    state.phase == DlnaSessionPhase.Paused ||
                    state.phase == DlnaSessionPhase.Connected ||
                    state.phase == DlnaSessionPhase.Reconnecting
                ) {
                    if (state.durationMs > 0L || state.positionMs > 0L) {
                        Text(
                            text = "${formatCastTime(state.positionMs)} / ${formatCastTime(state.durationMs)}",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                    }
                }
            }
            state.message?.takeIf { it.isNotBlank() }?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = message,
                    style = TextStyles.footnote,
                    color = colors.warning,
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                when (state.phase) {
                    DlnaSessionPhase.Playing -> {
                        GlassChip(text = "暂停", onClick = onPause)
                        GlassChip(text = "断开", onClick = onDisconnect)
                    }
                    DlnaSessionPhase.Paused,
                    DlnaSessionPhase.Connected,
                    -> {
                        GlassChip(text = "播放", onClick = onPlay)
                        GlassChip(text = "断开", onClick = onDisconnect)
                    }
                    DlnaSessionPhase.Reconnecting -> {
                        GlassChip(text = "取消并接管", onClick = onDisconnect)
                    }
                    DlnaSessionPhase.Disconnected -> {
                        if (state.canResume) {
                            GlassChip(text = "继续投屏", onClick = onPlay)
                        }
                        GlassChip(text = "断开并接管", onClick = onDisconnect)
                    }
                    DlnaSessionPhase.Failed -> {
                        GlassChip(text = "断开并接管", onClick = onDisconnect)
                    }
                    else -> Unit
                }
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
                }
            }
        }
    }
}

@Composable
private fun CastStateMessage(
    message: String,
    detail: String?,
    actionText: String,
    onAction: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(message, style = TextStyles.bodyCompact, color = colors.text)
        detail?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = TextStyles.footnote, color = colors.textSecondary)
        }
        Spacer(Modifier.height(8.dp))
        GlassButton(text = actionText, onClick = onAction, prominent = false)
    }
}

private fun commandMessage(result: DlnaCommandResult): String? = when (result) {
    is DlnaCommandResult.Success -> null
    is DlnaCommandResult.Incompatible -> result.reason
    is DlnaCommandResult.Failure -> if (result.recoverable) {
        "${result.error.message}，正在尝试重连"
    } else {
        result.error.message
    }
}

private fun sessionPhaseLabel(state: DlnaSessionState): String = when (state.phase) {
    DlnaSessionPhase.Idle -> "未连接"
    DlnaSessionPhase.Connecting -> "正在连接"
    DlnaSessionPhase.Connected -> "已连接"
    DlnaSessionPhase.Playing -> "正在投屏播放"
    DlnaSessionPhase.Paused -> "已暂停"
    DlnaSessionPhase.Stopped -> "已停止"
    DlnaSessionPhase.Reconnecting -> "连接中断，正在重连（第 ${state.attempt} 次）"
    DlnaSessionPhase.Disconnected -> if (state.canResume) "已断联，可继续投屏或切回本地" else "已断开"
    DlnaSessionPhase.Failed -> "投屏失败"
}

private fun formatCastTime(ms: Long): String {
    val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d".format(minutes, seconds)
}

private const val SEARCH_TIMEOUT_MILLIS = 20_000L
