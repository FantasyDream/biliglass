package dev.biliglass.feature.shell

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.SessionSnapshot
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LinkResolution
import dev.biliglass.navigation.LinkResolver
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.UnknownLinkPolicy
import dev.biliglass.navigation.Web
import dev.biliglass.platform.android.SystemBrowser
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.URI
import java.util.Locale

/** Pure navigation/cookie policy kept separate from Android WebView for JVM tests. */
object WebViewPolicy {
    val cookieDomains: List<String> = listOf("bilibili.com", "b23.tv")

    sealed interface NavigationDecision {
        data object LoadInWebView : NavigationDecision
        data object OpenExternal : NavigationDecision
        data object BlockUnsupported : NavigationDecision
    }

    private val schemePattern = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val externalSchemes = setOf("mailto", "tel", "sms", "intent", "market", "bilibili")

    fun normalizeInitialUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return trimmed
        if (schemePattern.containsMatchIn(trimmed)) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        if (trimmed.looksLikeHost()) return "https://$trimmed"
        return trimmed
    }

    fun isControlledHost(host: String?): Boolean {
        val normalized = host?.trim()?.trimEnd('.')?.lowercase(Locale.ROOT) ?: return false
        if (normalized.isEmpty()) return false
        return cookieDomains.any { domain ->
            normalized == domain || normalized.endsWith(".$domain")
        }
    }

    fun decide(rawUrl: String?): NavigationDecision {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return NavigationDecision.BlockUnsupported
        val scheme = schemePattern.find(trimmed)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
            ?: return NavigationDecision.BlockUnsupported
        return when (scheme) {
            "about" -> if (trimmed.equals("about:blank", ignoreCase = true)) {
                NavigationDecision.LoadInWebView
            } else {
                NavigationDecision.BlockUnsupported
            }
            "javascript", "file", "content", "chrome", "view-source" -> NavigationDecision.BlockUnsupported
            "http", "https" -> {
                val host = runCatching { URI(trimmed).host }.getOrNull()
                if (isControlledHost(host)) NavigationDecision.LoadInWebView else NavigationDecision.OpenExternal
            }
            in externalSchemes -> NavigationDecision.OpenExternal
            else -> NavigationDecision.OpenExternal
        }
    }

    /** Host-only display label; URL queries are deliberately never shown or logged. */
    fun displayHost(rawUrl: String?): String {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return "网页"
        val host = runCatching { URI(trimmed).host }.getOrNull()
        if (!host.isNullOrBlank()) return host.removePrefix("www.").take(80)
        val scheme = schemePattern.find(trimmed)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT)
        return if (scheme.isNullOrBlank()) "网页" else "$scheme 链接"
    }

    fun safeExternalUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val scheme = schemePattern.find(trimmed)?.groupValues?.getOrNull(1)?.lowercase(Locale.ROOT) ?: return null
        if (scheme in setOf("javascript", "file", "content", "view-source")) return null
        return trimmed
    }

    fun readableWebError(errorCode: Int): String = when (errorCode) {
        -2 -> "无法解析网页地址"
        -6 -> "无法连接到网站"
        -8 -> "网页加载超时"
        -11 -> "HTTPS 安全连接失败"
        -10 -> "网页使用了不支持的地址格式"
        -9 -> "网页重定向次数过多"
        -7 -> "读取网页内容失败"
        else -> "网页加载失败"
    }

    fun safeDownloadFileName(url: String, contentDisposition: String?, mimeType: String?): String {
        val disposition = contentDisposition.orEmpty()
        val encodedName = Regex("filename\\*\\s*=\\s*UTF-8''([^;]+)", RegexOption.IGNORE_CASE)
            .find(disposition)?.groupValues?.getOrNull(1)
        val quotedName = Regex("filename\\s*=\\s*\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
            .find(disposition)?.groupValues?.getOrNull(1)
        val urlName = runCatching { URI(url).path }.getOrNull()?.substringAfterLast('/')
        val guessed = encodedName ?: quotedName ?: urlName?.takeIf { it.isNotBlank() } ?: when {
            mimeType?.startsWith("image/") == true -> "download.jpg"
            mimeType == "application/pdf" -> "download.pdf"
            mimeType?.startsWith("video/") == true -> "download.mp4"
            else -> "download.bin"
        }
        val cleaned = guessed
            .replace(Regex("\\.{2,}"), "_")
            .replace(Regex("[\\/\\\\:*?\"<>|\\u0000-\\u001F]"), "_")
            .trim('.')
        if (cleaned.isBlank()) return "download.bin"
        if (cleaned.contains('.')) return cleaned.take(120)
        val extension = when {
            mimeType == "application/pdf" -> "pdf"
            mimeType?.startsWith("image/") == true -> "jpg"
            mimeType?.startsWith("video/") == true -> "mp4"
            mimeType?.startsWith("audio/") == true -> "mp3"
            else -> null
        } ?: return cleaned.take(120)
        val base = cleaned.take((120 - extension.length - 1).coerceAtLeast(1))
        return "$base.$extension"
    }

    private fun String.looksLikeHost(): Boolean {
        if (contains(' ')) return false
        val hostPart = substringBefore('/').substringBefore('?').substringBefore('#')
        return hostPart.contains('.') && !hostPart.startsWith('.')
    }
}

/** Keeps WebView's global cookie jar scoped to the current Main account without cross-account reuse. */
object WebViewCookieSync {
    @Volatile
    private var lastIdentity: String? = null

    @Volatile
    private var desiredIdentity: String? = null

    fun identity(accountId: Long?, epoch: Long): String =
        if (accountId == null) "anonymous:$epoch" else "account:$accountId:$epoch"

    fun sync(
        cookieManager: CookieManager,
        accountId: Long?,
        epoch: Long,
        cookies: Map<String, String>,
    ) {
        val identity = identity(accountId, epoch)
        if (lastIdentity == identity) return
        lastIdentity = identity
        desiredIdentity = identity
        runCatching {
            cookieManager.removeAllCookies { _ ->
                if (desiredIdentity == identity) {
                    if (accountId != null && cookies.isNotEmpty()) {
                        cookies.forEach { (name, value) ->
                            val safeName = safeCookieName(name)
                            val safeValue = safeCookieValue(value)
                            if (safeName != null && safeValue != null) {
                                setCookie(cookieManager, "https://www.bilibili.com/", ".bilibili.com", safeName, safeValue)
                                setCookie(cookieManager, "https://b23.tv/", ".b23.tv", safeName, safeValue)
                            }
                        }
                    }
                    runCatching { cookieManager.flush() }
                }
            }
        }
    }

    fun clear(cookieManager: CookieManager) {
        lastIdentity = null
        desiredIdentity = null
        runCatching { cookieManager.removeAllCookies { runCatching { cookieManager.flush() } } }
    }

    private fun setCookie(manager: CookieManager, url: String, domain: String, name: String, value: String) {
        runCatching { manager.setCookie(url, "$name=$value; Domain=$domain; Path=/; Secure; SameSite=Lax") }
    }

    private fun safeCookieName(name: String): String? =
        name.takeIf { Regex("[A-Za-z0-9_\\-]{1,80}").matches(it) }

    private fun safeCookieValue(value: String): String? =
        value.replace(Regex("[\\r\\n;]"), "").takeIf { it.isNotEmpty() }
}

@Composable
fun WebPage(url: String, modifier: Modifier = Modifier) {
    WebPageContent(url = url, task = false, modifier = modifier, onClose = null)
}

@Composable
fun WebPage(
    url: String,
    task: Boolean,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    WebPageContent(url = url, task = task, modifier = modifier, onClose = onClose)
}

@Composable
private fun WebPageContent(
    url: String,
    task: Boolean,
    modifier: Modifier,
    onClose: (() -> Unit)?,
) {
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val colors = ExtendedTheme.colors
    val app = context.applicationContext as? BiliGlassApp
    val fallbackSessions = remember { MutableStateFlow<Map<AccountRole, SessionSnapshot>>(emptyMap()) }
    val sessionsFlow = remember(app) { app?.accountStore?.sessions ?: fallbackSessions }
    val sessions by sessionsFlow.collectAsStateWithLifecycle()
    val mainSession = sessions[AccountRole.Main]
    val cookieManager = remember { runCatching { CookieManager.getInstance() }.getOrNull() }

    LaunchedEffect(mainSession?.accountId, mainSession?.epoch, mainSession?.isAuthenticated) {
        cookieManager?.let { manager ->
            WebViewCookieSync.sync(
                cookieManager = manager,
                accountId = mainSession?.accountId,
                epoch = mainSession?.epoch ?: 0L,
                cookies = mainSession?.credentials?.cookies.orEmpty(),
            )
        }
    }

    val loadUrl = remember(url) { WebViewPolicy.normalizeInitialUrl(url) }
    val initialDecision = remember(loadUrl) { WebViewPolicy.decide(loadUrl) }
    val initialHost = remember(loadUrl) { WebViewPolicy.displayHost(loadUrl) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var pageTitle by remember(loadUrl) { mutableStateOf(initialHost) }
    var progress by remember(loadUrl) { mutableIntStateOf(0) }
    var canGoBack by remember(loadUrl) { mutableStateOf(false) }
    var errorMessage by remember(loadUrl) { mutableStateOf<String?>(null) }
    var fallback by remember(loadUrl) { mutableStateOf(false) }
    var recreateNonce by remember(loadUrl) { mutableIntStateOf(0) }
    var currentUrl by remember(loadUrl) { mutableStateOf(loadUrl) }
    var navigationGeneration by remember(loadUrl) { mutableIntStateOf(0) }
    var committedGeneration by remember(loadUrl) { mutableIntStateOf(0) }
    var showSlowHint by remember(loadUrl) { mutableStateOf(false) }
    var showTimeoutRecovery by remember(loadUrl) { mutableStateOf(false) }
    var showMoreMenu by remember(loadUrl) { mutableStateOf(false) }

    LaunchedEffect(navigationGeneration, committedGeneration, errorMessage) {
        showSlowHint = false
        showTimeoutRecovery = false
        if (navigationGeneration <= 0 || committedGeneration >= navigationGeneration || errorMessage != null) {
            return@LaunchedEffect
        }
        delay(8_000L)
        if (committedGeneration < navigationGeneration && errorMessage == null) {
            showSlowHint = true
        }
        delay(7_000L)
        if (committedGeneration < navigationGeneration && errorMessage == null) {
            showTimeoutRecovery = true
        }
    }

    LaunchedEffect(loadUrl, initialDecision) {
        if (initialDecision is WebViewPolicy.NavigationDecision.OpenExternal) {
            WebViewPolicy.safeExternalUrl(loadUrl)?.let { openInBrowser(context, it) }
        }
    }

    fun leavePage() {
        if (task && onClose != null) {
            onClose()
            return
        }
        if (!navigator.navigateUp() && task) onClose?.invoke()
    }

    fun goBackOrLeave() {
        val view = webView
        if (view != null && view.canGoBack()) {
            errorMessage = null
            view.goBack()
            canGoBack = view.canGoBack()
        } else {
            leavePage()
        }
    }

    fun handleUrl(view: WebView, target: String?): Boolean {
        val normalized = target?.trim().orEmpty()
        if (normalized.startsWith("bilibili://", ignoreCase = true)) {
            when (val resolution = LinkResolver.resolve(normalized, UnknownLinkPolicy.Web)) {
                is LinkResolution.Open -> {
                    navigator.navigate(resolution.destination)
                    return true
                }
                is LinkResolution.ControlledWeb -> {
                    navigator.navigate(Web(resolution.url))
                    return true
                }
                is LinkResolution.External -> {
                    WebViewPolicy.safeExternalUrl(resolution.url)?.let { openInBrowser(context, it) }
                    return true
                }
                is LinkResolution.Rejected -> {
                    Toast.makeText(context, "无法识别该站内链接", Toast.LENGTH_SHORT).show()
                    return true
                }
            }
        }
        if (normalized.startsWith("http://", ignoreCase = true) ||
            normalized.startsWith("https://", ignoreCase = true)
        ) {
            when (val resolution = LinkResolver.resolve(normalized, UnknownLinkPolicy.Web)) {
                is LinkResolution.Open -> {
                    navigator.navigate(resolution.destination)
                    return true
                }
                is LinkResolution.ControlledWeb -> if (resolution.url != normalized) {
                    navigator.navigate(Web(resolution.url))
                    return true
                }
                is LinkResolution.External, is LinkResolution.Rejected -> Unit
            }
        }
        val decision = WebViewPolicy.decide(normalized)
        return when (decision) {
            WebViewPolicy.NavigationDecision.LoadInWebView -> {
                currentUrl = normalized
                false
            }
            WebViewPolicy.NavigationDecision.OpenExternal -> {
                val safe = WebViewPolicy.safeExternalUrl(normalized)
                if (safe == null) {
                    errorMessage = "该链接格式无法打开"
                } else {
                    openInBrowser(context, safe)
                }
                true
            }
            WebViewPolicy.NavigationDecision.BlockUnsupported -> {
                errorMessage = "已阻止不安全的网页地址"
                true
            }
        }
    }

    BackHandler { goBackOrLeave() }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        topBar = {
            GlassTopBar(
                title = {
                    Text(
                        text = pageTitle.ifBlank { initialHost },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    GlassIconButton(
                        icon = BiliIcons.ArrowBack,
                        contentDescription = if (task) "关闭" else "返回",
                        onClick = { goBackOrLeave() },
                    )
                },
                actions = {
                    GlassIconButton(
                        icon = BiliIcons.Refresh,
                        contentDescription = "重新加载",
                        onClick = {
                            errorMessage = null
                            val view = webView
                            if (view == null) recreateNonce++ else view.reload()
                        },
                    )
                    GlassIconButton(
                        icon = BiliIcons.Share,
                        contentDescription = "用浏览器打开",
                        onClick = {
                            val target = WebViewPolicy.safeExternalUrl(currentUrl)
                            if (target != null) openInBrowser(context, target)
                        },
                    )
                    Box {
                        GlassIconButton(
                            icon = BiliIcons.MoreVert,
                            contentDescription = "网页更多操作",
                            onClick = { showMoreMenu = true },
                        )
                        dev.biliglass.designsystem.components.GlassDropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                        ) {
                            dev.biliglass.designsystem.components.GlassDropdownItem(
                                text = "页面空白？重新加载",
                                leadingIcon = BiliIcons.Refresh,
                                onClick = {
                                    showMoreMenu = false
                                    errorMessage = null
                                    showSlowHint = false
                                    showTimeoutRecovery = false
                                    val view = webView
                                    if (view == null) recreateNonce++ else view.reload()
                                },
                            )
                            if (!task) {
                                WebViewPolicy.safeExternalUrl(currentUrl)?.let { target ->
                                    dev.biliglass.designsystem.components.GlassDropdownItem(
                                        text = "在系统浏览器中打开",
                                        leadingIcon = BiliIcons.Share,
                                        onClick = {
                                            showMoreMenu = false
                                            openInBrowser(context, target)
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (task) {
                        GlassIconButton(
                            icon = BiliIcons.Close,
                            contentDescription = "关闭页面",
                            onClick = { leavePage() },
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(colors.chip),
            ) {
                val fraction = (progress.coerceIn(0, 100) / 100f)
                if (fraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(2.dp)
                            .background(colors.accent),
                    )
                }
            }
            Box(modifier = Modifier.fillMaxSize()) {
                when {
                    fallback -> WebFallbackCard(
                        title = "内置 WebView 不可用",
                        message = "当前设备无法创建系统 WebView。可以通过系统浏览器继续打开受控网页，或检查 Android System WebView 是否已启用。",
                        host = initialHost,
                        currentUrl = loadUrl,
                        onBack = { leavePage() },
                    )
                    initialDecision !is WebViewPolicy.NavigationDecision.LoadInWebView -> WebFallbackCard(
                        title = if (initialDecision is WebViewPolicy.NavigationDecision.OpenExternal) {
                            "已交给系统浏览器"
                        } else {
                            "该链接无法在内置网页打开"
                        },
                        message = "内置浏览器只加载 bilibili.com 与 b23.tv 受控网页；其他站点和自定义 scheme 会交给系统浏览器处理。",
                        host = initialHost,
                        currentUrl = loadUrl,
                        onBack = { leavePage() },
                    )
                    else -> {
                        key(loadUrl, recreateNonce) {
                            DisposableEffect(Unit) {
                                onDispose {
                                    webView?.let { view ->
                                        runCatching {
                                            view.stopLoading()
                                            view.loadUrl("about:blank")
                                            view.destroy()
                                        }
                                    }
                                    webView = null
                                }
                            }
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { viewContext ->
                                    try {
                                        createConfiguredWebView(
                                            context = viewContext,
                                            initialUrl = loadUrl,
                                            onTitle = { title -> if (title.isNotBlank()) pageTitle = title.take(96) },
                                            onProgress = { value -> progress = value },
                                            onCanGoBack = { value -> canGoBack = value },
                                    onUrlChanged = { value -> currentUrl = value },
                                            onPageStarted = {
                                                errorMessage = null
                                                navigationGeneration++
                                            },
                                            onPageCommitted = {
                                                committedGeneration = navigationGeneration
                                                showSlowHint = false
                                                showTimeoutRecovery = false
                                            },
                                            onError = { message -> errorMessage = message },
                                            onNavigate = { view, target -> handleUrl(view, target) },
                                            onRenderProcessGone = {
                                                errorMessage = "网页渲染进程已退出，正在重新加载"
                                                recreateNonce++
                                            },
                                            onDownload = { downloadUrl, disposition, mime ->
                                                enqueueDownload(context, downloadUrl, disposition, mime)
                                            },
                                            cookieManager = cookieManager,
                                        )
                                    } catch (_: Throwable) {
                                        fallback = true
                                        FrameLayout(viewContext)
                                    }
                                },
                                update = { view ->
                                    if (view is WebView) {
                                        if (webView !== view) webView = view
                                    }
                                },
                            )
                        }
                        val message = errorMessage
                        if (message == null && (showSlowHint || showTimeoutRecovery)) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .background(colors.inset)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (showTimeoutRecovery) "页面加载较慢或未显示正文" else "仍在加载…",
                                    style = TextStyles.caption,
                                    color = colors.textSecondary,
                                    modifier = Modifier.weight(1f),
                                )
                                if (showTimeoutRecovery) {
                                    GlassButton(
                                        text = "重新加载",
                                        prominent = false,
                                        onClick = {
                                            showSlowHint = false
                                            showTimeoutRecovery = false
                                            val view = webView
                                            if (view == null) recreateNonce++ else view.reload()
                                        },
                                    )
                                    if (!task) {
                                        WebViewPolicy.safeExternalUrl(currentUrl)?.let { target ->
                                            GlassButton(
                                                text = "外部打开",
                                                prominent = false,
                                                onClick = { openInBrowser(context, target) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (message != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(colors.sheet.copy(alpha = 1f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                GlassCard(modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth().padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = message,
                                            style = TextStyles.title,
                                            color = colors.text,
                                            textAlign = TextAlign.Center,
                                        )
                                        Text(
                                            text = WebViewPolicy.displayHost(currentUrl),
                                            style = TextStyles.caption,
                                            color = colors.textSecondary,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        GlassButton(
                                            text = "重试",
                                            onClick = {
                                                errorMessage = null
                                                webView?.reload() ?: run { recreateNonce++ }
                                            },
                                        )
                                        GlassButton(
                                            text = "在浏览器打开",
                                            prominent = false,
                                            onClick = {
                                                WebViewPolicy.safeExternalUrl(currentUrl)?.let {
                                                    openInBrowser(context, it)
                                                }
                                            },
                                        )
                                        GlassButton(
                                            text = "返回",
                                            prominent = false,
                                            onClick = { leavePage() },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WebFallbackCard(
    title: String,
    message: String,
    host: String,
    currentUrl: String,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val colors = ExtendedTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = title,
                    style = TextStyles.title,
                    color = colors.text,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = host,
                    style = TextStyles.caption,
                    color = colors.accent,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = message,
                    style = TextStyles.bodyCompact,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                GlassButton(
                    text = "在浏览器打开",
                    onClick = {
                        WebViewPolicy.safeExternalUrl(currentUrl)?.let { openInBrowser(context, it) }
                    },
                )
                GlassButton(text = "返回", prominent = false, onClick = onBack)
            }
        }
    }
}

private fun createConfiguredWebView(
    context: Context,
    initialUrl: String,
    onTitle: (String) -> Unit,
    onProgress: (Int) -> Unit,
    onCanGoBack: (Boolean) -> Unit,
    onUrlChanged: (String) -> Unit,
    onPageStarted: () -> Unit,
    onPageCommitted: () -> Unit,
    onError: (String) -> Unit,
    onNavigate: (WebView, String?) -> Boolean,
    onRenderProcessGone: () -> Unit,
    onDownload: (String, String?, String?) -> Unit,
    cookieManager: CookieManager?,
): WebView {
    val view = WebView(context)
    view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
    view.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        databaseEnabled = true
        loadsImagesAutomatically = true
        setSupportZoom(true)
        builtInZoomControls = false
        displayZoomControls = false
        useWideViewPort = true
        loadWithOverviewMode = true
        allowFileAccess = false
        allowContentAccess = false
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(true)
        mediaPlaybackRequiresUserGesture = true
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        setGeolocationEnabled(false)
        safeBrowsingEnabled = true
    }
    view.webViewClient = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            return onNavigate(view, request.url?.toString())
        }

        @Deprecated("Deprecated in Android API 24")
        override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean {
            return onNavigate(view, url)
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            onPageStarted()
            if (!url.isNullOrBlank()) onUrlChanged(url)
            onProgress(0)
            onCanGoBack(view.canGoBack())
            onTitle(WebViewPolicy.displayHost(url))
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            super.onPageCommitVisible(view, url)
            onPageCommitted()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            onPageCommitted()
            if (!url.isNullOrBlank()) onUrlChanged(url)
            onProgress(100)
            onCanGoBack(view.canGoBack())
            val title = view.title?.takeIf { it.isNotBlank() } ?: WebViewPolicy.displayHost(url)
            onTitle(title)
            runCatching { cookieManager?.flush() }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame) {
                onError(WebViewPolicy.readableWebError(error.errorCode))
                onCanGoBack(view.canGoBack())
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                onError(if (errorResponse.statusCode == 404) "找不到这个页面" else "网页加载失败（${errorResponse.statusCode}）")
            }
        }

        override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
            handler.cancel()
            onError("证书校验失败，已阻止加载")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            onRenderProcessGone()
            return true
        }
    }
    view.webChromeClient = object : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            onProgress(newProgress.coerceIn(0, 100))
            onCanGoBack(view.canGoBack())
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            if (!title.isNullOrBlank()) onTitle(title)
        }

        override fun onCreateWindow(
            view: WebView,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: android.os.Message,
        ): Boolean {
            if (!isUserGesture) return false
            val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
            val popup = WebView(view.context)
            var consumed = false
            fun route(target: String?): Boolean {
                if (consumed) return true
                consumed = true
                val url = target?.trim().orEmpty()
                if (url.isNotEmpty()) {
                    val handled = onNavigate(view, url)
                    if (!handled) view.loadUrl(url)
                }
                runCatching { popup.destroy() }
                return true
            }
            popup.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    route(request.url?.toString())

                @Deprecated("Deprecated in Android API 24")
                override fun shouldOverrideUrlLoading(view: WebView, url: String?): Boolean = route(url)
            }
            transport.webView = popup
            resultMsg.sendToTarget()
            return true
        }
    }
    view.setDownloadListener(
        DownloadListener { url, _, contentDisposition, mimetype, _ ->
            onDownload(url, contentDisposition, mimetype)
        },
    )
    view.loadUrl(initialUrl)
    return view
}

private fun enqueueDownload(
    context: Context,
    url: String?,
    contentDisposition: String?,
    mimeType: String?,
) {
    val target = url?.trim().orEmpty()
    if (target.isEmpty()) return
    if (target.startsWith("data:", true) || target.startsWith("blob:", true)) {
        Toast.makeText(context, "此下载链接需要在浏览器中打开", Toast.LENGTH_SHORT).show()
        return
    }
    if (WebViewPolicy.decide(target) !is WebViewPolicy.NavigationDecision.LoadInWebView &&
        !target.startsWith("http://", true) && !target.startsWith("https://", true)
    ) {
        WebViewPolicy.safeExternalUrl(target)?.let { openInBrowser(context, it) }
        return
    }
    val fileName = WebViewPolicy.safeDownloadFileName(target, contentDisposition, mimeType)
    try {
        val manager = context.getSystemService(DownloadManager::class.java)
        if (manager == null) {
            Toast.makeText(context, "系统下载服务不可用，已改用浏览器打开", Toast.LENGTH_SHORT).show()
            openInBrowser(context, target)
            return
        }
        val request = DownloadManager.Request(Uri.parse(target))
            .setTitle(fileName)
            .setDescription("BiliGlass 下载")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName)
        if (!mimeType.isNullOrBlank()) request.setMimeType(mimeType)
        val targetHost = runCatching { Uri.parse(target).host }.getOrNull()
        if (WebViewPolicy.isControlledHost(targetHost)) {
            request.addRequestHeader("Referer", "https://www.bilibili.com/")
            runCatching { CookieManager.getInstance().getCookie(target) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { cookie ->
                request.addRequestHeader("Cookie", cookie)
            }
        }
        manager.enqueue(request)
        Toast.makeText(context, "已开始下载", Toast.LENGTH_SHORT).show()
    } catch (_: Throwable) {
        Toast.makeText(context, "无法保存文件，已改用浏览器打开", Toast.LENGTH_SHORT).show()
        openInBrowser(context, target)
    }
}

private fun openInBrowser(context: Context, rawUrl: String) {
    val safe = WebViewPolicy.safeExternalUrl(rawUrl) ?: return
    if (!SystemBrowser.open(context, safe)) {
        Toast.makeText(context, "无法打开此链接", Toast.LENGTH_SHORT).show()
    }
}
