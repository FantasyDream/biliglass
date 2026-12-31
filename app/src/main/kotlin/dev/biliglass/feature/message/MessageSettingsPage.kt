package dev.biliglass.feature.message

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.message.MessageRepository
import dev.biliglass.data.message.WhisperSession
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.storage.DeviceSettings
import dev.biliglass.data.storage.MessageSettings
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassSettingsGroup
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

enum class NotificationPermissionAction { None, RequestPermission, RequestInFlight, OpenSystemSettings }

/** Pure decision policy for Android 13+ POST_NOTIFICATIONS runtime permission. */
object NotificationPermissionPolicy {
    const val RUNTIME_PERMISSION_SDK = 33

    fun requiresRuntimePermission(sdkInt: Int): Boolean = sdkInt >= RUNTIME_PERMISSION_SDK

    fun isGranted(sdkInt: Int, permissionGranted: Boolean): Boolean =
        !requiresRuntimePermission(sdkInt) || permissionGranted

    fun shouldRequestOnEntry(sdkInt: Int, permissionGranted: Boolean, requestedBefore: Boolean): Boolean =
        requiresRuntimePermission(sdkInt) && !permissionGranted && !requestedBefore

    fun shouldRequestWhenEnabling(sdkInt: Int, permissionGranted: Boolean): Boolean =
        requiresRuntimePermission(sdkInt) && !permissionGranted

    fun actionWhenDenied(
        sdkInt: Int,
        permissionGranted: Boolean,
        requestedBefore: Boolean,
        shouldShowRationale: Boolean,
        requestInFlight: Boolean = false,
    ): NotificationPermissionAction = when {
        isGranted(sdkInt, permissionGranted) -> NotificationPermissionAction.None
        requestInFlight -> NotificationPermissionAction.RequestInFlight
        !requestedBefore || shouldShowRationale -> NotificationPermissionAction.RequestPermission
        else -> NotificationPermissionAction.OpenSystemSettings
    }
}

@Composable
fun MessageSettingsPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val prefs = app.preferencesStore
    val repo = remember { MessageRepository(app.httpClients) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    val device by prefs.deviceSettings.collectAsStateWithLifecycle(initialValue = DeviceSettings())
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var keywordInput by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var whisperSessions by remember { mutableStateOf<List<WhisperSession>>(emptyList()) }
    var sessionsLoading by remember { mutableStateOf(false) }
    var sessionsReload by remember { mutableStateOf(0) }
    val permissionPrefs = remember(context) {
        context.applicationContext.getSharedPreferences(NOTIFICATION_PERMISSION_PREFS, Context.MODE_PRIVATE)
    }
    var notificationGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    var permissionRequestedBefore by remember {
        mutableStateOf(permissionPrefs.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false))
    }
    var permissionRationale by remember { mutableStateOf(shouldShowNotificationRationale(context)) }
    var permissionRequestInFlight by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionRequestInFlight = false
        permissionRequestedBefore = true
        permissionPrefs.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, true).apply()
        notificationGranted = granted || hasNotificationPermission(context)
        permissionRationale = shouldShowNotificationRationale(context)
        if (!notificationGranted) {
            status = "未授予通知权限，消息提醒不会显示在系统通知栏；可重新授权或前往系统设置"
            statusError = true
        } else if (status?.startsWith("未授予通知权限") == true) {
            status = "已授予通知权限"
            statusError = false
        }
    }

    fun notificationPermissionAction(): NotificationPermissionAction = NotificationPermissionPolicy.actionWhenDenied(
        Build.VERSION.SDK_INT,
        notificationGranted,
        permissionRequestedBefore,
        permissionRationale,
        permissionRequestInFlight,
    )

    fun requestNotificationPermission() {
        if (permissionRequestInFlight) return
        if (!NotificationPermissionPolicy.shouldRequestWhenEnabling(Build.VERSION.SDK_INT, notificationGranted)) return
        permissionRequestInFlight = true
        permissionRequestedBefore = true
        permissionPrefs.edit().putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, true).apply()
        runCatching { permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }.onFailure {
            permissionRequestInFlight = false
            status = "无法请求通知权限，请前往系统设置开启"
            statusError = true
        }
    }

    fun requestNotificationPermissionForToggle() {
        if (!NotificationPermissionPolicy.shouldRequestWhenEnabling(Build.VERSION.SDK_INT, notificationGranted)) return
        if (notificationPermissionAction() == NotificationPermissionAction.OpenSystemSettings) {
            status = "请在系统设置中允许 BiliGlass 发送通知"
            statusError = false
            openNotificationSettings(context)
            return
        }
        requestNotificationPermission()
    }

    LaunchedEffect(Unit) {
        if (NotificationPermissionPolicy.shouldRequestOnEntry(
                Build.VERSION.SDK_INT,
                notificationGranted,
                permissionRequestedBefore,
            )
        ) {
            requestNotificationPermission()
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationGranted = hasNotificationPermission(context)
                permissionRationale = shouldShowNotificationRationale(context)
                if (notificationGranted &&
                    (status?.startsWith("未授予通知权限") == true || status?.startsWith("请在系统设置中") == true)
                ) {
                    status = "已授予通知权限"
                    statusError = false
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(loggedIn, sessionsReload) {
        if (!loggedIn) {
            whisperSessions = emptyList()
            return@LaunchedEffect
        }
        sessionsLoading = true
        when (val result = repo.loadRecentContacts(12)) {
            is ApiResult.Success -> {
                val base = result.value
                whisperSessions = coroutineScope {
                    base.map { session ->
                        async {
                            when (val settings = repo.loadSessionSettings(session.talkerId)) {
                                is ApiResult.Success -> session.copy(
                                    isMuted = settings.value.isMuted,
                                    pushEnabled = settings.value.pushEnabled,
                                )
                                is ApiResult.Failure -> session
                            }
                        }
                    }.awaitAll()
                }
            }
            is ApiResult.Failure -> {
                whisperSessions = emptyList()
                status = "会话设置加载失败：${result.error.message}"
                statusError = true
            }
        }
        sessionsLoading = false
    }

    LaunchedEffect(device.message.blockedKeywords) {
        if (keywordInput.isBlank()) {
            keywordInput = device.message.blockedKeywords.joinToString("\n")
        }
    }

    fun update(transform: (MessageSettings) -> MessageSettings) {
        scope.launch {
            runCatching {
                prefs.updateDevice { current ->
                    current.copy(message = transform(current.message))
                }
            }.onFailure {
                status = "保存失败，请稍后重试"
                statusError = true
            }.onSuccess {
                status = null
            }
        }
    }

    fun updateDeviceSetting(transform: (DeviceSettings) -> DeviceSettings) {
        scope.launch {
            runCatching { prefs.updateDevice(transform) }.onFailure {
                status = "保存失败，请稍后重试"
                statusError = true
            }.onSuccess {
                status = null
            }
        }
    }

    fun saveKeywords() {
        val keywords = keywordInput
            .split('\n', ',', '，', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(50)
        update { it.copy(blockedKeywords = keywords) }
        keywordInput = keywords.joinToString("\n")
        status = "已保存 ${keywords.size} 个屏蔽关键词"
        statusError = false
    }

    GlassPageScaffold(title = "消息与私信设置", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            status?.let { StatusBanner(it, isError = statusError) }
            Text(
                "这些偏好控制消息中心的提醒与本地展示；单个会话的免打扰、置顶与拉黑在私信会话中操作并同步到服务端。",
                style = TextStyles.caption,
                color = ExtendedTheme.colors.textSecondary,
            )
            if (NotificationPermissionPolicy.requiresRuntimePermission(Build.VERSION.SDK_INT)) {
                val permissionAction = notificationPermissionAction()
                GlassSettingsGroup(title = "系统通知权限") {
                    GlassSettingsRow(
                        title = "允许系统通知",
                        subtitle = when {
                            notificationGranted -> "已授予，消息提醒可显示在系统通知栏"
                            permissionAction == NotificationPermissionAction.RequestInFlight ->
                                "未授予：正在等待系统通知授权结果"
                            permissionAction == NotificationPermissionAction.OpenSystemSettings ->
                                "未授予：系统已不再弹出授权提示，请前往系统设置开启通知权限"
                            permissionRequestedBefore -> "未授予：消息提醒不会显示在系统通知栏，可重新请求授权"
                            else -> "未授予：消息提醒不会显示在系统通知栏"
                        },
                        showDivider = !notificationGranted,
                        trailing = {
                            Text(
                                text = if (notificationGranted) "已允许" else "未允许",
                                style = TextStyles.caption,
                                color = if (notificationGranted) {
                                    ExtendedTheme.colors.accent
                                } else {
                                    ExtendedTheme.colors.textSecondary
                                },
                            )
                        },
                    )
                    if (!notificationGranted) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassButton(
                                text = when (permissionAction) {
                                    NotificationPermissionAction.OpenSystemSettings -> "前往系统设置"
                                    NotificationPermissionAction.RequestInFlight -> "等待授权…"
                                    else -> "允许通知"
                                },
                                enabled = permissionAction != NotificationPermissionAction.RequestInFlight,
                                prominent = true,
                                onClick = {
                                    when (permissionAction) {
                                        NotificationPermissionAction.RequestPermission -> requestNotificationPermission()
                                        NotificationPermissionAction.RequestInFlight -> Unit
                                        NotificationPermissionAction.OpenSystemSettings -> {
                                            status = "请在系统设置中允许 BiliGlass 发送通知"
                                            statusError = false
                                            openNotificationSettings(context)
                                        }
                                        NotificationPermissionAction.None -> Unit
                                    }
                                },
                            )
                            if (permissionAction == NotificationPermissionAction.RequestPermission) {
                                GlassChip(
                                    text = "系统设置",
                                    onClick = {
                                        status = "请在系统设置中允许 BiliGlass 发送通知"
                                        statusError = false
                                        openNotificationSettings(context)
                                    },
                                )
                            }
                        }
                    }
                }
            }
            GlassSettingsGroup(title = "消息通知类别") {
                ToggleRow("回复我的", "有人回复你的评论或动态时提醒", device.message.notifyReplies, { value ->
                    update { it.copy(notifyReplies = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("提到我", "有人在内容中 @你时提醒", device.message.notifyMentions, { value ->
                    update { it.copy(notifyMentions = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("收到的赞", "你的内容被点赞时提醒", device.message.notifyLikes, { value ->
                    update { it.copy(notifyLikes = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("系统通知", "账号、活动与系统公告", device.message.notifySystem, { value ->
                    update { it.copy(notifySystem = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("私信", "收到新的私信会话消息", device.message.notifyWhispers, { value ->
                    update { it.copy(notifyWhispers = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("服务端私信推送", "关闭后不再接收服务端私信推送（逐会话可在下方管理）", device.messageImPushEnabled, { value ->
                    updateDeviceSetting { it.copy(messageImPushEnabled = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("全局免打扰", "开启后静默所有私信提醒；仍保留消息内容", device.messageGlobalDnd, { value ->
                    updateDeviceSetting { it.copy(messageGlobalDnd = value) }
                    if (!value) requestNotificationPermissionForToggle()
                })
                ToggleRow("未读来源角标", "在消息页显示各分类未读数量", device.messageShowSourceBadge, { value ->
                    updateDeviceSetting { it.copy(messageShowSourceBadge = value) }
                }, showDivider = false)
            }
            GlassSettingsGroup(title = "会话展示") {
                ToggleRow("显示未关注人消息", "关闭后折叠未关注人的私信会话", device.message.showUnfollowed, { value ->
                    update { it.copy(showUnfollowed = value) }
                })
                ToggleRow("自动下载私信图片", "默认关闭，避免移动网络下自动消耗流量", device.message.autoDownloadImages, { value ->
                    update { it.copy(autoDownloadImages = value) }
                }, showDivider = false)
            }
            GlassSettingsGroup(title = "提示方式") {
                ToggleRow("声音提示", "允许消息提醒声音", device.message.soundEnabled, { value ->
                    update { it.copy(soundEnabled = value) }
                    if (value) requestNotificationPermissionForToggle()
                })
                ToggleRow("震动提示", "允许消息提醒震动", device.message.vibrationEnabled, { value ->
                    update { it.copy(vibrationEnabled = value) }
                    if (value) requestNotificationPermissionForToggle()
                }, showDivider = false)
            }
            GlassSettingsGroup(title = "屏蔽关键词") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        "每行或逗号分隔一个关键词，最多 50 个；命中关键词的会话或通知会在消息页折叠隐藏。",
                        style = TextStyles.caption,
                        color = ExtendedTheme.colors.textSecondary,
                    )
                    GlassInputField(
                        value = keywordInput,
                        onValueChange = { keywordInput = it.take(2000) },
                        placeholder = "例如：广告\n刷屏",
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlassButton(text = "保存关键词", onClick = { saveKeywords() })
                        GlassButton(
                            text = "清空",
                            prominent = false,
                            onClick = {
                                keywordInput = ""
                                update { it.copy(blockedKeywords = emptyList()) }
                                status = "已清空屏蔽关键词"
                                statusError = false
                            },
                        )
                    }
                    if (device.message.blockedKeywords.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            device.message.blockedKeywords.take(12).forEach { keyword ->
                                GlassChip(
                                    text = keyword,
                                    selected = true,
                                    onClick = {
                                        val next = device.message.blockedKeywords - keyword
                                        update { it.copy(blockedKeywords = next) }
                                        keywordInput = next.joinToString("\n")
                                    },
                                )
                            }
                        }
                    }
                }
            }
            GlassSettingsGroup(title = "会话推送与免打扰（服务端）") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (!loggedIn) {
                        Text("登录后可读取并修改各会话的服务端推送与免打扰开关。", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                    } else if (sessionsLoading) {
                        Text("正在加载会话设置…", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                    } else if (whisperSessions.isEmpty()) {
                        Text("暂无可管理会话", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                    } else {
                        whisperSessions.take(10).forEach { session ->
                            var pushEnabled by remember(session.talkerId, session.pushEnabled) {
                                mutableStateOf(session.pushEnabled)
                            }
                            var muted by remember(session.talkerId, session.isMuted) {
                                mutableStateOf(session.isMuted)
                            }
                            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                                Text(
                                    text = session.name.ifBlank { "UID ${session.talkerId}" },
                                    style = TextStyles.label, color = ExtendedTheme.colors.text,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    SessionToggle("推送", pushEnabled, Modifier.weight(1f)) { desired ->
                                        scope.launch {
                                            when (val outcome = repo.setPushSetting(session.talkerId, desired)) {
                                                is WriteOutcome.Confirmed -> pushEnabled = desired
                                                is WriteOutcome.Rejected -> { status = outcome.error.message; statusError = true }
                                                is WriteOutcome.Uncertain -> { status = "推送设置状态未确认"; statusError = true }
                                            }
                                        }
                                    }
                                    SessionToggle("免打扰", muted, Modifier.weight(1f)) { desired ->
                                        scope.launch {
                                            when (val outcome = repo.setSessionMuted(session.talkerId, desired)) {
                                                is WriteOutcome.Confirmed -> muted = desired
                                                is WriteOutcome.Rejected -> { status = outcome.error.message; statusError = true }
                                                is WriteOutcome.Uncertain -> { status = "免打扰设置状态未确认"; statusError = true }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        GlassButton(
                            text = "刷新会话设置",
                            prominent = false,
                            onClick = { sessionsReload++ },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionToggle(label: String, checked: Boolean, modifier: Modifier, onChange: (Boolean) -> Unit) {
    Row(
        modifier.toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
        GlassSwitch(checked, onCheckedChange = null)
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    showDivider: Boolean = true,
) {
    GlassSettingsRow(
        title = title,
        subtitle = subtitle,
        showDivider = showDivider,
        modifier = Modifier.toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
        trailing = { GlassSwitch(checked, onCheckedChange = null) },
    )
}

private const val NOTIFICATION_PERMISSION_PREFS = "message_notification_permission"
private const val KEY_NOTIFICATION_PERMISSION_REQUESTED = "requested"

private fun hasNotificationPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < NotificationPermissionPolicy.RUNTIME_PERMISSION_SDK) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}

private fun shouldShowNotificationRationale(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < NotificationPermissionPolicy.RUNTIME_PERMISSION_SDK) return false
    val activity = context.findActivity() ?: return false
    return ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.POST_NOTIFICATIONS)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun openNotificationSettings(context: Context) {
    val packageName = context.applicationContext.packageName
    val notificationIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val opened = runCatching { context.startActivity(notificationIntent) }.isSuccess
    if (opened) return
    runCatching {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }
}
