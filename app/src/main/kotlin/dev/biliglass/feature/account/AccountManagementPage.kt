package dev.biliglass.feature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.account.AccountManagementSnapshot
import dev.biliglass.data.account.AccountRoleRepository
import dev.biliglass.data.account.AccountSummary
import dev.biliglass.data.account.LoginDeviceItem
import dev.biliglass.data.account.LoginLogItem
import dev.biliglass.data.account.LoginMethod
import dev.biliglass.data.account.LoginRecordEntry
import dev.biliglass.data.account.RoleSlotMode
import dev.biliglass.data.account.RoleSlotState
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassAvatar
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.Web
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountManagementPage(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val repo = remember(app) {
        AccountRoleRepository(
            accountStore = app.accountStore,
            directory = File(app.filesDir, "account"),
            api = app.apiClient,
        )
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val sessionEpoch by app.accountStore.epoch.collectAsStateWithLifecycle()
    var snapshot by remember { mutableStateOf<AccountManagementSnapshot?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusIsError by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<AccountSummary?>(null) }
    var pendingLogout by remember { mutableStateOf<AccountSummary?>(null) }
    var roleMenu by remember { mutableStateOf<AccountRole?>(null) }
    var localLoginLogs by remember { mutableStateOf<List<LoginLogItem>?>(null) }
    var localLoginDevices by remember { mutableStateOf<List<LoginDeviceItem>?>(null) }
    var securityLoading by remember { mutableStateOf(false) }
    var securityError by remember { mutableStateOf<String?>(null) }
    var devicesError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(sessions, sessionEpoch, refreshKey) {
        snapshot = runCatching { repo.snapshotState() }.getOrNull()
    }

    fun runAction(
        successMessage: String,
        block: suspend () -> Boolean,
    ) {
        if (busy) return
        busy = true
        statusMessage = null
        statusIsError = false
        scope.launch {
            try {
                val ok = block()
                statusMessage = if (ok) successMessage else "操作未生效，请确认当前账号状态"
                statusIsError = !ok
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                statusMessage = error.message?.takeIf { it.isNotBlank() } ?: "操作失败，请重试"
                statusIsError = true
            } finally {
                busy = false
                refreshKey++
            }
        }
    }

    fun loadSecurityRecords() {
        if (securityLoading) return
        securityLoading = true
        securityError = null
        devicesError = null
        scope.launch {
            try {
                val logsDeferred = async { repo.fetchLoginLogs() }
                val devicesDeferred = async { repo.fetchLoginDevices() }
                var logsErr: String? = null
                when (val logs = logsDeferred.await()) {
                    is ApiResult.Success -> localLoginLogs = logs.value
                    is ApiResult.Failure -> logsErr = logs.error.message
                }
                when (val devices = devicesDeferred.await()) {
                    is ApiResult.Success -> localLoginDevices = devices.value
                    is ApiResult.Failure -> devicesError = devices.error.message
                }
                securityError = if (localLoginLogs == null && localLoginDevices == null) {
                    logsErr ?: devicesError
                } else {
                    logsErr
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                securityError = error.message ?: "安全记录加载失败"
            } finally {
                securityLoading = false
            }
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text("账号管理") },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = "返回",
                        onClick = { navigator.navigateUp() },
                    )
                },
            )
        },
    ) { padding ->
        val state = snapshot
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = Dimens.PageGutter, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (statusMessage != null) {
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = Corners.lg,
                    color = colors.inset,
                ) {
                    Text(
                        text = statusMessage.orEmpty(),
                        style = TextStyles.bodyCompact,
                        color = if (statusIsError) colors.warning else colors.text,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
            val main = state?.accounts?.firstOrNull { it.isMain }
            AccountGroup(
                title = "当前账号",
                subtitle = "登录身份，用于消息、个人内容与账号相关操作",
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (main != null) {
                        AccountAvatar(face = main.face, label = main.uname ?: "我", size = 48.dp)
                    } else {
                        Box(Modifier.size(48.dp).background(colors.chip, CircleShape), Alignment.Center) {
                            Icon(BiliIcons.Person, null, Modifier.size(26.dp), tint = colors.textSecondary)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = main?.uname?.takeIf { it.isNotBlank() }
                                ?: if (main != null) "账号 ${main.accountId}" else "未登录主账号",
                            style = TextStyles.title,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (main != null) "UID ${main.accountId}" else "登录后可切换账号",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                    }
                    GlassButton(
                        text = "登录新账号",
                        prominent = true,
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                runCatching { repo.preserveCurrentMain() }
                                navigator.navigate(Login)
                            }
                        },
                    )
                }
            }

            AccountGroup(
                title = "账号列表",
                subtitle = "“设为主账号”只切换当前登录身份，不影响其他角色",
            ) {
                val accounts = state?.accounts.orEmpty()
                if (accounts.isEmpty()) {
                    Text(
                        text = "还没有保存的账号。",
                        style = TextStyles.bodyCompact,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                accounts.forEachIndexed { index, account ->
                    AccountRow(
                        account = account,
                        busy = busy,
                        showDivider = index != accounts.lastIndex,
                        onSwitchMain = {
                            runAction("已切换主账号") {
                                val switched = repo.switchMain(account.accountId)
                                if (switched) {
                                    val profile = runCatching { app.loginGateway.fetchProfile() }.getOrNull()
                                    if (profile is ApiResult.Success) {
                                        runCatching { repo.rememberProfile(profile.value) }
                                    }
                                }
                                switched
                            }
                        },
                    )
                }
            }

            AccountGroup(
                title = "角色用途",
                subtitle = "主账号、推荐、取流、观看记录各自独立指定账号或匿名，互不影响",
            ) {
                val slots = state?.slots.orEmpty()
                slots.forEachIndexed { index, slot ->
                    RoleSlotRow(
                        slot = slot,
                        accounts = state?.accounts.orEmpty(),
                        mainLoggedIn = state?.mainAccountId != null,
                        expanded = roleMenu == slot.role,
                        busy = busy,
                        showDivider = index != slots.lastIndex,
                        onToggleMenu = {
                            roleMenu = if (roleMenu == slot.role) null else slot.role
                        },
                        onShareMain = {
                            roleMenu = null
                            runAction("${slot.role.label}已设为共享主账号") {
                                repo.shareWithMain(slot.role)
                            }
                        },
                        onAnonymous = {
                            roleMenu = null
                            runAction("${slot.role.label}已设为匿名") {
                                repo.setAnonymous(slot.role)
                            }
                        },
                        onPickAccount = { accountId ->
                            roleMenu = null
                            runAction("${slot.role.label}已切换到账号 $accountId") {
                                repo.assignRole(slot.role, accountId)
                            }
                        },
                    )
                }
            }

            AccountGroup(title = "本地登录记录", subtitle = "仅保存在本机的登录尝试记录") {
                val records = state?.records.orEmpty()
                if (records.isEmpty()) {
                    Text(
                        text = "暂无本地登录记录。",
                        style = TextStyles.bodyCompact,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    records.forEachIndexed { index, record ->
                        LoginRecordRow(record = record, showDivider = index != records.lastIndex)
                    }
                }
                if (records.isNotEmpty()) Box(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    GlassButton(
                        destructive = true,
                        text = "清空本地记录",
                        prominent = false,
                        enabled = !busy,
                        onClick = {
                            runAction("已清空本地登录记录") {
                                repo.clearRecords()
                                true
                            }
                        },
                    )
                }
            }

            AccountGroup(title = "设备与安全记录", subtitle = "查看服务端登录记录与当前登录设备") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "查看登录记录和设备。如需让其他设备下线，请前往安全中心。",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassButton(
                            text = if (securityLoading) "加载中…" else "读取安全记录",
                            prominent = true,
                            enabled = !securityLoading && state?.mainAccountId != null,
                            onClick = ::loadSecurityRecords,
                        )
                        GlassButton(
                            text = "打开安全中心",
                            prominent = false,
                            onClick = {
                                navigator.navigate(Web("https://security.bilibili.com/security/index.html"))
                            },
                        )
                    }
                    if (securityError != null) {
                        Text(
                            text = securityError.orEmpty(),
                            style = TextStyles.caption,
                            color = colors.warning,
                        )
                    }
                }
                localLoginLogs?.let { logs ->
                    Text(
                        text = "服务端登录记录",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 16.dp, bottom = 6.dp),
                    )
                    if (logs.isEmpty()) {
                        Text(
                            text = "暂无服务端登录记录。",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(start = 16.dp, bottom = 10.dp),
                        )
                    } else {
                        logs.forEach { item ->
                            SecurityLine(
                                title = item.timeAt.ifBlank { "时间未知" },
                                detail = listOf(item.ip, item.geo).filter { it.isNotBlank() }.joinToString(" · "),
                            )
                        }
                    }
                }
                localLoginDevices?.let { devices ->
                    Text(
                        text = "登录设备",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                    )
                    if (devices.isEmpty()) {
                        Text(
                            text = "暂无登录设备记录。",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(start = 16.dp, bottom = 10.dp),
                        )
                    } else {
                        devices.forEach { device ->
                            SecurityLine(
                                title = device.deviceName + if (device.isCurrentDevice) "（本机）" else "",
                                detail = listOf(device.latestLoginAt, device.source)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · "),
                            )
                        }
                    }
                }
                if (localLoginDevices == null && devicesError != null && localLoginLogs != null) {
                    Text(
                        text = "登录设备列表暂不可用，可前往安全中心查看全部设备。",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 12.dp),
                    )
                }
            }

            DangerGroup(
                title = "危险操作",
                subtitle = "退出登录或移除本机账号会清除本地凭据，请先核对影响的账号",
            ) {
                val accounts = state?.accounts.orEmpty()
                if (accounts.isEmpty()) {
                    Text(
                        text = "当前没有可操作的账号。",
                        style = TextStyles.bodyCompact,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                } else {
                    accounts.forEachIndexed { index, account ->
                        DangerAccountRow(
                            account = account,
                            busy = busy,
                            showDivider = index != accounts.lastIndex,
                            onLogout = { pendingLogout = account },
                            onDelete = { pendingDelete = account },
                        )
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    pendingDelete?.let { account ->
        val displayName = account.uname?.takeIf { it.isNotBlank() }
            ?.let { "$it（UID ${account.accountId}）" }
            ?: "UID ${account.accountId}"
        GlassConfirmDialog(
            title = "移除本地账号",
            message = "将从本机移除 $displayName 的登录凭据，并清除其占用的所有登录角色；不会自动注销服务端会话。",
            confirmText = "移除",
            onConfirm = {
                pendingDelete = null
                runAction("已移除本地账号") { repo.deleteAccount(account.accountId) }
            },
            onDismiss = { pendingDelete = null },
            destructive = true,
        )
    }

    pendingLogout?.let { account ->
        val displayName = account.uname?.takeIf { it.isNotBlank() }
            ?.let { "$it（UID ${account.accountId}）" }
            ?: "UID ${account.accountId}"
        GlassConfirmDialog(
            title = "退出登录",
            message = "将影响的账号：$displayName\n\n仅退出本机：只清除本机凭据与角色槽位，不影响服务端会话。\n退出登录：同时尝试注销服务端会话，并清除本机凭据。",
            confirmText = "退出登录",
            onConfirm = {
                pendingLogout = null
                runAction("已退出账号") { app.loginGateway.logoutAccount(account.accountId) }
            },
            onDismiss = { pendingLogout = null },
            destructive = true,
            extraContent = {
                GlassButton(
                    text = "仅退出本机",
                    prominent = false,
                    fillWidth = true,
                    onClick = {
                        pendingLogout = null
                        runAction("已退出本机") { repo.logoutAccount(account.accountId) }
                    },
                )
            },
        )
    }
}

@Composable
private fun AccountGroup(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        AccountSectionHeader(title = title, subtitle = subtitle)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = Corners.lg,
            color = colors.inset,
            content = content,
        )
    }
}

@Composable
private fun DangerGroup(
    title: String,
    subtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        AccountSectionHeader(title = title, subtitle = subtitle, titleColor = colors.warning)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = Corners.lg,
            color = colors.warning.copy(alpha = 0.08f),
            content = content,
        )
    }
}

@Composable
private fun AccountSectionHeader(
    title: String,
    subtitle: String? = null,
    titleColor: Color = ExtendedTheme.colors.text,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(text = title, style = TextStyles.label, color = titleColor)
        if (subtitle != null) {
            Text(text = subtitle, style = TextStyles.caption, color = colors.textSecondary)
        }
    }
}

@Composable
private fun AccountRow(
    account: AccountSummary,
    busy: Boolean,
    showDivider: Boolean,
    onSwitchMain: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AccountAvatar(face = account.face, label = account.uname ?: "账", size = 40.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.uname?.takeIf { it.isNotBlank() } ?: "账号 ${account.accountId}",
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "UID ${account.accountId}",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                }
                if (account.isMain) {
                    Box(
                        modifier = Modifier
                            .clip(Corners.full)
                            .background(colors.background, Corners.full)
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "主账号",
                            style = TextStyles.footnote,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (account.roles.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "角色：" + account.roles.joinToString(" · ") { it.label },
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!account.isMain) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GlassButton(
                        text = "设为主账号",
                        prominent = true,
                        enabled = !busy,
                        onClick = onSwitchMain,
                    )
                }
            }
        }
        if (showDivider) {
            androidx.compose.material.Divider(
                color = colors.divider,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }
}

@Composable
private fun DangerAccountRow(
    account: AccountSummary,
    busy: Boolean,
    showDivider: Boolean,
    onLogout: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AccountAvatar(face = account.face, label = account.uname ?: "账", size = 36.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account.uname?.takeIf { it.isNotBlank() } ?: "账号 ${account.accountId}",
                        style = TextStyles.nameCompact,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "UID ${account.accountId}" + if (account.isMain) " · 当前主账号" else "",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DangerActionButton(text = "退出登录", enabled = !busy, onClick = onLogout)
                DangerActionButton(text = "移除本地账号", enabled = !busy, onClick = onDelete)
            }
        }
        if (showDivider) {
            androidx.compose.material.Divider(
                color = colors.divider,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun DangerActionButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val shape = SmoothCornerShape.Capsule
    Box(
        modifier = Modifier
            .heightIn(min = Dimens.MinTouchTarget)
            .pressScale(interaction)
            .clip(shape)
            .background(colors.warning.copy(alpha = if (enabled) 0.14f else 0.06f), shape)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(shape),
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label,
            color = if (enabled) colors.warning else colors.textDisabled,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RoleSlotRow(
    slot: RoleSlotState,
    accounts: List<AccountSummary>,
    mainLoggedIn: Boolean,
    expanded: Boolean,
    busy: Boolean,
    showDivider: Boolean,
    onToggleMenu: () -> Unit,
    onShareMain: () -> Unit,
    onAnonymous: () -> Unit,
    onPickAccount: (Long) -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = slot.role.label, style = TextStyles.label, color = colors.text)
                Text(
                    text = roleDescription(slot),
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
            }
            val menuAvailable = slot.role != AccountRole.Main &&
                (mainLoggedIn || accounts.isNotEmpty() || slot.role == AccountRole.History)
            if (menuAvailable) {
                Box {
                    GlassButton(
                        text = "设置",
                        prominent = false,
                        enabled = !busy,
                        onClick = onToggleMenu,
                    )
                    GlassDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = onToggleMenu,
                    ) {
                        if (mainLoggedIn && slot.role != AccountRole.Main) {
                            GlassDropdownItem(
                                text = if (slot.role == AccountRole.History) "跟随主账号" else "与主账号共享",
                                selected = slot.mode == RoleSlotMode.SharedWithMain,
                                onClick = onShareMain,
                            )
                        }
                        if (slot.role != AccountRole.Main) {
                            GlassDropdownItem(
                                text = if (slot.role == AccountRole.History) "匿名（无痕，不记录历史）" else "匿名（游客）",
                                selected = slot.mode == RoleSlotMode.Anonymous,
                                onClick = onAnonymous,
                            )
                        }
                        if (slot.role != AccountRole.Main) {
                            accounts.forEach { account ->
                                GlassDropdownItem(
                                    text = "使用 ${account.uname ?: "UID ${account.accountId}"}" +
                                        if (slot.accountId == account.accountId) "（当前）" else "",
                                    selected = slot.accountId == account.accountId &&
                                        slot.mode == RoleSlotMode.Independent,
                                    onClick = { onPickAccount(account.accountId) },
                                )
                            }
                        }
                    }
                }
            }
        }
        if (showDivider) {
            androidx.compose.material.Divider(
                color = colors.divider,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

private fun roleDescription(slot: RoleSlotState): String {
    val identity = when {
        slot.accountId == null -> "匿名"
        slot.displayName != null -> "${slot.displayName}（${slot.accountId}）"
        else -> "UID ${slot.accountId}"
    }
    val mode = when (slot.mode) {
        RoleSlotMode.SharedWithMain -> if (slot.role == AccountRole.History) "跟随主账号" else "共享主账号"
        RoleSlotMode.Independent -> if (slot.role == AccountRole.Main) "主账号" else "独立账号"
        RoleSlotMode.Anonymous -> "匿名"
    }
    val purpose = when (slot.role) {
        AccountRole.Main -> "点赞、投币、收藏和评论"
        AccountRole.Recommend -> "影响首页推荐内容"
        AccountRole.Video -> "用于获取视频播放地址"
        AccountRole.History -> if (slot.mode == RoleSlotMode.Anonymous) {
            "读取主账号历史，播放时不新增记录"
        } else "查看并同步观看进度"
    }
    return listOfNotNull(mode, identity.takeIf { slot.accountId != null }, purpose).joinToString(" · ")
}

@Composable
private fun LoginRecordRow(record: LoginRecordEntry, showDivider: Boolean) {
    val colors = ExtendedTheme.colors
    val methodLabel = runCatching { LoginMethod.valueOf(record.method).label }.getOrDefault(record.method)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${methodLabel}登录 · ${if (record.success) "成功" else "未完成"}",
                    style = TextStyles.bodyCompact,
                    color = if (record.success) colors.text else colors.warning,
                )
                val identity = record.uname?.takeIf { it.isNotBlank() }
                    ?: record.accountId?.let { "UID $it" }
                    ?: "未登录"
                Text(
                    text = listOf(identity, record.detail.orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
            }
            Text(
                text = formatTimestamp(record.timestampMs),
                style = TextStyles.caption,
                color = colors.textSecondary,
            )
        }
        if (showDivider) {
            androidx.compose.material.Divider(
                color = colors.divider,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

@Composable
private fun SecurityLine(title: String, detail: String) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(text = title, style = TextStyles.caption, color = colors.text)
        if (detail.isNotBlank()) {
            Text(text = detail, style = TextStyles.footnote, color = colors.textSecondary)
        }
    }
}

@Composable
private fun AccountAvatar(face: String?, label: String, size: androidx.compose.ui.unit.Dp) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        GlassAvatar(initials = label.takeIf { it.isNotBlank() } ?: "账", size = size)
        if (!face.isNullOrBlank()) {
            val context = LocalContext.current
            val imageLoader = remember(context) { AppImageLoader.get(context) }
            AsyncImage(
                model = ImageRequest.Builder(context).data(face).crossfade(false).build(),
                imageLoader = imageLoader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        }
    }
}

private fun formatTimestamp(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    return runCatching {
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }.getOrDefault("")
}
