package dev.biliglass.feature.account

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.account.AccountRoleRepository
import dev.biliglass.data.account.CookieStringParser
import dev.biliglass.data.account.LoginCapabilities
import dev.biliglass.data.account.LoginMethod
import dev.biliglass.data.account.QrPollOutcome
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Web
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun LoginScreen(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val accountRepo = remember(app) {
        AccountRoleRepository(app.accountStore, File(app.filesDir, "account"))
    }
    val capabilities = remember(app) { app.loginGateway.capabilities() }
    var method by remember { mutableStateOf(LoginMethod.Qr) }

    var loading by remember { mutableStateOf(false) }
    var qrUrl by remember { mutableStateOf<String?>(null) }
    var qrStatus by remember { mutableStateOf("正在生成二维码…") }
    var qrStatusIsError by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var expired by remember { mutableStateOf(false) }
    var qrGeneration by remember { mutableIntStateOf(0) }
    var qrJob by remember { mutableStateOf<Job?>(null) }

    var cookieText by remember { mutableStateOf("") }
    var cookieLoading by remember { mutableStateOf(false) }
    var cookieStatus by remember { mutableStateOf("") }
    var cookieError by remember { mutableStateOf<String?>(null) }
    var cookieToken by remember { mutableIntStateOf(0) }

    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var passwordLoading by remember { mutableStateOf(false) }
    var passwordStatus by remember { mutableStateOf("") }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var passwordBlocked by remember { mutableStateOf(false) }
    var passwordToken by remember { mutableIntStateOf(0) }

    var phone by remember { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var smsCaptchaKey by remember { mutableStateOf<String?>(null) }
    var smsSent by remember { mutableStateOf(false) }
    var smsSentAt by remember { mutableStateOf<Long?>(null) }
    var smsCooldown by remember { mutableIntStateOf(0) }
    var smsBlocked by remember { mutableStateOf(false) }
    var smsSending by remember { mutableStateOf(false) }
    var smsLoggingIn by remember { mutableStateOf(false) }
    var smsStatus by remember { mutableStateOf("") }
    var smsError by remember { mutableStateOf<String?>(null) }
    var smsToken by remember { mutableIntStateOf(0) }
    var formJob by remember { mutableStateOf<Job?>(null) }

    fun cancelActiveRequests() {
        qrJob?.cancel()
        qrGeneration++
        formJob?.cancel()
        cookieToken++
        passwordToken++
        smsToken++
    }

    fun selectMethod(next: LoginMethod) {
        if (next == method) return
        cancelActiveRequests()
        cookieLoading = false
        cookieError = null
        passwordLoading = false
        passwordBlocked = false
        passwordError = null
        smsSending = false
        smsLoggingIn = false
        smsBlocked = false
        smsError = null
        method = next
    }

    fun refreshQr() {
        qrJob?.cancel()
        val token = ++qrGeneration
        loading = true
        qrStatusIsError = false
        expired = false
        confirmed = false
        qrUrl = null
        qrStatus = "正在生成二维码…"
        qrJob = scope.launch {
            val generated = try {
                app.loginGateway.generateQr()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("二维码生成失败，请刷新重试", "qr-generate-unexpected"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "qr-generate-unexpected",
                )
            }
            if (token != qrGeneration) return@launch
            val qr = when (generated) {
                is ApiResult.Failure -> {
                    loading = false
                    qrStatusIsError = true
                    qrStatus = qrFailureStatus(generated.error)
                    return@launch
                }
                is ApiResult.Success -> generated.value
            }
            loading = false
            qrUrl = qr.url
            qrStatus = "等待扫码"
            while (true) {
                delay(2_000L)
                if (token != qrGeneration) return@launch
                val polled = try {
                    app.loginGateway.pollQr(qr.qrCodeKey)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    ApiResult.Failure(
                        error = DomainError.ProtocolFailure("登录轮询异常，请刷新二维码重试", "qr-poll-unexpected"),
                        layer = FailureLayer.Protocol,
                        diagnostic = "qr-poll-unexpected",
                    )
                }
                if (token != qrGeneration) return@launch
                when (polled) {
                    is ApiResult.Failure -> {
                        qrUrl = null
                        qrStatusIsError = true
                        qrStatus = qrFailureStatus(polled.error)
                        return@launch
                    }
                    is ApiResult.Success -> when (val outcome = polled.value) {
                        QrPollOutcome.Waiting -> {
                            qrStatusIsError = false
                            qrStatus = "等待扫码"
                        }
                        QrPollOutcome.Scanned -> {
                            qrStatusIsError = false
                            qrStatus = "已扫码，请在手机上确认登录"
                        }
                        QrPollOutcome.Expired -> {
                            expired = true
                            qrStatusIsError = false
                            qrStatus = "二维码已过期"
                            return@launch
                        }
                        is QrPollOutcome.Confirmed -> {
                            confirmed = true
                            qrStatusIsError = false
                            qrStatus = "登录成功，正在返回…"
                            runCatching {
                                accountRepo.recordLogin(LoginMethod.Qr, true, outcome.accountId, outcome.profile?.uname)
                                outcome.profile?.let { accountRepo.rememberProfile(it) }
                            }
                            delay(600L)
                            if (token != qrGeneration) return@launch
                            navigator.navigateUp()
                            return@launch
                        }
                    }
                }
            }
        }
    }

    fun submitCookie() {
        val raw = cookieText.trim()
        if (raw.isEmpty() || cookieLoading) return
        formJob?.cancel()
        val token = ++cookieToken
        cookieLoading = true
        cookieError = null
        cookieStatus = "正在校验 Cookie…"
        formJob = scope.launch {
            val result = try {
                app.loginGateway.importCookie(raw)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("Cookie 校验异常，请重试", "cookie-unexpected"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "cookie-unexpected",
                )
            }
            if (token != cookieToken) return@launch
            cookieLoading = false
            when (result) {
                is ApiResult.Failure -> {
                    cookieError = loginErrorMessage(result.error)
                    cookieStatus = ""
                    val failedAccountId = CookieStringParser.parse(raw)["DedeUserID"]?.toLongOrNull()
                    runCatching {
                        accountRepo.recordLogin(
                            LoginMethod.Cookie,
                            false,
                            failedAccountId?.takeIf { it > 0L },
                            detail = "Cookie 校验未通过",
                        )
                    }
                }
                is ApiResult.Success -> {
                    val session = result.value
                    cookieStatus = "登录成功，正在返回…"
                    runCatching {
                        accountRepo.recordLogin(LoginMethod.Cookie, true, session.accountId, session.profile?.uname)
                        session.profile?.let { accountRepo.rememberProfile(it) }
                    }
                    cookieText = ""
                    delay(500L)
                    if (token != cookieToken) return@launch
                    navigator.navigateUp()
                }
            }
        }
    }

    fun submitPassword() {
        val name = username.trim()
        if (name.isEmpty() || password.isEmpty() || passwordBlocked || passwordLoading) return
        formJob?.cancel()
        val token = ++passwordToken
        passwordLoading = true
        passwordError = null
        passwordStatus = "正在登录…"
        formJob = scope.launch {
            val result = try {
                app.loginGateway.loginWithPassword(name, password)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("登录异常，请重试", "password-unexpected"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "password-unexpected",
                )
            }
            if (token != passwordToken) return@launch
            passwordLoading = false
            when (result) {
                is ApiResult.Failure -> {
                    passwordError = loginErrorMessage(result.error)
                    if (result.error is DomainError.Verification) passwordBlocked = true
                    passwordStatus = ""
                    runCatching {
                        accountRepo.recordLogin(LoginMethod.Password, false, null, detail = "密码登录未完成")
                    }
                }
                is ApiResult.Success -> {
                    val session = result.value
                    passwordStatus = "登录成功，正在返回…"
                    password = ""
                    runCatching {
                        accountRepo.recordLogin(LoginMethod.Password, true, session.accountId, session.profile?.uname)
                        session.profile?.let { accountRepo.rememberProfile(it) }
                    }
                    delay(500L)
                    if (token != passwordToken) return@launch
                    navigator.navigateUp()
                }
            }
        }
    }

    fun sendSms() {
        val tel = phone.trim()
        if (tel.isEmpty() || smsSending || smsBlocked || smsCooldown > 0) return
        formJob?.cancel()
        val token = ++smsToken
        smsSending = true
        smsError = null
        smsStatus = "正在发送验证码…"
        formJob = scope.launch {
            val result = try {
                app.loginGateway.sendSmsCode(tel)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("验证码发送异常，请重试", "sms-send-unexpected"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "sms-send-unexpected",
                )
            }
            if (token != smsToken) return@launch
            smsSending = false
            when (result) {
                is ApiResult.Failure -> {
                    smsError = loginErrorMessage(result.error)
                    if (result.error is DomainError.Verification) smsBlocked = true
                    smsStatus = ""
                }
                is ApiResult.Success -> {
                    smsCaptchaKey = result.value.captchaKey
                    smsSent = true
                    smsSentAt = System.currentTimeMillis()
                    smsCooldown = 60
                    smsStatus = result.value.message.ifBlank { "验证码已发送" }
                }
            }
        }
    }

    fun submitSmsLogin() {
        val tel = phone.trim()
        val code = smsCode.trim()
        if (tel.isEmpty() || code.isEmpty() || smsBlocked || smsLoggingIn) return
        val sentAt = smsSentAt
        if (!smsSent || sentAt == null) {
            smsError = "请先获取验证码"
            return
        }
        if (System.currentTimeMillis() - sentAt > 5 * 60 * 1000L) {
            smsSent = false
            smsCaptchaKey = null
            smsError = "验证码已过期，请重新获取"
            return
        }
        formJob?.cancel()
        val token = ++smsToken
        smsLoggingIn = true
        smsError = null
        smsStatus = "正在验证并登录…"
        formJob = scope.launch {
            val result = try {
                app.loginGateway.loginBySms(tel, code, smsCaptchaKey)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure("短信登录异常，请重试", "sms-login-unexpected"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "sms-login-unexpected",
                )
            }
            if (token != smsToken) return@launch
            smsLoggingIn = false
            when (result) {
                is ApiResult.Failure -> {
                    smsError = loginErrorMessage(result.error)
                    if (result.error is DomainError.Verification) smsBlocked = true
                    smsStatus = ""
                    runCatching {
                        accountRepo.recordLogin(LoginMethod.Sms, false, null, detail = "短信登录未完成")
                    }
                }
                is ApiResult.Success -> {
                    val session = result.value
                    smsStatus = "登录成功，正在返回…"
                    smsCode = ""
                    runCatching {
                        accountRepo.recordLogin(LoginMethod.Sms, true, session.accountId, session.profile?.uname)
                        session.profile?.let { accountRepo.rememberProfile(it) }
                    }
                    delay(500L)
                    if (token != smsToken) return@launch
                    navigator.navigateUp()
                }
            }
        }
    }

    LaunchedEffect(method) {
        if (method == LoginMethod.Qr) {
            refreshQr()
        } else {
            qrJob?.cancel()
            qrGeneration++
        }
    }

    val smsCoolingDown = smsCooldown > 0
    LaunchedEffect(smsCoolingDown) {
        while (smsCooldown > 0) {
            delay(1_000L)
            smsCooldown = (smsCooldown - 1).coerceAtLeast(0)
        }
    }

    DisposableEffect(Unit) {
        onDispose { cancelActiveRequests() }
    }

    val title = when (method) {
        LoginMethod.Qr -> "扫码登录"
        LoginMethod.Cookie -> "Cookie 登录"
        LoginMethod.Password -> "密码登录"
        LoginMethod.Sms -> "短信登录"
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = { Text(title) },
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
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(padding)) {
            val viewportHeight = maxHeight
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = viewportHeight)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top,
            ) {
                LoginModeSelector(
                    current = method,
                    capabilities = capabilities,
                    onSelect = ::selectMethod,
                )
                Spacer(Modifier.height(12.dp))
                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = Corners.lg,
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(
                            horizontal = if (method == LoginMethod.Qr) 16.dp else 18.dp,
                            vertical = if (method == LoginMethod.Qr) 16.dp else 18.dp,
                        ),
                        horizontalAlignment = if (method == LoginMethod.Qr) Alignment.CenterHorizontally else Alignment.Start,
                    ) {
                        when (method) {
                            LoginMethod.Qr -> QrLoginContent(
                                loading = loading,
                                qrUrl = qrUrl,
                                statusText = qrStatus,
                                statusIsError = qrStatusIsError,
                                expired = expired,
                                confirmed = confirmed,
                                onRefresh = ::refreshQr,
                            )
                            LoginMethod.Cookie -> CookieLoginContent(
                                value = cookieText,
                                onValueChange = { cookieText = it },
                                loading = cookieLoading,
                                status = cookieStatus,
                                error = cookieError,
                                onSubmit = ::submitCookie,
                            )
                            LoginMethod.Password -> PasswordLoginContent(
                                username = username,
                                onUsernameChange = {
                                    username = it
                                    passwordBlocked = false
                                    passwordError = null
                                },
                                password = password,
                                onPasswordChange = {
                                    password = it
                                    passwordBlocked = false
                                    passwordError = null
                                },
                                loading = passwordLoading,
                                blocked = passwordBlocked,
                                status = passwordStatus,
                                error = passwordError,
                                onSubmit = ::submitPassword,
                                onUseCookie = { selectMethod(LoginMethod.Cookie) },
                            )
                            LoginMethod.Sms -> SmsLoginContent(
                                phone = phone,
                                onPhoneChange = {
                                    phone = it.filter(Char::isDigit).take(15)
                                    smsSent = false
                                    smsSentAt = null
                                    smsBlocked = false
                                    smsCaptchaKey = null
                                },
                                code = smsCode,
                                onCodeChange = { smsCode = it.filter(Char::isDigit).take(8) },
                                sending = smsSending,
                                loggingIn = smsLoggingIn,
                                sent = smsSent,
                                cooldown = smsCooldown,
                                blocked = smsBlocked,
                                status = smsStatus,
                                error = smsError,
                                onSend = ::sendSms,
                                onLogin = ::submitSmsLogin,
                                onUseCookie = { selectMethod(LoginMethod.Cookie) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "登录凭据使用系统 Keystore 加密保存，不写入日志；登录记录仅在本机保存账号与时间。",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(10.dp))
                GlassButton(
                    text = "打开安全中心",
                    prominent = false,
                    onClick = {
                        navigator.navigate(Web("https://security.bilibili.com/security/index.html"))
                    },
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "账号触发二次验证或风控时，可前往安全中心完成验证后改用 Cookie 导入。",
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun LoginModeSelector(
    current: LoginMethod,
    capabilities: LoginCapabilities,
    onSelect: (LoginMethod) -> Unit,
) {
    val colors = ExtendedTheme.colors
    val methods = listOf(
        LoginMethod.Qr to capabilities.qr,
        LoginMethod.Cookie to capabilities.cookie,
        LoginMethod.Password to capabilities.password,
        LoginMethod.Sms to capabilities.sms,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Corners.full)
            .background(colors.inset)
            .selectableGroup()
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        methods.forEach { (method, available) ->
            if (!available) return@forEach
            val selected = method == current
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = Dimens.MinTouchTarget)
                    .clip(Corners.full)
                    .background(if (selected) colors.emphasis else Color.Transparent, Corners.full)
                    .selectable(
                        selected = selected,
                        role = Role.Tab,
                        onClick = { onSelect(method) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = method.label,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyles.label,
                    color = if (selected) colors.onEmphasis else colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun QrLoginContent(
    loading: Boolean,
    qrUrl: String?,
    statusText: String,
    statusIsError: Boolean,
    expired: Boolean,
    confirmed: Boolean,
    onRefresh: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Text(
        text = "用另一台设备扫码",
        style = TextStyles.title,
        color = colors.text,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = "打开哔哩哔哩 App，扫描下方二维码",
        style = TextStyles.caption,
        color = colors.textSecondary,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(16.dp))
    if (qrUrl != null && !expired && !confirmed) {
        Box(
            modifier = Modifier
                .size(220.dp)
                .clip(Corners.md)
                .background(Color.White)
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            QrCode(url = qrUrl, modifier = Modifier.fillMaxSize())
        }
    } else {
        Box(
            modifier = Modifier
                .size(220.dp)
                .clip(Corners.md)
                .background(colors.card),
            contentAlignment = Alignment.Center,
        ) {
            when {
                loading || confirmed -> CircularProgressIndicator(color = colors.accent)
                else -> Text(
                    text = if (expired) "二维码已过期" else "二维码不可用",
                    style = TextStyles.body,
                    color = colors.textSecondary,
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = statusText,
            style = TextStyles.bodyCompact,
            color = if (statusIsError) colors.warning else colors.text,
            textAlign = TextAlign.Center,
        )
    }
    Spacer(Modifier.height(12.dp))
    GlassButton(
        text = "刷新二维码",
        prominent = statusIsError || expired,
        onClick = onRefresh,
    )
}

@Composable
private fun CookieLoginContent(
    value: String,
    onValueChange: (String) -> Unit,
    loading: Boolean,
    status: String,
    error: String?,
    onSubmit: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    var visible by remember { mutableStateOf(true) }
    LoginIntro(
        title = "粘贴浏览器 Cookie",
        detail = "需包含 SESSDATA、bili_jct 与 DedeUserID，可直接粘贴完整的 Cookie 请求头。",
    )
    Spacer(Modifier.height(14.dp))
    LoginTextField(
        value = value,
        onValueChange = onValueChange,
        label = "Cookie 请求头",
        placeholder = "SESSDATA=...; bili_jct=...; DedeUserID=...",
        minHeight = 128.dp,
        maxLines = 6,
        enabled = !loading,
        keyboardType = KeyboardType.Ascii,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        imeAction = ImeAction.Done,
        onImeAction = { onSubmit() },
        trailing = if (value.isNotEmpty()) {
            {
                LoginFieldAction(
                    text = if (visible) "隐藏" else "显示",
                    enabled = !loading,
                    onClick = { visible = !visible },
                )
            }
        } else {
            null
        },
    )
    Spacer(Modifier.height(12.dp))
    LoginStatusLine(status = status, error = error)
    Spacer(Modifier.height(12.dp))
    GlassButton(
        text = if (loading) "校验中…" else "Cookie 登录",
        prominent = true,
        enabled = !loading && value.isNotBlank(),
        onClick = onSubmit,
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = "导入后会自动校验有效性，无效 Cookie 不会覆盖现有登录状态。",
        style = TextStyles.caption,
        color = colors.textSecondary,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun PasswordLoginContent(
    username: String,
    onUsernameChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    loading: Boolean,
    blocked: Boolean,
    status: String,
    error: String?,
    onSubmit: () -> Unit,
    onUseCookie: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val passwordFocus = remember { FocusRequester() }
    var passwordVisible by remember { mutableStateOf(false) }
    LoginIntro(
        title = "账号密码登录",
        detail = "输入手机号、邮箱或用户名登录；如触发二次安全验证请按提示完成。",
    )
    Spacer(Modifier.height(14.dp))
    LoginTextField(
        value = username,
        onValueChange = onUsernameChange,
        label = "账号",
        placeholder = "手机号 / 邮箱 / 用户名",
        enabled = !loading && !blocked,
        keyboardType = KeyboardType.Text,
        imeAction = ImeAction.Next,
        onImeAction = { passwordFocus.requestFocus() },
    )
    Spacer(Modifier.height(10.dp))
    LoginTextField(
        value = password,
        onValueChange = onPasswordChange,
        label = "密码",
        placeholder = "输入密码",
        modifier = Modifier.focusRequester(passwordFocus),
        enabled = !loading && !blocked,
        keyboardType = KeyboardType.Password,
        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
        imeAction = ImeAction.Done,
        onImeAction = { onSubmit() },
        trailing = {
            LoginFieldAction(
                text = if (passwordVisible) "隐藏" else "显示",
                enabled = !loading && !blocked,
                onClick = { passwordVisible = !passwordVisible },
            )
        },
    )
    Spacer(Modifier.height(12.dp))
    LoginStatusLine(status = status, error = error)
    if (blocked) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = "当前密码登录需要完成安全验证，无法在此完成。请改用扫码或 Cookie 导入。",
            style = TextStyles.caption,
            color = colors.warning,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        GlassButton(text = "改用 Cookie 导入", prominent = false, onClick = onUseCookie)
    }
    Spacer(Modifier.height(12.dp))
    GlassButton(
        text = if (loading) "登录中…" else "密码登录",
        prominent = true,
        enabled = !loading && !blocked && username.isNotBlank() && password.isNotEmpty(),
        onClick = onSubmit,
    )
    Spacer(Modifier.height(10.dp))
    Text(
        text = "遇到安全验证时，请改用扫码登录或 Cookie 导入。",
        style = TextStyles.caption,
        color = colors.textSecondary,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun SmsLoginContent(
    phone: String,
    onPhoneChange: (String) -> Unit,
    code: String,
    onCodeChange: (String) -> Unit,
    sending: Boolean,
    loggingIn: Boolean,
    sent: Boolean,
    cooldown: Int,
    blocked: Boolean,
    status: String,
    error: String?,
    onSend: () -> Unit,
    onLogin: () -> Unit,
    onUseCookie: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val codeFocus = remember { FocusRequester() }
    LoginIntro(
        title = "短信验证码登录",
        detail = "输入手机号获取短信验证码登录；如触发图形验证，可改用扫码或 Cookie 登录。",
    )
    Spacer(Modifier.height(14.dp))
    LoginTextField(
        value = phone,
        onValueChange = onPhoneChange,
        label = "手机号",
        placeholder = "中国大陆 +86",
        enabled = !sending && !loggingIn,
        keyboardType = KeyboardType.Phone,
        imeAction = ImeAction.Next,
        onImeAction = { codeFocus.requestFocus() },
    )
    Spacer(Modifier.height(8.dp))
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        GlassButton(
            text = when {
                sending -> "发送中…"
                blocked -> "需要安全验证"
                cooldown > 0 -> "重新发送（${cooldown}s）"
                sent -> "重新发送验证码"
                else -> "发送验证码"
            },
            prominent = false,
            enabled = !sending && !blocked && cooldown == 0 && phone.isNotBlank(),
            onClick = onSend,
        )
    }
    Spacer(Modifier.height(10.dp))
    LoginTextField(
        value = code,
        onValueChange = onCodeChange,
        label = "验证码",
        placeholder = "6 位短信验证码",
        modifier = Modifier.focusRequester(codeFocus),
        enabled = !loggingIn && !blocked,
        keyboardType = KeyboardType.Number,
        imeAction = ImeAction.Done,
        onImeAction = { onLogin() },
    )
    Spacer(Modifier.height(12.dp))
    LoginStatusLine(status = status, error = error)
    if (blocked) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = "当前短信登录需要完成安全验证，无法在此完成。请改用扫码或 Cookie 导入。",
            style = TextStyles.caption,
            color = colors.warning,
            textAlign = TextAlign.Start,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        GlassButton(text = "改用 Cookie 导入", prominent = false, onClick = onUseCookie)
    }
    Spacer(Modifier.height(12.dp))
    GlassButton(
        text = if (loggingIn) "登录中…" else "短信登录",
        prominent = true,
        enabled = !loggingIn && !blocked && sent && phone.isNotBlank() && code.isNotBlank(),
        onClick = onLogin,
    )
}

@Composable
private fun LoginIntro(title: String, detail: String) {
    val colors = ExtendedTheme.colors
    Text(
        text = title,
        style = TextStyles.title,
        color = colors.text,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(6.dp))
    Text(
        text = detail,
        style = TextStyles.caption,
        color = colors.textSecondary,
        textAlign = TextAlign.Start,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun LoginStatusLine(status: String, error: String?) {
    val colors = ExtendedTheme.colors
    val message = error ?: status.takeIf { it.isNotBlank() }
    Box(
        modifier = Modifier.fillMaxWidth().heightIn(min = 22.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (message != null) {
            Text(
                text = message,
                style = TextStyles.bodyCompact,
                color = if (error != null) colors.warning else colors.text,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LoginFieldAction(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .size(Dimens.MinTouchTarget)
            .clip(Corners.full)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = TextStyles.label,
            color = if (enabled) colors.accent else colors.textDisabled,
            maxLines = 1,
        )
    }
}

@Composable
private fun LoginTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    minHeight: Dp = 48.dp,
    maxLines: Int = 1,
    enabled: Boolean = true,
    keyboardType: KeyboardType = KeyboardType.Text,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = ExtendedTheme.colors
    val minTouchHeight = if (minHeight < Dimens.MinTouchTarget) Dimens.MinTouchTarget else minHeight
    Column(modifier = modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                text = label,
                style = TextStyles.label,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
            )
        }
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = enabled,
            singleLine = maxLines == 1,
            maxLines = maxLines,
            textStyle = TextStyles.bodyCompact.copy(color = if (enabled) colors.text else colors.textDisabled),
            cursorBrush = SolidColor(colors.accent),
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
            keyboardActions = KeyboardActions(
                onDone = { onImeAction?.invoke() },
                onNext = { onImeAction?.invoke() },
            ),
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { innerTextField ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = minTouchHeight)
                        .clip(Corners.md)
                        .background(colors.background)
                        .padding(
                            start = 14.dp,
                            end = if (trailing == null) 14.dp else 2.dp,
                            top = 8.dp,
                            bottom = 8.dp,
                        ),
                    verticalAlignment = if (maxLines == 1) Alignment.CenterVertically else Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                        contentAlignment = if (maxLines == 1) Alignment.CenterStart else Alignment.TopStart,
                    ) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = TextStyles.bodyCompact,
                                color = colors.textSecondary,
                            )
                        }
                        innerTextField()
                    }
                    trailing?.invoke()
                }
            },
        )
    }
}

private fun loginErrorMessage(error: DomainError): String = when (error) {
    is DomainError.Verification -> {
        val reason = error.message.takeIf { it.isNotBlank() && it != "需要验证" }
        if (reason != null) {
            "需要安全验证：$reason。请改用扫码登录或 Cookie 导入。"
        } else {
            "需要安全验证，请改用扫码登录或 Cookie 导入。"
        }
    }
    is DomainError.LoginExpired -> error.message.ifBlank { "登录已过期，请重新登录" }
    is DomainError.Offline, is DomainError.Timeout -> "网络异常，请检查连接后重试"
    is DomainError.RateLimited -> error.message.ifBlank { "操作过于频繁，请稍后重试" }
    else -> error.message.ifBlank { "登录失败，请重试" }
}

private fun qrFailureStatus(error: DomainError): String = when (error) {
    is DomainError.Offline, is DomainError.Timeout -> "网络异常，请检查连接后刷新二维码"
    else -> error.message.ifBlank { "登录失败，请刷新二维码重试" }
}

@Composable
private fun QrCode(url: String, modifier: Modifier = Modifier) {
    val matrix = remember(url) {
        runCatching {
            QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 0, 0)
        }.getOrNull()
    }
    if (matrix == null) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text("二维码生成失败", style = TextStyles.caption, color = Color.Black)
        }
        return
    }
    Canvas(modifier = modifier) {
        val cells = matrix.width
        if (cells <= 0) return@Canvas
        val cell = size.width / cells
        drawRect(Color.White, size = size)
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix.get(x, y)) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(x * cell, y * cell),
                        size = Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}
