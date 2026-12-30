package dev.biliglass.feature.interaction

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.comments.CommentDraft
import dev.biliglass.data.comments.CommentDraftStore
import dev.biliglass.data.comments.CommentEmotePackage
import dev.biliglass.data.comments.CommentItem
import dev.biliglass.data.comments.CommentRecordSettings
import dev.biliglass.data.comments.CommentRepository
import dev.biliglass.data.comments.DraftAttachment
import dev.biliglass.data.common.DomainError
import dev.biliglass.data.library.LocalReplyStore
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.BiliIcons
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.glass.hyperOsControlSurface
import dev.biliglass.designsystem.glass.translucentGlass
import dev.biliglass.designsystem.theme.Corners
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.PressFeedback
import dev.biliglass.designsystem.theme.SmoothCornerShape
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.designsystem.theme.pressScale
import dev.biliglass.media.AppImageLoader
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun CommentComposer(
    oid: Long,
    type: Int = 1,
    root: Long = 0L,
    parent: Long = 0L,
    replyToName: String? = null,
    initialText: String = "",
    modifier: Modifier = Modifier,
    ownerMid: Long? = null,
    ownerName: String? = null,
    parentMid: Long? = null,
    bvid: String? = null,
    videoTitle: String? = null,
    onPosted: (CommentItem?) -> Unit = {},
    onCancel: (() -> Unit)? = null,
    onLoginRequired: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val colors = ExtendedTheme.colors
    val scope = rememberCoroutineScope()
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val main = sessions[AccountRole.Main]
    val loggedIn = main?.isAuthenticated == true
    val accountId = main?.accountId

    if (!loggedIn) {
        val sheetShape = remember { SmoothCornerShape(24.dp, top = true, bottom = false) }
        Column(
            modifier = modifier
                .fillMaxWidth()
                .translucentGlass(
                    shape = sheetShape,
                    alpha = 0.96f,
                    blur = 22.dp,
                    borderWidth = 0.5.dp,
                    elevation = 12.dp,
                )
                .padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .height(4.dp)
                    .clip(Corners.full)
                    .background(colors.text.copy(alpha = 0.18f)),
            )
            Text(
                text = "登录后发表评论、上传图片与查看回复",
                style = TextStyles.bodyCompact,
                color = colors.text,
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onCancel != null) {
                    GlassButton(
                        text = "取消",
                        prominent = false,
                        onClick = onCancel,
                    )
                }
                GlassButton(
                    text = "登录",
                    prominent = true,
                    onClick = {
                        if (onLoginRequired != null) onLoginRequired() else navigator.navigate(Login)
                    },
                )
            }
        }
        return
    }

    val repo = remember(app) {
        CommentRepository(
            api = app.apiClient,
            uploadClients = app.httpClients,
            rpc = app.rpcTransport,
            accountStore = app.accountStore,
            replyStore = LocalReplyStore(File(app.filesDir, "library")),
            recordSettings = CommentRecordSettings(File(app.filesDir, "library")),
        )
    }
    val draftStore = remember(app) { CommentDraftStore(File(app.filesDir, "library")) }
    val draftKey = "$oid:$type:$root:$parent"
    val loadKey = "${accountId ?: "anonymous"}:$draftKey"
    var text by remember { mutableStateOf(initialText) }
    var attachments by remember { mutableStateOf<List<DraftAttachment>>(emptyList()) }
    var mentions by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var syncToDynamic by remember { mutableStateOf(false) }
    var loadedKey by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var emotePanelOpen by remember { mutableStateOf(false) }
    var emotePackages by remember { mutableStateOf<List<CommentEmotePackage>>(emptyList()) }
    var selectedEmotePackage by remember { mutableStateOf(0) }
    var emoteLoading by remember { mutableStateOf(false) }
    var emoteError by remember { mutableStateOf<String?>(null) }

    fun insertEmoteToken(token: String) {
        if (submitting) return
        if (text.length + token.length <= MaxComposerText) text += token
    }

    LaunchedEffect(accountId) {
        emotePackages = emptyList()
        selectedEmotePackage = 0
        emoteError = null
        emotePanelOpen = false
    }

    LaunchedEffect(emotePanelOpen) {
        if (!emotePanelOpen || emotePackages.isNotEmpty() || emoteLoading) return@LaunchedEffect
        emoteLoading = true
        emoteError = null
        when (val result = repo.loadEmotePackages(AccountRole.Main)) {
            is ApiResult.Success -> {
                emotePackages = result.value
                selectedEmotePackage = 0
                if (result.value.isEmpty()) emoteError = "当前账号未获取到自定义表情，可使用基础表情"
            }
            is ApiResult.Failure -> emoteError = result.error.message
        }
        emoteLoading = false
    }
    var checking by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var uncertain by remember { mutableStateOf(false) }
    var canRetryAfterCheck by remember { mutableStateOf(false) }

    fun currentDraft(items: List<DraftAttachment>, uncertainFlag: Boolean): CommentDraft =
        CommentDraft(
            draftKey = draftKey,
            accountId = accountId,
            oid = oid,
            type = type,
            root = root,
            parent = parent,
            replyToName = replyToName,
            text = text,
            attachments = items,
            mentions = mentions,
            syncToDynamic = syncToDynamic,
            uncertain = uncertainFlag,
        )

    LaunchedEffect(loadKey) {
        loadedKey = null
        error = null
        progressText = null
        val draft = runCatching { draftStore.load(accountId, draftKey) }.getOrNull()
        if (draft != null) {
            text = draft.text
            attachments = if (root == 0L) draft.attachments else emptyList()
            mentions = draft.mentions
            syncToDynamic = draft.syncToDynamic
            uncertain = draft.uncertain
            canRetryAfterCheck = false
        } else {
            text = initialText
            attachments = emptyList()
            mentions = emptyMap()
            syncToDynamic = false
            uncertain = false
            canRetryAfterCheck = false
        }
        loadedKey = loadKey
    }

    LaunchedEffect(loadedKey, text, attachments, mentions, syncToDynamic, loadKey) {
        if (loadedKey != loadKey) return@LaunchedEffect
        delay(350L)
        if (text.isBlank() && attachments.isEmpty()) {
            runCatching { draftStore.delete(accountId, draftKey) }
        } else {
            runCatching {
                draftStore.save(currentDraft(attachments, uncertain))
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (root > 0L) {
            error = "楼中楼回复不支持发送图片"
            return@rememberLauncherForActivityResult
        }
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val remaining = (MaxComposerImages - attachments.size).coerceAtLeast(0)
        if (remaining == 0) {
            error = "最多添加 $MaxComposerImages 张图片"
            return@rememberLauncherForActivityResult
        }
        val accepted = uris.take(remaining)
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                accepted.mapIndexedNotNull { index, uri ->
                    runCatching {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            ?: return@runCatching null
                        if (bytes.isEmpty() || bytes.size > MaxComposerImageBytes) return@runCatching null
                        val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                        val ext = when {
                            mime.contains("png", ignoreCase = true) -> "png"
                            mime.contains("webp", ignoreCase = true) -> "webp"
                            else -> "jpg"
                        }
                        val dir = File(app.filesDir, "comment_uploads/${accountId ?: "anonymous"}")
                        if (!dir.exists()) dir.mkdirs()
                        val file = File(dir, "img_${System.nanoTime()}_$index.$ext")
                        file.writeBytes(bytes)
                        DraftAttachment(localPath = file.absolutePath, mimeType = mime)
                    }.getOrNull()
                }
            }
            if (saved.isNotEmpty()) attachments = attachments + saved
            error = when {
                uris.size > remaining -> "最多添加 $MaxComposerImages 张图片，已忽略超出数量的图片"
                saved.size < accepted.size -> "${accepted.size - saved.size} 张图片读取失败或超过 8 MiB 限制"
                else -> null
            }
        }
    }

    fun removeAttachment(index: Int) {
        if (submitting) return
        val list = attachments.toMutableList()
        if (index !in list.indices) return
        val removed = list.removeAt(index)
        attachments = list
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { File(removed.localPath).delete() } }
        }
    }

    fun clearDraft() {
        if (submitting) return
        val old = attachments
        text = ""
        attachments = emptyList()
        error = null
        uncertain = false
        canRetryAfterCheck = false
        scope.launch {
            runCatching { draftStore.delete(accountId, draftKey) }
            withContext(Dispatchers.IO) {
                old.forEach { runCatching { File(it.localPath).delete() } }
            }
        }
    }

    fun submit() {
        if (submitting || checking) return
        if (uncertain) {
            error = "提交结果尚未确认，请先核查评论状态后再决定是否重新发送"
            return
        }
        val content = text.trim()
        if (content.isEmpty() && (root > 0L || attachments.isEmpty())) {
            error = if (root > 0L) "请输入回复内容" else "请输入评论内容或添加图片"
            return
        }
        if (content.length > MaxComposerText) {
            error = "评论内容不能超过 $MaxComposerText 个字符"
            return
        }
        submitting = true
        error = null
        progressText = null
        scope.launch {
            try {
                val uploadedList: MutableList<DraftAttachment> =
                    if (root == 0L) attachments.toMutableList() else mutableListOf()
                val failedIndexes = mutableListOf<Int>()
                var failureReason: String? = null
                for (index in uploadedList.indices) {
                    val attachment = uploadedList[index]
                    if (attachment.uploaded != null) continue
                    progressText = "正在上传第 ${index + 1}/${uploadedList.size} 张图片…"
                    val file = File(attachment.localPath)
                    if (!file.exists()) {
                        failedIndexes += index
                        failureReason = "第 ${index + 1} 张图片已不存在"
                        continue
                    }
                    val bytes = withContext(Dispatchers.IO) { runCatching { file.readBytes() }.getOrNull() }
                    if (bytes == null || bytes.isEmpty()) {
                        failedIndexes += index
                        failureReason = "第 ${index + 1} 张图片读取失败"
                        continue
                    }
                    when (val uploaded = repo.uploadImage(bytes, file.name, attachment.mimeType)) {
                        is ApiResult.Failure -> {
                            failedIndexes += index
                            failureReason = "第 ${index + 1} 张图片上传失败：${uploaded.error.message}"
                            continue
                        }
                        is ApiResult.Success -> {
                            uploadedList[index] = attachment.copy(uploaded = uploaded.value)
                            attachments = uploadedList.toList()
                            runCatching { draftStore.save(currentDraft(uploadedList.toList(), false)) }
                        }
                    }
                }
                if (failedIndexes.isNotEmpty()) {
                    attachments = uploadedList.toList()
                    val labels = failedIndexes.joinToString("、") { (it + 1).toString() }
                    error = buildString {
                        append(failureReason ?: "第 $labels 张图片上传失败")
                        if (failedIndexes.size > 1) append("（失败：$labels）")
                        append("；已保留成功上传的附件，可重试仅补传失败图片")
                    }
                    runCatching { draftStore.save(currentDraft(uploadedList.toList(), false)) }
                    return@launch
                }
                progressText = "正在发送评论…"
                val pictures = uploadedList.mapNotNull { it.uploaded }
                val localFiles = uploadedList.map { it.localPath }
                val outcome = try {
                    repo.addComment(
                        oid = oid,
                        type = type,
                        message = content,
                        root = root,
                        parent = parent,
                        pictures = pictures,
                        atNameToMid = mentions.filterKeys { content.contains("@$it") },
                        syncToDynamic = syncToDynamic && root == 0L,
                        bvid = bvid,
                        videoTitle = videoTitle,
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    WriteOutcome.Uncertain(
                        DomainError.ProtocolFailure(
                            message = failure.message ?: "发送评论异常",
                            diagnosticId = "comment-send-exception",
                        ),
                        "comment-send-exception",
                    )
                }
                when (outcome) {
                    is WriteOutcome.Confirmed -> {
                        runCatching { draftStore.delete(accountId, draftKey) }
                        withContext(Dispatchers.IO) {
                            localFiles.forEach { runCatching { File(it).delete() } }
                        }
                        text = ""
                        attachments = emptyList()
                        uncertain = false
                        canRetryAfterCheck = false
                        onPosted(outcome.value)
                    }
                    is WriteOutcome.Rejected -> {
                        error = "发送被拒绝：${outcome.error.message}"
                        runCatching { draftStore.save(currentDraft(uploadedList.toList(), false)) }
                    }
                    is WriteOutcome.Uncertain -> {
                        uncertain = true
                        canRetryAfterCheck = false
                        attachments = uploadedList.toList()
                        error = "提交结果不确定：${outcome.error.message}。请先核查评论状态，确认未发布后再决定是否重发。"
                        runCatching { draftStore.save(currentDraft(uploadedList.toList(), true)) }
                    }
                }
            } finally {
                submitting = false
                progressText = null
            }
        }
    }

    fun checkStatus() {
        if (checking || submitting) return
        checking = true
        error = null
        progressText = "正在核查评论状态…"
        scope.launch {
            val result = try {
                repo.checkPublishedComment(
                    oid = oid,
                    type = type,
                    root = root,
                    parent = parent,
                    message = text,
                    bvid = bvid,
                    videoTitle = videoTitle,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                ApiResult.Failure(
                    error = DomainError.ProtocolFailure(failure.message ?: "核查失败", "comment-check-error"),
                    layer = FailureLayer.Protocol,
                    diagnostic = "comment-check-error",
                )
            } finally {
                checking = false
                progressText = null
            }
            when (result) {
                is ApiResult.Success -> {
                    runCatching { draftStore.delete(accountId, draftKey) }
                    val localFiles = attachments.map { it.localPath }
                    withContext(Dispatchers.IO) {
                        localFiles.forEach { runCatching { File(it).delete() } }
                    }
                    uncertain = false
                    canRetryAfterCheck = false
                    text = ""
                    attachments = emptyList()
                    onPosted(result.value)
                }
                is ApiResult.Failure -> {
                    if (result.diagnostic == "comment-publish-unconfirmed") {
                        uncertain = false
                        canRetryAfterCheck = true
                        error = "未找到该评论，可确认内容无误后点击“重新发送”。"
                        runCatching { draftStore.save(currentDraft(attachments, false)) }
                    } else {
                        error = "核查失败：${result.error.message}，请稍后重试"
                    }
                }
            }
        }
    }

    val sheetShape = remember { SmoothCornerShape(24.dp, top = true, bottom = false) }
    val canSend = !submitting && !checking && !uncertain &&
        (text.isNotBlank() || (root == 0L && attachments.isNotEmpty()))
    Column(
        modifier = modifier
            .fillMaxWidth()
            .translucentGlass(
                shape = sheetShape,
                alpha = 0.96f,
                blur = 22.dp,
                borderWidth = 0.5.dp,
                elevation = 12.dp,
            )
            .padding(top = 8.dp, bottom = 10.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 520.dp),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(Corners.full)
                        .background(colors.text.copy(alpha = 0.18f)),
                )
            }
            if (root > 0L && !replyToName.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .height(28.dp)
                        .hyperOsControlSurface(shape = Corners.full)
                        .padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = BiliIcons.Reply,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = replyToName,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (onCancel != null) {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .clickable(enabled = !submitting, role = Role.Button, onClick = onCancel),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = BiliIcons.Close,
                                contentDescription = "取消回复",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { if (it.length <= MaxComposerText) text = it },
                    enabled = !submitting,
                    textStyle = TextStyles.body.copy(color = colors.text),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp, max = 148.dp)
                        .padding(vertical = 4.dp),
                    decorationBox = { inner ->
                        Box(modifier = Modifier.fillMaxWidth()) {
                            if (text.isEmpty()) {
                                Text(
                                    text = if (root > 0L) "写下你的回复…" else "发一条友善的评论…",
                                    style = TextStyles.body,
                                    color = colors.textSecondary,
                                )
                            }
                            inner()
                        }
                    },
                )
                if (attachments.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        attachments.forEachIndexed { index, attachment ->
                            ComposerAttachment(
                                attachment = attachment,
                                index = index,
                                enabled = !submitting,
                                onRemove = { removeAttachment(index) },
                            )
                        }
                    }
                }
                if ((ownerMid != null && ownerMid > 0L && !ownerName.isNullOrBlank()) ||
                    !replyToName.isNullOrBlank() ||
                    root == 0L ||
                    text.isNotBlank() ||
                    attachments.isNotEmpty()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (root == 0L) {
                            ComposerToggleCapsule(
                                text = "同步到动态",
                                selected = syncToDynamic,
                                onClick = { syncToDynamic = !syncToDynamic },
                            )
                        }
                        if (ownerMid != null && ownerMid > 0L && !ownerName.isNullOrBlank()) {
                            val name = ownerName.trim()
                            ComposerToggleCapsule(
                                text = "@$name",
                                selected = mentions.containsKey(name),
                                onClick = {
                                    if (name.isNotEmpty()) {
                                        if (!text.contains("@$name")) {
                                            val addition = "@$name "
                                            if (text.length + addition.length <= MaxComposerText) text += addition
                                        }
                                        mentions = mentions + (name to ownerMid)
                                    }
                                },
                            )
                        }
                        if (!replyToName.isNullOrBlank()) {
                            val name = replyToName.trim()
                            ComposerToggleCapsule(
                                text = "@$name",
                                selected = mentions.containsKey(name),
                                onClick = {
                                    if (name.isNotEmpty()) {
                                        if (!text.contains("@$name")) {
                                            val addition = "@$name "
                                            if (text.length + addition.length <= MaxComposerText) text += addition
                                        }
                                        parentMid?.takeIf { it > 0L }?.let { mentions = mentions + (name to it) }
                                    }
                                },
                            )
                        }
                        if (text.isNotBlank() || attachments.isNotEmpty()) {
                            ComposerToggleCapsule(
                                text = "清空草稿",
                                selected = false,
                                onClick = ::clearDraft,
                            )
                        }
                    }
                }
                if (progressText != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .hyperOsControlSurface(shape = Corners.md)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = colors.accent)
                        Text(
                            text = progressText.orEmpty(),
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                    }
                }
                if (error != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .hyperOsControlSurface(shape = Corners.md, destructive = true)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = error.orEmpty(),
                            style = TextStyles.caption,
                            color = colors.warning,
                        )
                    }
                }
                if (uncertain) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .hyperOsControlSurface(shape = Corners.md, destructive = true)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "发送结果不确定，不会自动重发。",
                            style = TextStyles.caption,
                            color = colors.warning,
                            modifier = Modifier.weight(1f),
                        )
                        GlassButton(
                            text = if (checking) "核查中…" else "核查评论状态",
                            prominent = false,
                            enabled = !checking && !submitting,
                            onClick = ::checkStatus,
                        )
                    }
                }
                if (emotePanelOpen) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ComposerEmojiCodes.forEach { emoji ->
                            if (!submitting) {
                                GlassChip(
                                    text = emoji,
                                    selected = false,
                                    onClick = { insertEmoteToken(emoji) },
                                )
                            }
                        }
                    }
                    when {
                        emoteLoading -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("正在加载表情包…", style = TextStyles.footnote, color = colors.textSecondary)
                            }
                        }
                        emotePackages.isEmpty() -> {
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = emoteError ?: "暂无自定义表情",
                                    style = TextStyles.footnote,
                                    color = colors.textSecondary,
                                )
                                GlassChip(text = "重试", selected = false, onClick = {
                                    emoteError = null
                                    emotePackages = emptyList()
                                    emoteLoading = true
                                    scope.launch {
                                        when (val result = repo.loadEmotePackages(AccountRole.Main)) {
                                            is ApiResult.Success -> emotePackages = result.value
                                            is ApiResult.Failure -> emoteError = result.error.message
                                        }
                                        emoteLoading = false
                                    }
                                })
                            }
                        }
                        else -> {
                            val packageIndex = selectedEmotePackage.coerceIn(0, emotePackages.lastIndex)
                            val activePackage = emotePackages[packageIndex]
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                emotePackages.forEachIndexed { index, pkg ->
                                    if (!pkg.iconUrl.isNullOrBlank()) {
                                        AsyncImage(
                                            model = pkg.iconUrl,
                                            contentDescription = "表情包 ${index + 1}",
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(Corners.sm)
                                                .background(if (index == packageIndex) colors.searchField else colors.background)
                                                .clickable { selectedEmotePackage = index }
                                                .padding(4.dp),
                                        )
                                    } else {
                                        GlassChip(
                                            text = "表情${index + 1}",
                                            selected = index == packageIndex,
                                            onClick = { selectedEmotePackage = index },
                                        )
                                    }
                                }
                            }
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(44.dp),
                                modifier = Modifier.fillMaxWidth().heightIn(max = 156.dp),
                                contentPadding = PaddingValues(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(activePackage.emotes) { emote ->
                                    if (activePackage.isTextEmote || emote.url.isNullOrBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(Corners.sm)
                                                .background(colors.searchField)
                                                .clickable { insertEmoteToken(emote.text) },
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = emote.text,
                                                style = TextStyles.footnote,
                                                color = colors.text,
                                                maxLines = 1,
                                            )
                                        }
                                    } else {
                                        AsyncImage(
                                            model = emote.url,
                                            contentDescription = emote.alias ?: emote.text,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(Corners.sm)
                                                .clickable { insertEmoteToken(emote.text) }
                                                .padding(2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ComposerToolChip(
                    label = if (emotePanelOpen) "收起表情" else "表情",
                    selected = emotePanelOpen,
                    enabled = !submitting,
                    onClick = { emotePanelOpen = !emotePanelOpen },
                )
                if (root == 0L) {
                    Spacer(modifier = Modifier.width(6.dp))
                    ComposerToolChip(
                        label = if (attachments.isEmpty()) "图片" else "图片 ${attachments.size}",
                        selected = attachments.isNotEmpty(),
                        enabled = !submitting && attachments.size < MaxComposerImages,
                        onClick = { picker.launch("image/*") },
                    )
                }
                if (onCancel != null) {
                    Spacer(modifier = Modifier.width(6.dp))
                    TextButton(
                        onClick = onCancel,
                        enabled = !submitting,
                    ) {
                        Text(
                            text = "取消",
                            style = TextStyles.caption,
                            color = colors.textSecondary,
                        )
                    }
                }
                Spacer(modifier = Modifier.weight(1f))
                Text(
                    text = if (canRetryAfterCheck) "可重新发送" else "${text.length}/$MaxComposerText",
                    fontSize = 11.5.sp,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(end = 10.dp),
                )
                val sendInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .pressScale(sendInteraction)
                        .clip(CircleShape)
                        .background(
                            if (canSend) colors.text else colors.text.copy(alpha = 0.22f),
                            CircleShape,
                        )
                        .clickable(
                            enabled = canSend,
                            interactionSource = sendInteraction,
                            indication = PressFeedback.overlay(CircleShape),
                            role = Role.Button,
                            onClick = ::submit,
                        )
                        .semantics {
                            contentDescription = if (canRetryAfterCheck) "重新发送" else "发送"
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (submitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.sheet,
                        )
                    } else {
                        Icon(
                            imageVector = BiliIcons.ArrowUp,
                            contentDescription = null,
                            tint = colors.sheet,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ComposerToggleCapsule(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier = Modifier
            .height(26.dp)
            .pressScale(interaction)
            .hyperOsControlSurface(shape = Corners.full, selected = selected)
            .clickable(
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (selected) {
            Icon(
                imageVector = BiliIcons.Check,
                contentDescription = null,
                tint = colors.onInvertChip,
                modifier = Modifier.size(12.dp),
            )
        }
        Text(
            text = text,
            fontSize = 12.sp,
            color = if (selected) colors.onInvertChip else colors.textSecondary,
            maxLines = 1,
        )
    }
}

@Composable
private fun ComposerToolChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = ExtendedTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .heightIn(min = 34.dp)
            .pressScale(interaction)
            .hyperOsControlSurface(shape = Corners.full, selected = selected)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = PressFeedback.overlay(Corners.full),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = TextStyles.footnote.copy(fontWeight = FontWeight.Medium),
            color = when {
                !enabled -> colors.textDisabled
                selected -> colors.onInvertChip
                else -> colors.textSecondary
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun ComposerAttachment(
    attachment: DraftAttachment,
    index: Int,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    val context = LocalContext.current
    val colors = ExtendedTheme.colors
    val imageLoader = remember(context) { AppImageLoader.get(context) }
    Box(
        modifier = Modifier
            .size(80.dp)
            .clip(Corners.sm)
            .background(colors.inset),
    ) {
        val file = File(attachment.localPath)
        if (file.exists()) {
            AsyncImage(
                model = file,
                imageLoader = imageLoader,
                contentDescription = "评论图片 ${index + 1}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("已丢失", style = TextStyles.footnote, color = colors.warning)
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(32.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = BiliIcons.Close,
                    contentDescription = "移除图片",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

private const val MaxComposerText = 1_000
private const val MaxComposerImages = 9
private const val MaxComposerImageBytes = 8 * 1024 * 1024
private val ComposerEmojiCodes = listOf("[微笑]", "[大笑]", "[笑]", "[支持]", "[喜欢]", "[打call]", "😂", "👍", "🎉")
