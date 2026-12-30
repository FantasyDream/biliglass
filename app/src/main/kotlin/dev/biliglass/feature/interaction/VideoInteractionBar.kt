package dev.biliglass.feature.interaction

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.interaction.InteractionFolder
import dev.biliglass.data.interaction.InteractionRepository
import dev.biliglass.data.interaction.UserRelation
import dev.biliglass.data.interaction.VideoEngagement
import dev.biliglass.data.library.LibraryRepository
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassCard
import dev.biliglass.designsystem.components.GlassCheckbox
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassConfirmDialog
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassDropdownItem
import dev.biliglass.designsystem.components.GlassDropdownMenu
import dev.biliglass.designsystem.components.GlassTextButton
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

/**
 * Route-scoped interaction state for one (account, video) pair. It survives LazyColumn item
 * recycling so the author row, interaction bar and dialogs share a single source of truth.
 */
@Stable
class VideoInteractionState internal constructor(
    private val repo: InteractionRepository,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    private val context: Context,
    val aid: Long?,
    val bvid: String?,
    val ownerMid: Long?,
    private val initialFollowed: Boolean?,
    val loggedIn: Boolean,
    val mainAccountId: Long?,
    private val onLoginRequired: (() -> Unit)?,
    private val navigateLogin: () -> Unit,
    private val initialLikeCount: Long?,
    private val initialCoinCount: Long?,
    private val initialFavoriteCount: Long?,
    private val initialShareCount: Long?,
) {
    var relation by mutableStateOf(VideoEngagement())
        private set
    var userRelation by mutableStateOf(UserRelation())
        private set
    var followed by mutableStateOf(initialFollowed ?: false)
        private set
    var relationLoaded by mutableStateOf(false)
        private set
    var relationError by mutableStateOf<String?>(null)
        private set
    var inLater by mutableStateOf<Boolean?>(null)
        private set
    var pending by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var panelMessage by mutableStateOf<String?>(null)
        private set
    var likeDelta by mutableStateOf(0L)
        private set
    var favoriteDelta by mutableStateOf(0L)
        private set
    var coinDelta by mutableStateOf(0L)
        private set
    var shareCountOverride by mutableStateOf<Long?>(null)
        private set
    var showCoinPanel by mutableStateOf(false)
        private set
    var coinChoice by mutableStateOf(1)
        private set
    var coinAlsoLike by mutableStateOf(false)
        private set
    var showFavoritePanel by mutableStateOf(false)
        private set
    var favoriteFolders by mutableStateOf<List<InteractionFolder>?>(null)
        private set
    var favoriteSelection by mutableStateOf<Set<Long>>(emptySet())
        private set
    var favoriteLoading by mutableStateOf(false)
        private set
    var favoriteError by mutableStateOf<String?>(null)
        private set
    var favoriteReloadKey by mutableStateOf(0)
        private set
    var showSharePanel by mutableStateOf(false)
        private set
    var showMoreMenu by mutableStateOf(false)
        private set
    var confirmBlockVisible by mutableStateOf(false)
        private set

    val likeCount: Long?
        get() = initialLikeCount?.let { (it + likeDelta).coerceAtLeast(0L) }
    val coinCount: Long?
        get() = initialCoinCount?.let { (it + coinDelta).coerceAtLeast(0L) }
            ?: relation.coinCount.takeIf { it > 0 }?.toLong()
    val favoriteCount: Long?
        get() = initialFavoriteCount?.let { (it + favoriteDelta).coerceAtLeast(0L) }
    val shareCount: Long?
        get() = shareCountOverride ?: initialShareCount
    val shareLink: String
        get() = bvid?.takeIf { it.isNotBlank() }?.let { "https://www.bilibili.com/video/$it" }
            ?: aid?.let { "https://www.bilibili.com/video/av$it" }
            ?: ""
    val showFollow: Boolean
        get() = ownerMid != null && ownerMid > 0L && ownerMid != mainAccountId
    val blocked: Boolean
        get() = userRelation.blocked
    val canConfirmCoin: Boolean
        get() = pending == null && relation.coinCount < 2 && (relation.coinCount + coinChoice) <= 2
    val canConfirmFavorite: Boolean
        get() = pending == null && !favoriteLoading && favoriteError == null &&
            !favoriteFolders.isNullOrEmpty()

    suspend fun initialize() {
        message = null
        panelMessage = null
        showCoinPanel = false
        showFavoritePanel = false
        showSharePanel = false
        showMoreMenu = false
        confirmBlockVisible = false
        relationError = null
        relationLoaded = false
        likeDelta = 0L
        favoriteDelta = 0L
        coinDelta = 0L
        userRelation = UserRelation()
        inLater = null
        shareCountOverride = null
        if (!loggedIn) {
            relation = VideoEngagement()
            followed = initialFollowed ?: false
            relationLoaded = true
            return
        }
        when (val result = runCatching { repo.queryVideoRelation(aid, bvid) }.getOrNull()) {
            is ApiResult.Success -> {
                relation = result.value
                followed = result.value.followed
                relationLoaded = true
            }
            is ApiResult.Failure -> {
                relationError = result.error.message
                relationLoaded = true
            }
            null -> {
                relationError = "互动状态加载失败"
                relationLoaded = true
            }
        }
        refreshOwnerState()
    }

    private fun refreshOwnerState() {
        val mid = ownerMid?.takeIf { it > 0L }
        if (mid != null && mid != mainAccountId && loggedIn) {
            scope.launch {
                val result = try {
                    repo.queryUserRelation(mid)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (result is ApiResult.Success) {
                    userRelation = result.value
                    followed = result.value.followed
                    relation = relation.copy(followed = result.value.followed)
                }
            }
        }
        if (loggedIn) {
            scope.launch {
                val result = try {
                    library.isInLater(aid, bvid)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (result is ApiResult.Success) inLater = result.value
            }
        }
    }

    private fun refreshRelation() {
        scope.launch {
            val refreshed = try {
                repo.queryVideoRelation(aid, bvid)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (refreshed is ApiResult.Success) {
                relation = refreshed.value
                followed = refreshed.value.followed
                relationError = null
                relationLoaded = true
            }
            refreshOwnerState()
        }
    }

    private fun refreshShareCount() {
        scope.launch {
            val result = try {
                repo.queryShareCount(aid, bvid)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            if (result is ApiResult.Success) shareCountOverride = result.value.toLong()
        }
    }

    fun requestLogin() {
        message = "请先登录后互动"
        if (onLoginRequired != null) onLoginRequired() else navigateLogin()
    }

    private fun runInteraction(key: String, block: suspend () -> Unit) {
        if (pending != null) return
        if (!loggedIn) {
            requestLogin()
            return
        }
        pending = key
        message = null
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                message = error.message?.takeIf { it.isNotBlank() } ?: "操作失败，请重试"
            } finally {
                pending = null
            }
        }
    }

    suspend fun loadFavoriteFolders() {
        if (!showFavoritePanel) return
        favoriteLoading = true
        favoriteError = null
        val result = try {
            repo.favoriteFolders(aid, bvid)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        when (result) {
            is ApiResult.Success -> {
                favoriteFolders = result.value
                favoriteSelection = result.value.filter { it.contains }.map { it.id }.toSet()
            }
            is ApiResult.Failure -> favoriteError = result.error.message
            null -> favoriteError = "收藏夹加载失败"
        }
        favoriteLoading = false
    }

    fun openMoreMenu() {
        showMoreMenu = true
    }

    fun dismissMoreMenu() {
        showMoreMenu = false
    }

    fun toggleLike() {
        val target = !relation.like
        runInteraction("like") {
            when (val outcome = repo.like(aid, bvid, target)) {
                is WriteOutcome.Confirmed -> {
                    likeDelta += if (target) 1L else -1L
                    relation = relation.copy(
                        like = target,
                        dislike = if (target) false else relation.dislike,
                    )
                    message = if (target) "已点赞" else "已取消点赞"
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = "点赞结果未确认：${outcome.error.message}"
                    refreshRelation()
                }
            }
        }
    }

    fun toggleDislike() {
        val target = !relation.dislike
        runInteraction("dislike") {
            when (val outcome = repo.dislike(aid, bvid, target)) {
                is WriteOutcome.Confirmed -> {
                    if (target && relation.like) likeDelta -= 1L
                    relation = relation.copy(
                        dislike = target,
                        like = if (target) false else relation.like,
                    )
                    message = if (target) "已点踩" else "已取消点踩"
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = "点踩结果未确认：${outcome.error.message}"
                    refreshRelation()
                }
            }
        }
    }

    fun openCoinPanel() {
        if (!loggedIn) {
            requestLogin()
            return
        }
        coinChoice = 1
        coinAlsoLike = !relation.like
        panelMessage = null
        showCoinPanel = true
    }

    fun selectCoinCount(value: Int) {
        coinChoice = value
    }

    fun updateCoinAlsoLike(value: Boolean) {
        if (!relation.like) coinAlsoLike = value
    }

    fun dismissCoinPanel() {
        if (pending == null) showCoinPanel = false
    }

    fun closeCoinPanel() {
        showCoinPanel = false
    }

    fun confirmCoin() {
        val count = coinChoice.coerceIn(1, 2)
        val alsoLike = coinAlsoLike && !relation.like
        runInteraction("coin") {
            when (val outcome = repo.coin(aid, bvid, count, alsoLike)) {
                is WriteOutcome.Confirmed -> {
                    val previous = relation.coinCount
                    coinDelta += (outcome.value - previous).toLong().coerceAtLeast(0L)
                    relation = relation.copy(
                        coinCount = outcome.value,
                        like = relation.like || alsoLike,
                    )
                    if (alsoLike) likeDelta += 1L
                    showCoinPanel = false
                    message = "投币成功"
                }
                is WriteOutcome.Rejected -> {
                    panelMessage = outcome.error.message
                    message = outcome.error.message
                }
                is WriteOutcome.Uncertain -> {
                    val text = "投币结果未确认：${outcome.error.message}"
                    panelMessage = text
                    message = text
                    refreshRelation()
                }
            }
        }
    }

    fun openFavoritePanel() {
        if (!loggedIn) {
            requestLogin()
            return
        }
        panelMessage = null
        showFavoritePanel = true
    }

    fun toggleFavoriteFolder(id: Long) {
        favoriteSelection = if (id in favoriteSelection) {
            favoriteSelection - id
        } else {
            favoriteSelection + id
        }
    }

    fun retryFavoriteFolders() {
        favoriteReloadKey++
    }

    fun dismissFavoritePanel() {
        if (pending == null) showFavoritePanel = false
    }

    fun closeFavoritePanel() {
        showFavoritePanel = false
    }

    fun confirmFavorite() {
        val folders = favoriteFolders.orEmpty()
        val addIds = folders.filter { it.id in favoriteSelection && !it.contains }.map { it.id }
        val removeIds = folders.filter { it.id !in favoriteSelection && it.contains }.map { it.id }
        if (addIds.isEmpty() && removeIds.isEmpty()) {
            showFavoritePanel = false
            return
        }
        runInteraction("favorite") {
            when (val outcome = repo.favorite(aid, bvid, addIds, removeIds)) {
                is WriteOutcome.Confirmed -> {
                    val wasFavorite = relation.favorite
                    favoriteDelta += when {
                        outcome.value && !wasFavorite -> 1L
                        !outcome.value && wasFavorite -> -1L
                        else -> 0L
                    }
                    relation = relation.copy(favorite = outcome.value)
                    showFavoritePanel = false
                    message = if (outcome.value) "已收藏" else "已取消收藏"
                }
                is WriteOutcome.Rejected -> {
                    panelMessage = outcome.error.message
                    message = outcome.error.message
                }
                is WriteOutcome.Uncertain -> {
                    val text = "收藏结果未确认：${outcome.error.message}"
                    panelMessage = text
                    message = text
                    favoriteReloadKey++
                    refreshRelation()
                }
            }
        }
    }

    fun toggleLater() {
        val remove = inLater == true
        runInteraction("later") {
            val outcome = if (remove) {
                library.removeFromLaterVideo(aid = aid, bvid = bvid)
            } else {
                library.addToLater(aid = aid, bvid = bvid)
            }
            when (outcome) {
                is WriteOutcome.Confirmed -> {
                    inLater = !remove
                    message = if (remove) "已从稍后再看移除" else "已加入稍后再看"
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = if (remove) {
                        "移除稍后再看结果未确认：${outcome.error.message}"
                    } else {
                        "加入稍后再看结果未确认：${outcome.error.message}"
                    }
                    refreshOwnerState()
                }
            }
        }
    }

    fun openSharePanel() {
        panelMessage = null
        showSharePanel = true
    }

    fun dismissSharePanel() {
        if (pending == null) showSharePanel = false
    }

    fun closeSharePanel() {
        showSharePanel = false
    }

    fun copyShareLink() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("视频链接", shareLink))
        val text = if (clipboard == null) "无法访问剪贴板" else "链接已复制"
        panelMessage = text
        message = text
    }

    fun shareToSystem() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, shareLink)
        }
        val opened = runCatching {
            context.startActivity(Intent.createChooser(intent, "分享视频"))
        }.isSuccess
        if (!opened) {
            val text = "无法调起系统分享，请复制链接"
            panelMessage = text
            message = text
        }
    }

    fun confirmShare() {
        runInteraction("share") {
            when (
                val outcome = repo.share(
                    aid = aid,
                    bvid = bvid,
                    baselineShareCount = shareCount
                        ?.takeIf { it in 0..Int.MAX_VALUE }
                        ?.toInt(),
                )
            ) {
                is WriteOutcome.Confirmed -> {
                    val current = shareCount ?: 0L
                    val reported = outcome.value.toLong()
                    val nextCount = if (reported > current) reported else current + 1L
                    shareCountOverride = nextCount
                    showSharePanel = false
                    message = "已记录分享（$nextCount）"
                }
                is WriteOutcome.Rejected -> {
                    panelMessage = outcome.error.message
                    message = outcome.error.message
                }
                is WriteOutcome.Uncertain -> {
                    val text = "分享计数未确认：${outcome.error.message}"
                    panelMessage = text
                    message = text
                    refreshShareCount()
                }
            }
        }
    }

    fun toggleTriple() {
        dismissMoreMenu()
        if (loggedIn && relation.like && relation.coinCount > 0 && relation.favorite) {
            message = "已三连"
            return
        }
        runInteraction("triple") {
            when (val outcome = repo.triple(aid, bvid)) {
                is WriteOutcome.Confirmed -> {
                    val result = outcome.value
                    val wasLike = relation.like
                    val wasFavorite = relation.favorite
                    val previousCoins = relation.coinCount
                    val nextCoins = maxOf(previousCoins, result.multiply.coerceAtLeast(if (result.coined) 1 else 0))
                    relation = relation.copy(
                        like = relation.like || result.liked,
                        favorite = relation.favorite || result.favorited,
                        coinCount = nextCoins,
                    )
                    if (!wasLike && result.liked) likeDelta += 1L
                    if (!wasFavorite && result.favorited) favoriteDelta += 1L
                    coinDelta += (nextCoins - previousCoins).coerceAtLeast(0).toLong()
                    val succeeded = buildList {
                        if (result.liked) add("点赞")
                        if (result.coined) add("投币")
                        if (result.favorited) add("收藏")
                    }
                    message = when {
                        succeeded.size == 3 -> "三连成功"
                        succeeded.isNotEmpty() -> "三连部分成功：${succeeded.joinToString("、")}已生效"
                        else -> "三连未生效，请刷新互动状态后重试"
                    }
                    refreshRelation()
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = "三连结果未确认：${outcome.error.message}"
                    refreshRelation()
                }
            }
        }
    }

    fun toggleFollow() {
        val mid = ownerMid?.takeIf { it > 0L } ?: return
        val target = !followed
        runInteraction("follow") {
            when (val outcome = repo.follow(mid, target)) {
                is WriteOutcome.Confirmed -> {
                    followed = outcome.value
                    relation = relation.copy(followed = outcome.value)
                    userRelation = userRelation.copy(followed = outcome.value)
                    message = if (outcome.value) "已关注" else "已取消关注"
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = "关注结果未确认：${outcome.error.message}"
                    refreshRelation()
                }
            }
        }
    }

    fun requestBlockToggle() {
        val mid = ownerMid?.takeIf { it > 0L } ?: return
        if (userRelation.blocked) toggleBlock(mid) else confirmBlockVisible = true
    }

    fun confirmBlock() {
        confirmBlockVisible = false
        val mid = ownerMid?.takeIf { it > 0L } ?: return
        toggleBlock(mid)
    }

    fun dismissBlockConfirm() {
        confirmBlockVisible = false
    }

    private fun toggleBlock(mid: Long) {
        val target = !userRelation.blocked
        runInteraction("block") {
            when (val outcome = repo.block(mid, target)) {
                is WriteOutcome.Confirmed -> {
                    userRelation = userRelation.copy(
                        blocked = outcome.value,
                        followed = if (outcome.value) false else userRelation.followed,
                    )
                    if (outcome.value) {
                        relation = relation.copy(followed = false)
                        followed = false
                    }
                    message = if (outcome.value) "已拉黑该 UP 主" else "已取消拉黑"
                    refreshRelation()
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = "拉黑结果未确认：${outcome.error.message}"
                    refreshRelation()
                }
            }
        }
    }

    fun removeFollower() {
        val mid = ownerMid?.takeIf { it > 0L } ?: return
        runInteraction("remove-fan") {
            when (val outcome = repo.removeFollower(mid)) {
                is WriteOutcome.Confirmed -> {
                    userRelation = userRelation.copy(followedBy = false)
                    message = "已移除该粉丝"
                }
                is WriteOutcome.Rejected -> message = outcome.error.message
                is WriteOutcome.Uncertain -> {
                    message = "移除粉丝结果未确认：${outcome.error.message}"
                    refreshRelation()
                }
            }
        }
    }
}

@Composable
fun rememberVideoInteractionState(
    aid: Long?,
    bvid: String?,
    ownerMid: Long?,
    initialFollowed: Boolean? = null,
    onLoginRequired: (() -> Unit)? = null,
    initialLikeCount: Long? = null,
    initialCoinCount: Long? = null,
    initialFavoriteCount: Long? = null,
    initialShareCount: Long? = null,
): VideoInteractionState {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val latestNavigator = rememberUpdatedState(navigator)
    val scope = rememberCoroutineScope()
    val repo = remember(app) { InteractionRepository(app.apiClient, app.accountStore) }
    val library = remember(app) {
        LibraryRepository(
            api = app.apiClient,
            accountStore = app.accountStore,
            cacheDir = File(app.filesDir, "library"),
            httpClients = app.httpClients,
        )
    }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val loggedIn = main?.isAuthenticated == true
    val mainAccountId = main?.accountId
    val state = remember(aid, bvid, ownerMid, mainAccountId, loggedIn) {
        VideoInteractionState(
            repo = repo,
            library = library,
            scope = scope,
            context = context,
            aid = aid,
            bvid = bvid,
            ownerMid = ownerMid,
            initialFollowed = initialFollowed,
            loggedIn = loggedIn,
            mainAccountId = mainAccountId,
            onLoginRequired = onLoginRequired,
            navigateLogin = { latestNavigator.value.navigate(Login) },
            initialLikeCount = initialLikeCount,
            initialCoinCount = initialCoinCount,
            initialFavoriteCount = initialFavoriteCount,
            initialShareCount = initialShareCount,
        )
    }
    LaunchedEffect(state) { state.initialize() }
    return state
}

/**
 * Fixed bottom action shelf matching the HyperOS 4 prototype (`docs/ui-system/overview.png`):
 * Like, Coin, Favorite, Share (or More on narrow widths) plus a prominent solid pill for Comments.
 */
@Composable
fun VideoBottomActionShelf(
    state: VideoInteractionState,
    commentCount: Long,
    onOpenComments: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val commentLabel = if (commentCount > 0L) "评论 ${formatCompactCount(commentCount)}" else "评论"
    Column(modifier = modifier.fillMaxWidth().background(colors.background)) {
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.divider))
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            val narrow = maxWidth < 336.dp
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                InteractionActionButton(
                    icon = InteractionIcons.ThumbUp,
                    label = "点赞",
                    count = state.likeCount,
                    selected = state.relation.like,
                    enabled = state.pending == null,
                    modifier = Modifier.weight(1f),
                    onClick = state::toggleLike,
                )
                if (!narrow) {
                    InteractionActionButton(
                        icon = InteractionIcons.Coin,
                        label = "投币",
                        count = state.coinCount,
                        selected = state.relation.coinCount > 0,
                        enabled = state.pending == null,
                        modifier = Modifier.weight(1f),
                        onClick = state::openCoinPanel,
                    )
                }
                InteractionActionButton(
                    icon = InteractionIcons.Star,
                    label = "收藏",
                    count = state.favoriteCount,
                    selected = state.relation.favorite,
                    enabled = state.pending == null,
                    modifier = Modifier.weight(1f),
                    onClick = state::openFavoritePanel,
                )
                if (!narrow) {
                    InteractionActionButton(
                        icon = BiliIcons.Share,
                        label = "分享",
                        count = state.shareCount,
                        selected = false,
                        enabled = state.pending == null,
                        modifier = Modifier.weight(1f),
                        onClick = state::openSharePanel,
                    )
                } else {
                    Box(modifier = Modifier.weight(1f)) {
                        InteractionActionButton(
                            icon = BiliIcons.MoreVert,
                            label = "更多",
                            count = null,
                            selected = false,
                            enabled = state.pending == null,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = state::openMoreMenu,
                        )
                        MoreMenu(state = state, compact = true, includeFollow = false)
                    }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.width(4.dp))
                val commentInteraction = remember { MutableInteractionSource() }
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .pressScale(commentInteraction)
                        .clip(Corners.full)
                        .background(colors.accent, Corners.full)
                        .clickable(
                            interactionSource = commentInteraction,
                            indication = PressFeedback.overlay(Corners.full),
                            role = Role.Button,
                            onClick = onOpenComments,
                        )
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = BiliIcons.Comment,
                        contentDescription = null,
                        tint = colors.onAccent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = commentLabel,
                        style = TextStyles.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
                        color = colors.onAccent,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

private fun formatCompactCount(count: Long): String = when {
    count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
    else -> count.toString()
}

/**
 * Compact monochrome inline icon row for the YouTube-style video detail layout:
 * Like, Coin, Share, Favorite, and More (`...` with Triple/Dislike/WatchLater/Block).
 */
@Composable
fun VideoInlineActionRow(
    state: VideoInteractionState,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        InlineVideoIconButton(
            icon = InteractionIcons.ThumbUp,
            contentDescription = if (state.relation.like) "取消点赞" else "点赞",
            selected = state.relation.like,
            enabled = state.pending == null,
            onClick = state::toggleLike,
        )
        InlineVideoIconButton(
            icon = InteractionIcons.Coin,
            contentDescription = "投币",
            selected = state.relation.coinCount > 0,
            enabled = state.pending == null,
            onClick = state::openCoinPanel,
        )
        InlineVideoIconButton(
            icon = BiliIcons.Share,
            contentDescription = "分享",
            selected = false,
            enabled = state.pending == null,
            onClick = state::openSharePanel,
        )
        InlineVideoIconButton(
            icon = InteractionIcons.Star,
            contentDescription = if (state.relation.favorite) "已收藏" else "收藏",
            selected = state.relation.favorite,
            enabled = state.pending == null,
            onClick = state::openFavoritePanel,
        )
        Box {
            InlineVideoIconButton(
                icon = BiliIcons.MoreVert,
                contentDescription = "更多操作",
                selected = false,
                enabled = state.pending == null,
                onClick = state::openMoreMenu,
            )
            MoreMenu(state = state, compact = false, includeFollow = false)
        }
    }
}

@Composable
private fun InlineVideoIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(36.dp)
            .pressScale(interaction)
            .then(
                if (selected) {
                    Modifier.hyperOsControlSurface(shape = Corners.full)
                } else {
                    Modifier.clip(Corners.full)
                },
            )
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                enabled = enabled,
                role = Role.Button,
                onClickLabel = contentDescription,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (selected) colors.text else colors.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
fun VideoInteractionBar(
    state: VideoInteractionState,
    modifier: Modifier = Modifier,
    includeFollowInMore: Boolean = false,
) {
    val colors = ExtendedTheme.colors
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = maxWidth < 288.dp
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                    InteractionActionButton(
                        icon = InteractionIcons.ThumbUp,
                        label = "点赞",
                        count = state.likeCount,
                        selected = state.relation.like,
                        enabled = state.pending == null,
                        modifier = Modifier.weight(1f),
                        onClick = state::toggleLike,
                    )
                    InteractionActionButton(
                        icon = InteractionIcons.Coin,
                        label = "投币",
                        count = state.coinCount,
                        selected = state.relation.coinCount > 0,
                        enabled = state.pending == null,
                        modifier = Modifier.weight(1f),
                        onClick = state::openCoinPanel,
                    )
                    InteractionActionButton(
                        icon = InteractionIcons.Star,
                        label = "收藏",
                        count = state.favoriteCount,
                        selected = state.relation.favorite,
                        enabled = state.pending == null,
                        modifier = Modifier.weight(1f),
                        onClick = state::openFavoritePanel,
                    )
                    InteractionActionButton(
                        icon = BiliIcons.Bookmark,
                        label = "稍后看",
                        count = null,
                        selected = state.inLater == true,
                        enabled = state.pending == null,
                        modifier = Modifier.weight(1f),
                        onClick = state::toggleLater,
                    )
                    if (!compact) {
                        InteractionActionButton(
                            icon = BiliIcons.Share,
                            label = "分享",
                            count = state.shareCount,
                            selected = false,
                            enabled = state.pending == null,
                            modifier = Modifier.weight(1f),
                            onClick = state::openSharePanel,
                        )
                    }
                    Box(modifier = Modifier.weight(1f)) {
                        InteractionActionButton(
                            icon = BiliIcons.MoreVert,
                            label = "更多",
                            count = null,
                            selected = false,
                            enabled = state.pending == null,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = state::openMoreMenu,
                        )
                        MoreMenu(state = state, compact = compact, includeFollow = includeFollowInMore)
                    }
                }
            if (!state.loggedIn) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (state.showFollow) "登录后可关注、点赞、投币和收藏" else "登录后可点赞、投币和收藏",
                        style = TextStyles.caption,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    GlassButton(text = "去登录", prominent = false, onClick = state::requestLogin)
                }
            } else if (state.relationError != null && state.relationLoaded) {
                Text(
                    text = "互动状态加载失败：${state.relationError.orEmpty()}",
                    style = TextStyles.caption,
                    color = colors.warning,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            state.message?.let { currentMessage ->
                Text(
                    text = currentMessage,
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun MoreMenu(
    state: VideoInteractionState,
    compact: Boolean,
    includeFollow: Boolean,
) {
    val colors = ExtendedTheme.colors
    val blocked = state.blocked
    val showAuthorGroup = state.showFollow && (includeFollow || state.loggedIn)
    val tripleActive = state.relation.like && state.relation.coinCount > 0 && state.relation.favorite
    GlassDropdownMenu(
        expanded = state.showMoreMenu,
        onDismissRequest = state::dismissMoreMenu,
    ) {
        GlassDropdownItem(
            text = if (tripleActive) "三连（已三连）" else "三连",
            selected = tripleActive,
            leadingIcon = InteractionIcons.Triple,
            onClick = {
                if (state.pending == null) state.toggleTriple()
            },
        )
        GlassDropdownItem(
            text = if (state.relation.dislike) "取消点踩" else "点踩",
            selected = state.relation.dislike,
            leadingIcon = InteractionIcons.ThumbDown,
            onClick = {
                if (state.pending == null) {
                    state.dismissMoreMenu()
                    state.toggleDislike()
                }
            },
        )
        GlassDropdownItem(
            text = if (state.inLater == true) "移出稍后再看" else "加入稍后再看",
            selected = state.inLater == true,
            leadingIcon = if (state.inLater == true) BiliIcons.Check else BiliIcons.Bookmark,
            onClick = {
                if (state.pending == null) {
                    state.dismissMoreMenu()
                    state.toggleLater()
                }
            },
        )
        if (compact) {
            GlassDropdownItem(
                text = "分享",
                leadingIcon = BiliIcons.Share,
                onClick = {
                    if (state.pending == null) {
                        state.dismissMoreMenu()
                        state.openSharePanel()
                    }
                },
            )
        }
        if (showAuthorGroup) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .height(1.dp)
                    .background(colors.inset),
            )
            Text(
                text = "作者",
                style = TextStyles.footnote,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            val relationCaption = when {
                blocked -> "已拉黑该 UP 主"
                state.followed && state.userRelation.followedBy -> "已互相关注"
                state.userRelation.followedBy -> "对方关注了你"
                else -> null
            }
            if (relationCaption != null) {
                Text(
                    text = relationCaption,
                    style = TextStyles.footnote,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (includeFollow) {
                GlassDropdownItem(
                    text = when {
                        state.pending == "follow" -> "处理中…"
                        state.followed -> "取消关注"
                        else -> "关注"
                    },
                    onClick = {
                        if (state.pending == null) {
                            state.dismissMoreMenu()
                            state.toggleFollow()
                        }
                    },
                )
            }
            if (state.loggedIn) {
                GlassDropdownItem(
                    text = when {
                        state.pending == "block" -> "处理中…"
                        blocked -> "取消拉黑"
                        else -> "拉黑 UP 主"
                    },
                    selected = blocked,
                    destructive = !blocked,
                    onClick = {
                        if (state.pending == null) {
                            state.dismissMoreMenu()
                            state.requestBlockToggle()
                        }
                    },
                )
                if (state.userRelation.followedBy) {
                    GlassDropdownItem(
                        text = if (state.pending == "remove-fan") "处理中…" else "移除粉丝",
                        onClick = {
                            if (state.pending == null) {
                                state.dismissMoreMenu()
                                state.removeFollower()
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun VideoInteractionDialogs(state: VideoInteractionState) {
    val colors = ExtendedTheme.colors
    LaunchedEffect(state, state.showFavoritePanel, state.favoriteReloadKey) {
        if (state.showFavoritePanel) state.loadFavoriteFolders()
    }
    if (state.confirmBlockVisible) {
        GlassConfirmDialog(
            title = "拉黑这位 UP 主？",
            message = if (state.followed) "拉黑会同时取消关注。" else "之后可以在这里取消拉黑。",
            confirmText = "拉黑",
            onConfirm = state::confirmBlock,
            onDismiss = state::dismissBlockConfirm,
            destructive = true,
            confirmEnabled = state.pending == null,
        )
    }
    if (state.showCoinPanel) {
        val coinCount = state.relation.coinCount
        GlassDialog(
            title = "投币支持",
            onDismiss = state::dismissCoinPanel,
            dismissEnabled = state.pending == null,
            actions = {
                GlassButton(
                    text = "取消",
                    onClick = state::closeCoinPanel,
                    prominent = false,
                )
                GlassButton(
                    text = "确认投币",
                    enabled = state.canConfirmCoin,
                    onClick = state::confirmCoin,
                )
            },
        ) {
            Text(
                text = "每个稿件最多投 2 枚硬币，当前已投 $coinCount 枚。",
                style = TextStyles.caption,
                color = colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                listOf(1 to "1 枚硬币", 2 to "2 枚硬币").forEach { (choice, label) ->
                    val selected = state.coinChoice == choice
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .hyperOsControlSurface(shape = Corners.md, selected = selected)
                            .clickable(role = Role.RadioButton) { state.selectCoinCount(choice) }
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                    ) {
                        Icon(
                            imageVector = InteractionIcons.Coin,
                            contentDescription = null,
                            tint = if (selected) colors.onInvertChip else colors.text,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = label,
                            style = TextStyles.label,
                            color = if (selected) colors.onInvertChip else colors.text,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlassCheckbox(
                    checked = state.relation.like || state.coinAlsoLike,
                    onCheckedChange = { checked -> state.updateCoinAlsoLike(checked) },
                    enabled = !state.relation.like,
                )
                Text(
                    text = if (state.relation.like) "已点赞" else "同时点赞",
                    style = TextStyles.bodyCompact,
                    color = colors.text,
                )
            }
            if (coinCount >= 2) {
                Text("已投满 2 枚硬币", style = TextStyles.caption, color = colors.warning)
            }
            state.panelMessage?.let { text ->
                Text(text = text, style = TextStyles.caption, color = colors.warning)
            }
        }
    }
    if (state.showFavoritePanel) {
        val folders = state.favoriteFolders
        GlassDialog(
            title = "选择收藏夹",
            onDismiss = state::dismissFavoritePanel,
            dismissEnabled = state.pending == null,
            scrollable = false,
            actions = {
                GlassButton(
                    text = "取消",
                    onClick = state::closeFavoritePanel,
                    prominent = false,
                )
                GlassButton(
                    text = "确认",
                    enabled = state.canConfirmFavorite,
                    onClick = state::confirmFavorite,
                )
            },
        ) {
            when {
                state.favoriteLoading -> Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                state.favoriteError != null -> Column {
                    Text(
                        text = "收藏夹加载失败：${state.favoriteError.orEmpty()}",
                        style = TextStyles.caption,
                        color = colors.warning,
                    )
                    GlassTextButton(text = "重试", onClick = state::retryFavoriteFolders)
                }
                folders.isNullOrEmpty() -> Text(
                    text = "暂无可用收藏夹，请先在收藏夹页面创建。",
                    style = TextStyles.caption,
                    color = colors.textSecondary,
                )
                else -> LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                ) {
                    items(folders.orEmpty(), key = { it.id }) { folder ->
                        val checked = folder.id in state.favoriteSelection
                        val canToggle = checked || !folder.isFull
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(enabled = canToggle) {
                                    state.toggleFavoriteFolder(folder.id)
                                }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassCheckbox(
                                checked = checked,
                                onCheckedChange = null,
                                enabled = canToggle,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.title,
                                    style = TextStyles.bodyCompact,
                                    color = if (canToggle) colors.text else colors.textDisabled,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${folder.mediaCount} 个内容 · " +
                                        (if (folder.isPublic) "公开" else "私密") +
                                        if (!checked && folder.isFull) " · 已满" else "",
                                    style = TextStyles.footnote,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                    }
                }
            }
            Text(
                text = "勾选要加入的收藏夹，取消勾选会从对应收藏夹移除。",
                style = TextStyles.footnote,
                color = colors.textSecondary,
            )
            state.panelMessage?.let { text ->
                Text(text = text, style = TextStyles.caption, color = colors.warning)
            }
        }
    }
    if (state.showSharePanel) {
        GlassDialog(
            title = "分享视频",
            onDismiss = state::dismissSharePanel,
            dismissEnabled = state.pending == null,
            actions = {
                GlassButton(
                    text = "关闭",
                    onClick = state::closeSharePanel,
                    prominent = false,
                )
                GlassButton(
                    text = "分享并计数",
                    enabled = state.pending == null,
                    onClick = state::confirmShare,
                )
            },
        ) {
            Text(text = state.shareLink, style = TextStyles.bodyCompact, color = colors.text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassTextButton(text = "复制链接", onClick = state::copyShareLink)
                GlassTextButton(text = "系统分享", onClick = state::shareToSystem)
            }
            Text(
                text = "当前已分享 ${state.shareCount ?: 0} 次，可直接复制链接或调用系统分享。",
                style = TextStyles.footnote,
                color = colors.textSecondary,
            )
            state.panelMessage?.let { text ->
                Text(text = text, style = TextStyles.caption, color = colors.warning)
            }
        }
    }
}

@Composable
private fun InteractionActionButton(
    icon: ImageVector,
    label: String,
    count: Long?,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val tint = when {
        !enabled -> colors.textDisabled
        selected -> colors.accent
        else -> colors.textSecondary
    }
    val countColor = when {
        !enabled -> colors.textDisabled
        selected -> colors.accent
        else -> colors.textSecondary
    }
    Column(
        modifier = modifier
            .heightIn(min = 62.dp)
            .clip(Corners.md)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = 6.dp, horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
        if (count != null) {
            Text(
                text = formatInteractionCount(count),
                style = TextStyles.micro,
                color = countColor,
                maxLines = 1,
                textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = TextStyles.footnote,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun formatInteractionCount(count: Long): String = when {
    count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
    count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
    else -> count.coerceAtLeast(0L).toString()
}

internal fun interactionErrorMessage(error: DomainError): String = when (error) {
    is DomainError.LoginExpired -> error.message.ifBlank { "请先登录后操作" }
    is DomainError.Verification -> error.message.ifBlank { "需要完成安全验证" }
    is DomainError.Offline, is DomainError.Timeout -> "网络异常，请检查连接后重试"
    else -> error.message.ifBlank { "操作失败，请重试" }
}
