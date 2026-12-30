package dev.biliglass.feature.mine

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.biliglass.navigation.RootTab
import dev.biliglass.feature.shell.OnRootReselect
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.account.AccountRoleRepository
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.contract.NavProfileDto
import dev.biliglass.data.message.MessageUnreadCenter
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassAvatar
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassIconButton
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.scaffold.BindBrowsingChrome
import dev.biliglass.designsystem.scaffold.GlassScaffold
import dev.biliglass.designsystem.scaffold.GlassTopBar
import dev.biliglass.designsystem.scaffold.LocalBrowsingChrome
import dev.biliglass.feature.shell.LocalShellBrowsingEnabled
import dev.biliglass.designsystem.scaffold.LocalLargeTitle
import dev.biliglass.designsystem.scaffold.matchedGeometryAnchor
import dev.biliglass.designsystem.scaffold.rememberPageScrollState
import dev.biliglass.designsystem.scaffold.rememberScrollProgress
import dev.biliglass.designsystem.scaffold.verticalScrollUnderBar
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.Dimens
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.ThemeMode
import kotlinx.coroutines.launch
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.AccountManagement
import dev.biliglass.navigation.Downloads
import dev.biliglass.navigation.Favorites
import dev.biliglass.navigation.History
import dev.biliglass.navigation.Later
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import dev.biliglass.navigation.MemberSpace
import dev.biliglass.navigation.MessageCenter
import dev.biliglass.navigation.MyComments
import dev.biliglass.navigation.Settings
import dev.biliglass.navigation.Subscriptions
import dev.biliglass.platform.android.AppShortcutTarget
import dev.biliglass.platform.android.AppShortcuts
import kotlinx.coroutines.CancellationException
import java.io.File

private val DownloadArrowIcon: ImageVector by lazy {
    ImageVector.Builder("DownloadArrow", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            pathData = PathParser().parsePathString(
                "M12,4.4 L12,14.2 M8.2,10.6 Q11.5,13.8 12,14.5 Q12.5,13.8 15.8,10.6 " +
                    "M5.8,17.2 L5.8,18.1 Q5.8,19.6 7.3,19.6 L16.7,19.6 Q18.2,19.6 18.2,18.1 L18.2,17.2",
            ).toNodes(),
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.75f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
    }.build()
}

@Composable
fun MinePage(
    onOpenLogin: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scroll = rememberScrollState()
    val pageScroll = rememberPageScrollState()
    OnRootReselect(RootTab.Mine, pageScroll)
    val colors = ExtendedTheme.colors
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val unread by MessageUnreadCenter.state.collectAsStateWithLifecycle()
    val deviceSettings by app.preferencesStore.deviceSettings.collectAsStateWithLifecycle(
        initialValue = dev.biliglass.data.storage.DeviceSettings(),
    )
    val main = sessions[AccountRole.Main]
    val mainAccountId = main?.accountId
    val mainEpoch = main?.epoch
    val isLoggedIn = main?.isAuthenticated == true
    val accountRepo = remember(app) {
        AccountRoleRepository(app.accountStore, File(app.filesDir, "account"))
    }
    var profile by remember { mutableStateOf<NavProfileDto?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var showShortcutDialog by remember { mutableStateOf(false) }
    val headerAnchorKey = remember(mainAccountId, mainEpoch) { Any() }

    fun openLogin() {
        if (onOpenLogin != null) onOpenLogin() else navigator.navigate(Login)
    }

    LaunchedEffect(mainAccountId, mainEpoch) {
        val accountId = mainAccountId
        val epoch = mainEpoch
        profile = null
        message = null
        val staleUnread = MessageUnreadCenter.snapshot()
        if (staleUnread.accountId != null && staleUnread.accountId != accountId) {
            MessageUnreadCenter.clear(staleUnread.accountId)
        }
        if (!isLoggedIn || accountId == null) return@LaunchedEffect

        fun stillCurrent(): Boolean {
            val current = app.accountStore.snapshot(AccountRole.Main)
            return current.accountId == accountId && current.epoch == epoch
        }

        val cached = (try {
            accountRepo.snapshotState()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        })?.accounts?.firstOrNull { it.accountId == accountId }
        if (!stillCurrent()) return@LaunchedEffect
        if (cached != null) {
            profile = NavProfileDto(
                isLogin = true,
                mid = cached.accountId,
                uname = cached.uname.orEmpty(),
                face = cached.face,
            )
        }
        val fetched = try {
            app.loginGateway.fetchProfile()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        when (fetched) {
            is ApiResult.Success -> {
                if (!stillCurrent()) return@LaunchedEffect
                if (!fetched.value.isLogin) {
                    try {
                        app.loginGateway.logoutAccount(accountId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        Unit
                    }
                    if (!stillCurrent()) return@LaunchedEffect
                    profile = null
                    message = "登录已失效，请重新登录"
                } else {
                    profile = fetched.value
                    try {
                        accountRepo.rememberProfile(fetched.value)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        Unit
                    }
                }
            }
            is ApiResult.Failure -> {
                if (!stillCurrent()) return@LaunchedEffect
                val error = fetched.error
                val expired = error is DomainError.LoginExpired ||
                    error.message.contains("账号未登录") ||
                    error.message.contains("登录已失效")
                if (expired) {
                    try {
                        app.loginGateway.logoutAccount(accountId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Throwable) {
                        Unit
                    }
                    if (!stillCurrent()) return@LaunchedEffect
                    profile = null
                    message = "登录已失效，请重新登录"
                }
            }
            null -> Unit
        }
    }

    val unreadTotal = if (isLoggedIn && unread.accountId == mainAccountId && unread.epoch == mainEpoch) {
        unread.total
    } else {
        0
    }
    val showUnreadBadge = deviceSettings.messageShowSourceBadge && unreadTotal > 0
    val unreadText = if (unreadTotal > 99) "99+" else unreadTotal.toString()
    val headerAccountId = profile?.mid?.takeIf { it > 0L } ?: mainAccountId
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val browsing = LocalBrowsingChrome.current
    BindBrowsingChrome(
        page = pageScroll,
        key = "mine",
        browsing = browsing,
        travelDp = 56.dp,
        enabled = LocalShellBrowsingEnabled.current ?: (browsing?.enabled == true),
        frozen = false,
    )
    val onHeaderClick: () -> Unit = {
        if (isLoggedIn && headerAccountId != null) {
            navigator.navigate(MemberSpace(mid = headerAccountId))
        } else {
            openLogin()
        }
    }

    GlassScaffold(
        modifier = modifier.fillMaxSize(),
        backgroundColor = Color.Transparent,
        largeTitle = false,
        pageScroll = pageScroll,
        topBar = {
            val density = LocalDensity.current
            val bigTitleAlpha by remember(pageScroll, density) {
                derivedStateOf {
                    val dDp = (pageScroll.scrolled ?: 0).coerceAtLeast(0) / density.density
                    1f - ((dDp - 10f) / 30f).coerceIn(0f, 1f)
                }
            }
            val captionAlpha by remember(pageScroll, density) {
                derivedStateOf {
                    val dDp = (pageScroll.scrolled ?: 0).coerceAtLeast(0) / density.density
                    ((dDp - 32f) / 26f).coerceIn(0f, 1f)
                }
            }
            GlassTopBar(
                title = {
                    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (bigTitleAlpha > 0.01f) {
                            Text(
                                text = "我的",
                                style = TextStyles.title.copy(
                                    fontSize = 28.sp,
                                    lineHeight = 34.sp,
                                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                ),
                                color = colors.text,
                                maxLines = 1,
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .graphicsLayer {
                                        alpha = bigTitleAlpha
                                        translationY = -(1f - bigTitleAlpha) * 8.dp.toPx()
                                    },
                            )
                        }
                        if (captionAlpha > 0.01f) {
                            Text(
                                text = "我的",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.graphicsLayer { alpha = captionAlpha },
                            )
                        }
                    }
                },
                centerTitle = true,
                browsingEdge = true,
                actionsInCapsule = false,
                actions = {
                    GlassIconButton(
                        icon = if (colors.isNightMode) BiliIcons.Sun else BiliIcons.Moon,
                        contentDescription = if (colors.isNightMode) "切换浅色模式" else "切换深色模式",
                        onClick = {
                            val nextMode = if (colors.isNightMode) ThemeMode.Light else ThemeMode.Dark
                            scope.launch {
                                app.preferencesStore.updateTheme { it.copy(themeMode = nextMode) }
                            }
                        },
                    )
                    GlassIconButton(
                        icon = BiliIcons.Settings,
                        contentDescription = "设置",
                        onClick = { navigator.navigate(Settings) },
                    )
                },
            )
        },
    ) { padding ->
        val layoutDirection = LocalLayoutDirection.current
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScrollUnderBar(scroll)
                .padding(
                    start = padding.calculateLeftPadding(layoutDirection),
                    top = padding.calculateTopPadding() + 4.dp,
                    end = padding.calculateRightPadding(layoutDirection),
                    bottom = padding.calculateBottomPadding() + 24.dp,
                )
                .padding(horizontal = Dimens.PageGutter),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .matchedGeometryAnchor(headerAnchorKey)
                    .clip(Corners.md)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = PressFeedback.overlay(Corners.md),
                        onClick = onHeaderClick,
                    )
                    .padding(top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (isLoggedIn) {
                    ProfileAvatar(
                        face = profile?.face,
                        initials = profile?.uname?.takeIf { it.isNotBlank() } ?: "我",
                        size = 52.dp,
                    )
                } else {
                    Box(Modifier.size(52.dp).background(colors.chip, CircleShape), Alignment.Center) {
                        Icon(BiliIcons.Person, null, Modifier.size(26.dp), tint = colors.textSecondary)
                    }
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = when {
                            isLoggedIn -> profile?.uname?.takeIf { it.isNotBlank() } ?: "已登录"
                            else -> "未登录"
                        },
                        style = TextStyles.display,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (isLoggedIn) "查看个人空间" else "登录 / 注册",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = BiliIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }

            if (message != null) {
                Text(
                    text = message.orEmpty(),
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }

            if (isLoggedIn) {
                MineGroup(title = null) {
                    MineEntryRow(
                        title = "历史记录",
                        icon = BiliIcons.History,
                        showDivider = true,
                        onClick = { navigator.navigate(History) },
                    )
                    MineEntryRow(
                        title = "稍后再看",
                        icon = BiliIcons.PlayArrow,
                        showDivider = true,
                        onClick = { navigator.navigate(Later) },
                    )
                    MineEntryRow(
                        title = "我的收藏",
                        icon = BiliIcons.Bookmark,
                        showDivider = true,
                        onClick = { navigator.navigate(Favorites) },
                    )
                    MineEntryRow(
                        title = "离线缓存",
                        icon = DownloadArrowIcon,
                        showDivider = true,
                        onClick = { navigator.navigate(Downloads) },
                    )
                    MineEntryRow(
                        title = "我的订阅",
                        icon = BiliIcons.Dynamic,
                        showDivider = false,
                        onClick = { navigator.navigate(Subscriptions) },
                    )
                }

                MineGroup(title = null) {
                    MineEntryRow(
                        title = "消息中心",
                        subtitle = if (showUnreadBadge) "$unreadText 条未读" else null,
                        icon = BiliIcons.Comment,
                        showDivider = true,
                        onClick = { navigator.navigate(MessageCenter()) },
                    )
                    MineEntryRow(
                        title = "我的评论",
                        icon = BiliIcons.Comment,
                        showDivider = true,
                        onClick = { navigator.navigate(MyComments) },
                    )
                    MineEntryRow(
                        title = "添加到桌面",
                        subtitle = "固定搜索、历史记录或收藏夹快捷方式",
                        icon = BiliIcons.Share,
                        showDivider = true,
                        onClick = { showShortcutDialog = true },
                    )
                    MineEntryRow(
                        title = "账号管理",
                        subtitle = "切换账号、退出登录与角色用途",
                        icon = BiliIcons.Person,
                        showDivider = true,
                        onClick = { navigator.navigate(AccountManagement) },
                    )
                    MineEntryRow(
                        title = "设置",
                        icon = BiliIcons.Settings,
                        showDivider = false,
                        onClick = { navigator.navigate(Settings) },
                    )
                }
            } else {
                MineGroup(title = null) {
                    MineEntryRow(
                        title = "离线缓存",
                        icon = DownloadArrowIcon,
                        showDivider = true,
                        onClick = { navigator.navigate(Downloads) },
                    )
                    MineEntryRow(
                        title = "设置",
                        icon = BiliIcons.Settings,
                        showDivider = false,
                        onClick = { navigator.navigate(Settings) },
                    )
                }
            }
        }
    }

    if (showShortcutDialog) {
        GlassDialog(
            title = "添加到桌面",
            subtitle = "选择一个快捷方式，系统桌面会询问是否固定",
            onDismiss = { showShortcutDialog = false },
            actions = {
                GlassButton(
                    text = "取消",
                    prominent = false,
                    onClick = { showShortcutDialog = false },
                )
            },
        ) {
            AppShortcutTarget.entries.forEach { target ->
                GlassButton(
                    text = target.label,
                    prominent = false,
                    fillWidth = true,
                    onClick = {
                        showShortcutDialog = false
                        val result = AppShortcuts.requestPin(context, target)
                        val resultMessage = AppShortcuts.messageFor(result, target)
                        message = resultMessage
                        Toast.makeText(context, resultMessage, Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun MineShortcutTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    GlassCard(
        modifier = modifier.heightIn(min = 84.dp),
        onClick = onClick,
        shape = SmoothCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.text,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = title,
                style = TextStyles.label,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MineGroup(
    title: String?,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        if (!title.isNullOrBlank()) {
            Text(
                text = title,
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Corners.lg)
                .background(colors.card),
            content = content,
        )
    }
}

@Composable
private fun MineEntryRow(
    title: String,
    icon: ImageVector,
    showDivider: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    trailingMeta: String? = null,
) {
    GlassSettingsRow(
        title = title,
        subtitle = subtitle,
        leading = { RowIcon(icon) },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (trailingMeta != null) {
                    Text(
                        text = trailingMeta,
                        style = TextStyles.caption,
                        color = ExtendedTheme.colors.accent,
                        maxLines = 1,
                    )
                }
                Icon(
                    imageVector = BiliIcons.ChevronRight,
                    contentDescription = null,
                    tint = ExtendedTheme.colors.textSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
        },
        onClick = onClick,
        showDivider = showDivider,
    )
}

@Composable
private fun ProfileAvatar(
    face: String?,
    initials: String,
    size: Dp,
) {
    Box(modifier = Modifier.size(size), contentAlignment = Alignment.Center) {
        GlassAvatar(initials = initials, size = size)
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

@Composable
private fun RowIcon(icon: ImageVector) {
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = ExtendedTheme.colors.textSecondary,
        modifier = Modifier.size(22.dp),
    )
}
