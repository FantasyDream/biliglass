package dev.biliglass.feature.video

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Web
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

internal data class VideoNoteItem(
    val cvid: Long,
    val summary: String,
    val publishedText: String,
    val authorName: String,
    val authorFace: String?,
    val authorMid: Long?,
)

internal data class VideoNotePage(
    val items: List<VideoNoteItem> = emptyList(),
    val page: Int = 1,
    val total: Long = 0L,
    val hasMore: Boolean = false,
)

internal class VideoNoteRepository(
    private val api: ApiClient,
    private val csrfProvider: () -> String? = { null },
) {
    suspend fun load(
        aid: Long,
        page: Int = 1,
        pageSize: Int = VIDEO_DETAIL_NOTE_PAGE_SIZE,
    ): ApiResult<VideoNotePage> {
        if (aid <= 0L) {
            return ApiResult.Failure(
                error = DomainError.BusinessRejected("缺少视频 ID", "video-note-missing-aid"),
                layer = FailureLayer.Protocol,
                diagnostic = "video-note-missing-aid",
            )
        }
        val safePage = page.coerceAtLeast(1)
        val safePageSize = pageSize.coerceIn(1, 50)
        val query = buildMap {
            put("oid", aid.toString())
            put("oid_type", "0")
            put("pn", safePage.toString())
            put("ps", safePageSize.toString())
            csrfProvider()?.trim()?.takeIf { it.isNotEmpty() }?.let { put("csrf", it) }
        }
        return when (
            val result = api.getEnvelope(
                role = AccountRole.Main,
                path = VIDEO_DETAIL_NOTE_LIST_PATH,
                query = query,
                queryKey = "video-notes:$aid:$safePage:$safePageSize",
                allowNullData = true,
            )
        ) {
            is ApiResult.Success -> ApiResult.Success(
                value = parseVideoNotePage(result.value.data, safePage, safePageSize),
                httpStatus = result.httpStatus,
                businessCode = result.businessCode,
            )
            is ApiResult.Failure -> result
        }
    }
}

internal fun parseVideoNotePage(
    data: JsonElement?,
    requestedPage: Int,
    pageSize: Int = VIDEO_DETAIL_NOTE_PAGE_SIZE,
): VideoNotePage {
    val root = data as? JsonObject ?: return VideoNotePage(page = requestedPage.coerceAtLeast(1))
    val rawItems: List<JsonElement> = (root["list"] as? JsonArray)
        ?: (root["items"] as? JsonArray)
        ?: (root["notes"] as? JsonArray)
        ?: emptyList()
    val items = rawItems.mapNotNull { (it as? JsonObject)?.let(::parseVideoNoteItem) }
    val pageObject = root["page"] as? JsonObject
    val declaredTotal = pageObject?.longOrNull("total")
        ?: root.longOrNull("total")
        ?: root.longOrNull("count")
    val safePage = requestedPage.coerceAtLeast(1)
    val safePageSize = pageSize.coerceAtLeast(1)
    val hasMore = items.isNotEmpty() && if (declaredTotal != null) {
        safePage * safePageSize.toLong() < declaredTotal
    } else {
        items.size >= safePageSize
    }
    return VideoNotePage(
        items = items,
        page = safePage,
        total = declaredTotal?.coerceAtLeast(0L) ?: 0L,
        hasMore = hasMore,
    )
}

private fun parseVideoNoteItem(obj: JsonObject): VideoNoteItem? {
    val cvid = obj.longOrNull("cvid") ?: obj.longOrNull("id") ?: return null
    if (cvid <= 0L) return null
    val author = obj["author"] as? JsonObject ?: obj["user"] as? JsonObject
    val rawSummary = obj.stringOrNull("summary")?.trim()
        ?: obj.stringOrNull("title")?.trim()
        ?: ""
    val published = obj.stringOrNull("pubtime") ?: obj.stringOrNull("pub_time") ?: ""
    return VideoNoteItem(
        cvid = cvid,
        summary = rawSummary.ifBlank { "这篇视频笔记已整理为图文内容" },
        publishedText = formatVideoNotePublishedTime(published),
        authorName = author?.stringOrNull("name")?.trim()?.takeIf { it.isNotEmpty() } ?: "Bilibili 用户",
        authorFace = author?.stringOrNull("face")?.let(::normalizeVideoDetailImageUrl),
        authorMid = author?.longOrNull("mid") ?: obj.longOrNull("mid"),
    )
}

@Composable
internal fun VideoDetailNotesDialog(
    videoTitle: String,
    aid: Long,
    isSteinGate: Boolean,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val app = context.applicationContext as? BiliGlassApp
    val navigator = LocalNavigator.current
    val repository = remember(app) {
        app?.let { application ->
            VideoNoteRepository(
                api = application.apiClient,
                csrfProvider = {
                    application.accountStore.snapshot(AccountRole.Main)
                        .credentials?.cookies?.get("bili_jct")
                },
            )
        }
    }
    val scope = rememberCoroutineScope()
    var items by remember(aid) { mutableStateOf(emptyList<VideoNoteItem>()) }
    var total by remember(aid) { mutableLongStateOf(0L) }
    var loadedPage by remember(aid) { mutableIntStateOf(0) }
    var hasMore by remember(aid) { mutableStateOf(false) }
    var loading by remember(aid) { mutableStateOf(true) }
    var loadingMore by remember(aid) { mutableStateOf(false) }
    var errorMessage by remember(aid) { mutableStateOf<String?>(null) }
    var reloadKey by remember(aid) { mutableIntStateOf(0) }
    val createUrl = remember(aid, isSteinGate) { buildVideoDetailNoteCreateUrl(aid, isSteinGate) }

    LaunchedEffect(aid, reloadKey, repository) {
        items = emptyList()
        total = 0L
        loadedPage = 0
        hasMore = false
        loadingMore = false
        errorMessage = null
        if (repository == null || aid <= 0L) {
            loading = false
            errorMessage = "当前页面无法加载视频笔记"
            return@LaunchedEffect
        }
        loading = true
        when (val result = repository.load(aid, page = 1)) {
            is ApiResult.Success -> {
                val page = result.value
                items = page.items
                total = page.total
                loadedPage = page.page
                hasMore = page.hasMore && page.items.isNotEmpty()
                errorMessage = null
            }
            is ApiResult.Failure -> {
                errorMessage = result.error.message.ifBlank { "笔记加载失败" }
            }
        }
        loading = false
    }

    fun loadMore() {
        val repo = repository ?: return
        if (loading || loadingMore || !hasMore) return
        val nextPage = loadedPage + 1
        loadingMore = true
        scope.launch {
            when (val result = repo.load(aid, page = nextPage)) {
                is ApiResult.Success -> {
                    val page = result.value
                    items = (items + page.items).distinctBy { it.cvid }
                    total = maxOf(total, page.total)
                    loadedPage = maxOf(loadedPage, nextPage)
                    hasMore = page.hasMore && page.items.isNotEmpty()
                    errorMessage = null
                }
                is ApiResult.Failure -> {
                    errorMessage = result.error.message.ifBlank { "加载更多笔记失败" }
                }
            }
            loadingMore = false
        }
    }

    val subtitle = when {
        loading && items.isEmpty() -> "正在获取笔记…"
        total > 0L -> "共 $total 篇笔记"
        else -> videoTitle.trim().takeIf { it.isNotEmpty() }
    }

    GlassDialog(
        title = "视频笔记",
        subtitle = subtitle,
        onDismiss = onDismiss,
        actions = {
            VideoDetailNoteCreateButton(
                text = "开始记笔记",
                enabled = createUrl != null,
                onClick = {
                    createUrl?.let { url ->
                        onDismiss()
                        navigator.navigate(Web(url))
                    }
                },
            )
        },
    ) {
        when {
            loading && items.isEmpty() -> VideoDetailNotesLoading()
            errorMessage != null && items.isEmpty() -> VideoDetailNotesMessage(
                title = "笔记暂时无法加载",
                message = errorMessage.orEmpty(),
                actionLabel = "重试",
                onAction = { reloadKey++ },
            )
            items.isEmpty() -> VideoDetailNotesMessage(
                title = "还没有公开笔记",
                message = "这篇视频暂时没有可查看的笔记，可以先整理一篇。",
                actionLabel = "重新加载",
                onAction = { reloadKey++ },
            )
            else -> {
                items.forEachIndexed { index, note ->
                    VideoDetailNoteRow(
                        note = note,
                        onClick = {
                            buildVideoDetailNoteReadUrl(note.cvid)?.let { url ->
                                onDismiss()
                                navigator.navigate(Web(url))
                            }
                        },
                    )
                    if (index != items.lastIndex) DetailHairline()
                }
                errorMessage?.takeIf { it.isNotBlank() }?.let { message ->
                    DetailNotice(
                        text = message,
                        tint = ExtendedTheme.colors.textSecondary,
                        onClick = { errorMessage = null },
                    )
                }
                if (loadingMore) {
                    VideoDetailNotesLoading(compact = true)
                } else if (hasMore) {
                    DetailTextAction(
                        text = "加载更多笔记",
                        onClick = ::loadMore,
                        modifier = Modifier.fillMaxWidth(),
                        tint = DetailEmphasis,
                    )
                }
            }
        }
    }
}

@Composable
private fun VideoDetailNoteRow(
    note: VideoNoteItem,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                role = Role.Button,
                onClickLabel = "查看笔记",
                onClick = onClick,
            )
            .padding(horizontal = 2.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
    ) {
        DetailNetworkAvatar(
            face = note.authorFace,
            name = note.authorName,
            size = 38.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = note.authorName,
                    style = TextStyles.label.copy(fontWeight = FontWeight.Medium),
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (note.publishedText.isNotBlank()) {
                    Text(
                        text = note.publishedText,
                        style = TextStyles.footnote,
                        color = colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Text(
                text = note.summary,
                style = TextStyles.bodyCompact,
                color = colors.text,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "阅读全文",
                style = TextStyles.footnote.copy(fontWeight = FontWeight.Medium),
                color = DetailEmphasis,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun VideoDetailNotesLoading(compact: Boolean = false) {
    val colors = ExtendedTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 44.dp else 160.dp)
            .padding(horizontal = 8.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(
            color = DetailEmphasis,
            strokeWidth = 2.dp,
            modifier = Modifier.size(20.dp),
        )
        if (!compact) {
            Text(
                text = "正在加载笔记…",
                style = TextStyles.caption,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 10.dp),
            )
        }
    }
}

@Composable
private fun VideoDetailNotesMessage(
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DetailLineIcon(
            glyph = DetailGlyph.List,
            contentDescription = null,
            tint = DetailEmphasis,
            modifier = Modifier.size(24.dp),
        )
        Text(
            text = title,
            style = TextStyles.nameCompact,
            color = colors.text,
        )
        Text(
            text = message,
            style = TextStyles.caption,
            color = colors.textSecondary,
        )
        DetailTextAction(
            text = actionLabel,
            onClick = onAction,
            tint = DetailEmphasis,
        )
    }
}

@Composable
private fun VideoDetailNoteCreateButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    GlassButton(
        text = text,
        enabled = enabled,
        prominent = true,
        onClick = onClick,
    )
}

private fun JsonObject.stringOrNull(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    return primitive.content
}

private fun JsonObject.longOrNull(key: String): Long? = stringOrNull(key)?.toLongOrNull()
