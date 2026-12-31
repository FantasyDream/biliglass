package dev.biliglass.feature.dynamics

import androidx.compose.ui.text.style.TextOverflow
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.dynamics.DynamicComposeRequest
import dev.biliglass.data.dynamics.DraftImage
import dev.biliglass.data.dynamics.DynDraftStore
import dev.biliglass.data.dynamics.DynamicDraft
import dev.biliglass.data.dynamics.DynamicItem
import dev.biliglass.data.dynamics.DynamicMentionGroup
import dev.biliglass.data.dynamics.DynamicMentionUser
import dev.biliglass.data.dynamics.DynamicReplyOption
import dev.biliglass.data.dynamics.DynamicReserveInfo
import dev.biliglass.data.dynamics.DynamicTopic
import dev.biliglass.data.dynamics.DynamicVoteCreateRequest
import dev.biliglass.data.dynamics.DynamicsRepository
import dev.biliglass.data.dynamics.TopicInfo
import dev.biliglass.data.dynamics.TopicRepository
import dev.biliglass.data.dynamics.UploadedDynamicImage
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassDialog
import dev.biliglass.designsystem.components.GlassSettingsGroup
import dev.biliglass.designsystem.components.GlassSettingsRow
import dev.biliglass.designsystem.components.GlassSwitch
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.community.CommunityAvatar
import dev.biliglass.feature.community.RemoteImage
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

@Composable
fun DynamicComposePage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    onPublished: (String?) -> Unit = {},
    editItem: DynamicItem? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { DynamicsRepository(app.apiClient, app.httpClients) }
    val topicRepo = remember { TopicRepository(app.apiClient, app.httpClients) }
    val draftStore = remember { DynDraftStore(File(context.filesDir, "dynamics/drafts.json")) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    val accountId = sessions[AccountRole.Main]?.accountId ?: 0L
    val draftKey = if (editItem != null) "dyn:$accountId:edit:${editItem.id}" else "dyn:$accountId:create"

    var text by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var images by remember { mutableStateOf<List<UploadedDynamicImage>>(emptyList()) }
    var uploading by remember { mutableStateOf(false) }
    var topics by remember { mutableStateOf<List<TopicInfo>>(emptyList()) }
    var selectedTopic by remember { mutableStateOf<DynamicTopic?>(null) }
    var topicQuery by remember { mutableStateOf("") }
    var topicSearchResults by remember { mutableStateOf<List<TopicInfo>?>(null) }
    var topicSearching by remember { mutableStateOf(false) }
    var showMentionPicker by remember { mutableStateOf(false) }
    var privatePub by remember { mutableStateOf(false) }
    var replyOption by remember { mutableStateOf(DynamicReplyOption.Allow) }
    var timerEnabled by remember { mutableStateOf(false) }
    var timerMinutes by remember { mutableStateOf("60") }
    var voteEnabled by remember { mutableStateOf(false) }
    var voteTitle by remember { mutableStateOf("") }
    var voteDescription by remember { mutableStateOf("") }
    var voteOptionsText by remember { mutableStateOf("") }
    var voteImageUrlsText by remember { mutableStateOf("") }
    var voteHours by remember { mutableStateOf("168") }
    var voteMultiSelect by remember { mutableStateOf(false) }
    var voteChoiceCount by remember { mutableStateOf(1) }
    var voteAnonymous by remember { mutableStateOf(false) }
    var createdVoteId by remember { mutableStateOf<Long?>(null) }
    var createdVoteTitle by remember { mutableStateOf("") }
    var voteCreating by remember { mutableStateOf(false) }
    var reserveEnabled by remember { mutableStateOf(false) }
    var reserveTitle by remember { mutableStateOf("") }
    var reserveMinutes by remember { mutableStateOf("60") }
    var createdReserveId by remember { mutableStateOf<Long?>(null) }
    var reserveCreating by remember { mutableStateOf(false) }
    var publishing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var draftLoaded by remember { mutableStateOf(false) }
    var draftSavedAt by remember { mutableStateOf<Long?>(null) }

    fun showStatus(message: String, error: Boolean = false) {
        statusMessage = message
        statusError = error
    }

    LaunchedEffect(accountId, draftKey, editItem?.id) {
        draftLoaded = false
        val draft = if (accountId > 0L) draftStore.load(draftKey) else null
        if (draft != null) {
            text = draft.text
            title = draft.title
            images = draft.images.map { it.toUploaded() }
            selectedTopic = draft.topicId?.let { id -> DynamicTopic(id, draft.topicName) }
                ?: draft.topicName.takeIf { it.isNotBlank() }?.let { DynamicTopic(null, it) }
            privatePub = draft.privatePub
            replyOption = DynamicDraft.replyOptionOf(draft.replyOption)
            if (draft.publishTimeSeconds != null) {
                timerEnabled = true
                val remainMinutes = ((draft.publishTimeSeconds - System.currentTimeMillis() / 1000L) / 60L).coerceAtLeast(10L)
                timerMinutes = remainMinutes.coerceAtMost(99999L).toString()
            }
            voteEnabled = draft.voteEnabled
            voteTitle = draft.voteTitle
            voteDescription = draft.voteDescription
            voteOptionsText = draft.voteOptions.joinToString("\n")
            voteImageUrlsText = draft.voteImageUrls.joinToString("\n")
            voteHours = (draft.voteDurationSeconds / 3600).coerceAtLeast(1).toString()
            voteMultiSelect = draft.voteMultiSelect
            voteChoiceCount = if (draft.voteMultiSelect && draft.voteChoiceCount <= 1) 2 else draft.voteChoiceCount.coerceAtLeast(1)
            voteAnonymous = draft.voteAnonymous
            createdVoteId = draft.voteId
            createdVoteTitle = draft.voteTitle
            reserveEnabled = draft.reserveEnabled
            reserveTitle = draft.reserveTitle
            reserveMinutes = draft.reserveMinutes
            createdReserveId = draft.reserveId
            draftSavedAt = draft.updatedAt.takeIf { it > 0L }
        } else if (editItem != null) {
            text = editItem.content
            title = editItem.title.orEmpty()
            images = editItem.images.map { UploadedDynamicImage(it) }
            selectedTopic = editItem.topic
            editItem.vote?.let { vote ->
                voteEnabled = true
                voteTitle = vote.title
                voteDescription = vote.description
                voteOptionsText = vote.options.joinToString("\n") { it.text }
                voteImageUrlsText = vote.options.joinToString("\n") { it.imageUrl.orEmpty() }
                voteMultiSelect = vote.multiSelect
                voteChoiceCount = vote.choiceCount.coerceAtLeast(1)
                voteAnonymous = vote.anonymous
                voteHours = vote.endTime?.let { end ->
                    ((end - System.currentTimeMillis() / 1000L) / 3600L).coerceIn(1L, 720L).toString()
                } ?: "168"
                createdVoteId = vote.voteId
                createdVoteTitle = vote.title
            }
            editItem.reserve?.let { reserve ->
                reserveEnabled = true
                reserveTitle = reserve.title
                createdReserveId = reserve.reserveId
                reserve.liveStartTime?.let { start ->
                    val minutes = ((start - System.currentTimeMillis() / 1000L) / 60L).coerceAtLeast(1L)
                    reserveMinutes = minutes.coerceAtMost(99999L).toString()
                }
            }
        }
        draftLoaded = true
    }

    LaunchedEffect(
        draftLoaded, accountId, draftKey,
        text, title, images, selectedTopic, privatePub, replyOption,
        timerEnabled, timerMinutes, voteEnabled, voteTitle, voteDescription, voteOptionsText,
        voteImageUrlsText,
        voteHours, voteMultiSelect, voteAnonymous, createdVoteId,
        voteChoiceCount,
        reserveEnabled, reserveTitle, reserveMinutes, createdReserveId,
    ) {
        if (!draftLoaded || accountId <= 0L) return@LaunchedEffect
        delay(450)
        val draft = DynamicDraft(
            text = text,
            title = title,
            images = images.map { DraftImage.from(it) },
            topicId = selectedTopic?.id,
            topicName = selectedTopic?.name.orEmpty(),
            privatePub = privatePub,
            replyOption = replyOption.name,
            publishTimeSeconds = if (timerEnabled) {
                System.currentTimeMillis() / 1000L + (timerMinutes.toLongOrNull() ?: 10L) * 60L
            } else {
                null
            },
            voteEnabled = voteEnabled,
            voteTitle = voteTitle,
            voteDescription = voteDescription,
            voteOptions = voteOptionsText.split('\n').map { it.trim() }.filter { it.isNotEmpty() },
            voteImageUrls = if (voteImageUrlsText.isBlank()) {
                emptyList()
            } else {
                voteImageUrlsText.split('\n').map { it.trim() }
            },
            voteDurationSeconds = ((voteHours.toLongOrNull() ?: 168L).coerceIn(1L, 720L) * 3600L).toInt(),
            voteMultiSelect = voteMultiSelect,
            voteChoiceCount = voteChoiceCount,
            voteAnonymous = voteAnonymous,
            voteId = createdVoteId,
            reserveEnabled = reserveEnabled,
            reserveTitle = reserveTitle,
            reserveMinutes = reserveMinutes,
            reserveId = createdReserveId,
            originalDynamicId = editItem?.id,
            updatedAt = System.currentTimeMillis(),
        )
        runCatching { draftStore.save(draftKey, draft) }
            .onSuccess { draftSavedAt = draft.updatedAt }
    }

    LaunchedEffect(loggedIn) {
        if (loggedIn && topics.isEmpty()) {
            val result = topicRepo.loadRecommended(12)
            if (result is dev.biliglass.data.network.ApiResult.Success) topics = result.value
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val remaining = (9 - images.size).coerceAtLeast(0)
        if (remaining <= 0) {
            showStatus("最多添加 9 张图片", error = true)
            return@rememberLauncherForActivityResult
        }
        uploading = true
        showStatus("正在上传图片…")
        scope.launch {
            var failed = false
            for ((index, uri) in uris.take(remaining).withIndex()) {
                val bytes = runCatching {
                    withContext(Dispatchers.IO) { readImageBytes(context, uri, 10L * 1024L * 1024L) }
                }.getOrNull()
                if (bytes == null) {
                    showStatus("第 ${index + 1} 张图片读取失败或超过 10 MiB", error = true)
                    failed = true
                    break
                }
                val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
                val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "image_${index + 1}.jpg"
                when (val outcome = repo.uploadImage(bytes, name, mime)) {
                    is WriteOutcome.Confirmed -> {
                        images = images + outcome.value
                        showStatus("图片上传成功（${images.size}/9）")
                    }
                    is WriteOutcome.Rejected -> {
                        showStatus("图片上传被拒绝：${outcome.error.message}", error = true)
                        failed = true
                        break
                    }
                    is WriteOutcome.Uncertain -> {
                        showStatus("图片上传状态未确认，请检查网络后重试，勿重复上传", error = true)
                        failed = true
                        break
                    }
                }
            }
            uploading = false
            if (!failed && images.isNotEmpty()) showStatus("已添加 ${images.size} 张图片")
        }
    }

    val canSubmit = loggedIn && !publishing && !uploading && (text.isNotBlank() || images.isNotEmpty() || createdVoteId != null)
    fun submitCompose() {
        if (publishing || !canSubmit) return
        var publishTime: Long? = null
        if (timerEnabled) {
            val minutes = timerMinutes.toLongOrNull() ?: 0L
            if (minutes < 10L) {
                showStatus("定时发布至少需要 10 分钟", error = true)
                return
            }
            publishTime = System.currentTimeMillis() / 1000L + minutes * 60L
        }
        val request = DynamicComposeRequest(
            text = text.trim(),
            images = images,
            topic = selectedTopic,
            publishTimeSeconds = publishTime,
            privatePub = privatePub,
            replyOption = replyOption,
            repostDynamicId = editItem?.forward?.id,
            voteId = if (voteEnabled) createdVoteId else null,
            voteTitle = if (voteEnabled) createdVoteTitle else null,
            title = title.trim().takeIf { it.isNotBlank() },
            reserve = if (reserveEnabled && createdReserveId != null) {
                DynamicReserveInfo(
                    reserveId = createdReserveId,
                    title = reserveTitle.ifBlank { "预约" },
                )
            } else {
                null
            },
        )
        publishing = true
        showStatus(if (editItem != null) "正在保存修改…" else "正在发布…")
        scope.launch {
            val editTarget = editItem
            if (editTarget != null) {
                when (
                    val outcome = repo.edit(
                        editTarget.id,
                        request,
                        existingVoteId = if (voteEnabled) editTarget.vote?.voteId else null,
                    )
                ) {
                    is WriteOutcome.Confirmed -> {
                        runCatching { draftStore.delete(draftKey) }
                        showStatus("修改已保存")
                        publishing = false
                        onPublished(editTarget.id)
                    }
                    is WriteOutcome.Rejected -> {
                        showStatus("保存被拒绝：${outcome.error.message}；内容草稿已保留", error = true)
                        publishing = false
                    }
                    is WriteOutcome.Uncertain -> {
                        showStatus("保存状态未确认，请先刷新详情确认，切勿重复提交；草稿已保留", error = true)
                        publishing = false
                    }
                }
            } else {
                when (val outcome = repo.publish(request)) {
                    is WriteOutcome.Confirmed -> {
                        runCatching { draftStore.delete(draftKey) }
                        showStatus("发布成功")
                        publishing = false
                        onPublished(outcome.value.dynamicId)
                    }
                    is WriteOutcome.Rejected -> {
                        showStatus("发布被拒绝：${outcome.error.message}；内容草稿已保留", error = true)
                        publishing = false
                    }
                    is WriteOutcome.Uncertain -> {
                        showStatus("发布状态未确认，请先到动态列表确认，切勿重复点击发布；草稿已保留", error = true)
                        publishing = false
                    }
                }
            }
        }
    }

    val colors = ExtendedTheme.colors
    val timerInvalid = timerEnabled && (timerMinutes.toLongOrNull() ?: 0L) < 10L
    val publishSummary = buildString {
        append(if (privatePub) "仅自己可见" else "公开")
        append(" · ")
        append(
            when {
                timerInvalid -> "定时至少 10 分钟"
                timerEnabled -> "${timerMinutes} 分钟后发布"
                editItem != null -> "保存修改"
                else -> "立即发布"
            },
        )
        append(" · ")
        append(
            when (replyOption) {
                DynamicReplyOption.Allow -> "允许评论"
                DynamicReplyOption.Close -> "关闭评论"
                DynamicReplyOption.Choose -> "筛选评论"
            },
        )
    }
    val publishSummaryColor = when {
        timerInvalid -> colors.warning
        privatePub || timerEnabled || replyOption != DynamicReplyOption.Allow -> colors.accent
        else -> colors.textSecondary
    }
    GlassPageScaffold(
        title = if (editItem != null) "编辑动态" else "发布动态",
        modifier = modifier,
        onBack = onBack,
        actions = {
            if (loggedIn) {
                GlassButton(
                    text = if (publishing) {
                        if (editItem != null) "保存中…" else "发布中…"
                    } else {
                        if (editItem != null) "保存" else "发布"
                    },
                    enabled = canSubmit,
                    prominent = true,
                    onClick = ::submitCompose,
                )
            }
        },
        bottomBar = {
            if (loggedIn) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = publishSummary,
                        style = TextStyles.caption,
                        color = publishSummaryColor,
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            statusMessage?.let { StatusBanner(it, isError = statusError) }
            if (editItem != null) {
                Text("编辑原动态：${editItem.id}", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
            }
            draftSavedAt?.let {
                Text("草稿已自动保存，失败或退出后再次进入可恢复", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
            }
            if (!loggedIn) {
                EmptyStateCard(
                    title = "请先登录后再发布动态",
                    message = "发布接口需要主账号登录与 CSRF 凭据；匿名状态下不会提交请求。",
                    actionText = "去登录",
                    onAction = { navigator.navigate(Login) },
                )
            } else {
            GlassSettingsGroup(title = "正文") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    GlassInputField(
                        value = title,
                        onValueChange = { title = it.take(80) },
                        placeholder = "可选标题（最多 80 字）",
                        containerColor = colors.background,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    GlassInputField(
                        value = text,
                        onValueChange = { text = it.take(2000) },
                        placeholder = "分享此刻的想法…",
                        singleLine = false,
                        containerColor = colors.background,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        GlassChip(
                            text = "@ 好友",
                            selected = false,
                            onClick = { showMentionPicker = true },
                        )
                        Text(
                            text = "${text.length}/2000",
                            style = TextStyles.footnote,
                            color = ExtendedTheme.colors.textSecondary,
                        )
                    }
                }
            }
            GlassSettingsGroup(title = "图片（最多 9 张）") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        images.forEachIndexed { index, image ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                RemoteImage(
                                    url = image.imageUrl,
                                    modifier = Modifier.width(88.dp).height(88.dp).padding(2.dp),
                                    contentScale = ContentScale.Crop,
                                )
                                GlassChip(
                                    text = "移除",
                                    onClick = { images = images.filterIndexed { i, _ -> i != index } },
                                )
                            }
                        }
                    }
                    GlassButton(
                        text = if (uploading) "上传中…" else "添加图片",
                        prominent = false,
                        enabled = !uploading && images.size < 9,
                        onClick = { imagePicker.launch("image/*") },
                    )
                }
            }
            GlassSettingsGroup(title = "话题") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassInputField(
                            value = topicQuery,
                            onValueChange = { next ->
                                topicQuery = next.take(40)
                                if (next.isBlank()) topicSearchResults = null
                            },
                            placeholder = "搜索话题关键词",
                            containerColor = colors.background,
                            modifier = Modifier.weight(1f),
                        )
                        GlassButton(
                            text = if (topicSearching) "搜索中…" else "搜索",
                            enabled = !topicSearching && topicQuery.isNotBlank(),
                            prominent = false,
                            onClick = {
                                val q = topicQuery.trim()
                                if (q.isEmpty()) return@GlassButton
                                topicSearching = true
                                scope.launch {
                                    when (val res = topicRepo.searchPublishTopics(q)) {
                                        is ApiResult.Success -> topicSearchResults = res.value
                                        is ApiResult.Failure -> showStatus("话题搜索失败：${res.error.message}", error = true)
                                    }
                                    topicSearching = false
                                }
                            },
                        )
                    }
                    val displayedTopics = topicSearchResults ?: topics
                    if (displayedTopics.isEmpty()) {
                        Text(
                            text = if (topicSearchResults != null) "未找到匹配话题，可换个关键词重试。" else "暂无推荐话题，可不选择话题直接发布。",
                            style = TextStyles.caption,
                            color = ExtendedTheme.colors.textSecondary,
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            displayedTopics.forEach { topic ->
                                val selected = selectedTopic?.id != null && topic.id == selectedTopic?.id
                                GlassChip(
                                    text = if (topic.name.startsWith("#")) topic.name else "#${topic.name}",
                                    selected = selected,
                                    onClick = {
                                        selectedTopic = if (selected) null else DynamicTopic(topic.id, topic.name)
                                    },
                                )
                            }
                        }
                    }
                    selectedTopic?.let { topic ->
                        Text("已选话题：${topic.name}", style = TextStyles.caption, color = ExtendedTheme.colors.accent)
                    }
                }
            }
            GlassSettingsGroup(title = "发布选项") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    GlassSettingsRow(
                        title = "仅自己可见",
                        subtitle = "设置动态为私密发布",
                        showDivider = true,
                        trailing = {
                            GlassSwitch(checked = privatePub, onCheckedChange = { privatePub = it })
                        },
                    )
                    GlassSettingsRow(
                        title = "定时发布",
                        subtitle = "延迟指定分钟数后发布（至少 10 分钟）",
                        showDivider = true,
                        trailing = {
                            GlassSwitch(checked = timerEnabled, onCheckedChange = { timerEnabled = it })
                        },
                    )
                    if (timerEnabled) {
                        GlassInputField(
                            value = timerMinutes,
                            onValueChange = { timerMinutes = it.filter(Char::isDigit).take(5) },
                            label = "延迟分钟",
                            placeholder = "至少 10 分钟，例如 60",
                            containerColor = colors.background,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth(),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DynamicReplyOption.entries.forEach { option ->
                            GlassChip(
                                text = when (option) {
                                    DynamicReplyOption.Allow -> "允许评论"
                                    DynamicReplyOption.Close -> "关闭评论"
                                    DynamicReplyOption.Choose -> "筛选评论"
                                },
                                selected = replyOption == option,
                                onClick = { replyOption = option },
                            )
                        }
                    }
                }
            }
            GlassSettingsGroup(title = "投票（可选）") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("附带投票", style = TextStyles.label, color = ExtendedTheme.colors.text, modifier = Modifier.weight(1f))
                        GlassSwitch(checked = voteEnabled, onCheckedChange = {
                            voteEnabled = it
                            if (!it) {
                                createdVoteId = null
                                createdVoteTitle = ""
                            }
                        })
                    }
                    if (voteEnabled) {
                        GlassInputField(
                            value = voteTitle,
                            onValueChange = { voteTitle = it.take(80) },
                            label = "投票标题",
                            placeholder = "填写投票标题（最多 80 字）",
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassInputField(
                            value = voteDescription,
                            onValueChange = { voteDescription = it.take(400) },
                            label = "投票说明（可选）",
                            placeholder = "补充背景或投票规则",
                            singleLine = false,
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassInputField(
                            value = voteOptionsText,
                            onValueChange = { voteOptionsText = it.take(800) },
                            label = "投票选项",
                            placeholder = "每行一个选项（至少两个）",
                            singleLine = false,
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassInputField(
                            value = voteImageUrlsText,
                            onValueChange = { voteImageUrlsText = it.take(2000) },
                            label = "选项图片 URL（可选）",
                            placeholder = "每行一个；全部留空为文字投票",
                            singleLine = false,
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassInputField(
                            value = voteHours,
                            onValueChange = { voteHours = it.filter(Char::isDigit).take(3) },
                            label = "有效时长（小时）",
                            placeholder = "1–720，默认 168",
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        val voteOptionCount = voteOptionsText.split('\n').count { it.trim().isNotEmpty() }.coerceAtLeast(2)
                        val maxChoices = voteOptionCount.coerceAtMost(20)
                        val effectiveChoiceCount = voteChoiceCount.coerceIn(1, maxChoices)
                        val choiceOptions = (1..minOf(maxChoices, 10)).let { range ->
                            if (effectiveChoiceCount in range) range else (range + effectiveChoiceCount).sorted()
                        }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("单选/多选", style = TextStyles.label, color = ExtendedTheme.colors.text, modifier = Modifier.weight(1f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            choiceOptions.forEach { count ->
                                GlassChip(
                                    text = if (count == 1) "单选" else "最多选${count}项",
                                    selected = effectiveChoiceCount == count,
                                    onClick = {
                                        voteChoiceCount = count
                                        voteMultiSelect = count > 1
                                    },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassButton(
                                text = when {
                                    voteCreating -> "处理中…"
                                    editItem != null && createdVoteId != null -> "更新投票"
                                    createdVoteId != null -> "重新创建投票"
                                    else -> "创建投票"
                                },
                                prominent = createdVoteId == null,
                                enabled = !voteCreating,
                                onClick = {
                                    val options = voteOptionsText.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
                                    val imageLines = if (voteImageUrlsText.isBlank()) {
                                        emptyList()
                                    } else {
                                        voteImageUrlsText.split('\n').map { it.trim() }
                                    }
                                    if (voteTitle.isBlank() || options.size < 2) {
                                        showStatus("投票至少需要标题和两个选项", error = true)
                                    } else if (imageLines.isNotEmpty() && (imageLines.size != options.size || imageLines.any { it.isBlank() })) {
                                        showStatus("图片投票需要为每个选项填写一张图片 URL", error = true)
                                    } else {
                                        val choiceCount = voteChoiceCount.coerceIn(1, options.size.coerceAtMost(20))
                                        voteCreating = true
                                        scope.launch {
                                            val request = DynamicVoteCreateRequest(
                                                title = voteTitle.trim(),
                                                description = voteDescription.trim(),
                                                options = options,
                                                durationSeconds = ((voteHours.toLongOrNull() ?: 168L).coerceIn(1L, 720L) * 3600L).toInt(),
                                                multiSelect = choiceCount > 1,
                                                choiceCount = choiceCount,
                                                anonymous = voteAnonymous,
                                                imageUrls = imageLines,
                                                type = if (imageLines.isNotEmpty()) 1 else 0,
                                            )
                                            val outcome = if (editItem != null && createdVoteId != null) {
                                                repo.updateVote(createdVoteId!!, request)
                                            } else {
                                                repo.createVote(request)
                                            }
                                            when (outcome) {
                                                is WriteOutcome.Confirmed -> {
                                                    createdVoteId = outcome.value
                                                    createdVoteTitle = voteTitle.trim()
                                                    showStatus(if (editItem != null) "投票已更新" else "投票已创建，将在发布动态时附带")
                                                }
                                                is WriteOutcome.Rejected -> showStatus("${if (editItem != null) "更新投票失败" else "创建投票失败"}：${outcome.error.message}", error = true)
                                                is WriteOutcome.Uncertain -> showStatus("投票提交状态未确认，请勿重复提交", error = true)
                                            }
                                            voteCreating = false
                                        }
                                    }
                                },
                            )
                        }
                        createdVoteId?.let { id ->
                            Text(
                                if (editItem != null) "沿用原投票 #$id：$createdVoteTitle" else "已创建投票 #$id：$createdVoteTitle",
                                style = TextStyles.caption,
                                color = ExtendedTheme.colors.accent,
                            )
                        }
                    }
                }
            }
            GlassSettingsGroup(title = "预约卡片（可选）") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("附带预约", style = TextStyles.label, color = ExtendedTheme.colors.text, modifier = Modifier.weight(1f))
                        GlassSwitch(checked = reserveEnabled, onCheckedChange = {
                            reserveEnabled = it
                            if (!it) createdReserveId = null
                        })
                    }
                    if (reserveEnabled) {
                        GlassInputField(
                            value = reserveTitle,
                            onValueChange = { reserveTitle = it.take(80) },
                            label = "预约标题",
                            placeholder = "填写预告标题（最多 80 字）",
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassInputField(
                            value = reserveMinutes,
                            onValueChange = { reserveMinutes = it.filter(Char::isDigit).take(5) },
                            label = "开始时间延迟（分钟）",
                            placeholder = "距离开始多少分钟，例如 60",
                            containerColor = colors.background,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        GlassButton(
                            text = when {
                                reserveCreating -> "处理中…"
                                editItem != null && createdReserveId != null -> "更新预约"
                                createdReserveId != null -> "重新创建预约"
                                else -> "创建预约"
                            },
                            prominent = createdReserveId == null,
                            enabled = !reserveCreating,
                            onClick = {
                                val minutes = reserveMinutes.toLongOrNull() ?: 0L
                                if (reserveTitle.isBlank() || minutes <= 0L) {
                                    showStatus("请填写预约标题与有效的开始时间", error = true)
                                } else {
                                    reserveCreating = true
                                    scope.launch {
                                        val start = System.currentTimeMillis() / 1000L + minutes * 60L
                                        val outcome = if (editItem != null && createdReserveId != null) {
                                            repo.updateReserve(createdReserveId!!, reserveTitle.trim(), start)
                                        } else {
                                            repo.createReserve(reserveTitle.trim(), start)
                                        }
                                        when (outcome) {
                                            is WriteOutcome.Confirmed -> {
                                                createdReserveId = outcome.value
                                                showStatus(if (editItem != null) "预约已更新" else "预约已创建，将在发布动态时附带")
                                            }
                                            is WriteOutcome.Rejected -> showStatus("创建预约失败：${outcome.error.message}", error = true)
                                            is WriteOutcome.Uncertain -> showStatus("预约创建状态未确认，请勿重复创建", error = true)
                                        }
                                        reserveCreating = false
                                    }
                                }
                            },
                        )
                        createdReserveId?.let { id ->
                            Text("已创建预约 #$id", style = TextStyles.caption, color = ExtendedTheme.colors.accent)
                        }
                    }
                }
            }
            }
        }
    }

    if (showMentionPicker) {
        DynamicMentionPickerDialog(
            repo = repo,
            onDismiss = { showMentionPicker = false },
            onPick = { user ->
                val mention = "@${user.name} "
                text = (text + mention).take(2000)
                showMentionPicker = false
            },
        )
    }
}

@Composable
private fun DynamicMentionPickerDialog(
    repo: DynamicsRepository,
    onDismiss: () -> Unit,
    onPick: (DynamicMentionUser) -> Unit,
) {
    val colors = ExtendedTheme.colors
    var keyword by remember { mutableStateOf("") }
    var groups by remember { mutableStateOf<List<DynamicMentionGroup>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(keyword) {
        loading = true
        error = null
        if (keyword.isNotBlank()) delay(250L)
        when (val res = repo.searchMentions(keyword.takeIf { it.isNotBlank() })) {
            is ApiResult.Success -> {
                groups = res.value
                loading = false
            }
            is ApiResult.Failure -> {
                groups = emptyList()
                error = res.error.message
                loading = false
            }
        }
    }

    GlassDialog(
        title = "选择 @ 的用户",
        onDismiss = onDismiss,
        scrollable = false,
    ) {
        GlassInputField(
            value = keyword,
            onValueChange = { keyword = it.take(30) },
            placeholder = "搜索昵称或最近联系人",
            modifier = Modifier.fillMaxWidth(),
        )
        when {
            loading -> Box(
                modifier = Modifier.fillMaxWidth().height(160.dp),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp, color = colors.accent)
            }
            error != null -> Text(error.orEmpty(), style = TextStyles.caption, color = colors.textSecondary)
            groups.isEmpty() -> Text("暂无可 @ 的用户", style = TextStyles.caption, color = colors.textSecondary)
            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                groups.forEach { group ->
                    if (group.groupName.isNotBlank()) {
                        item(key = "mention_group_${group.groupName}") {
                            Text(
                                text = group.groupName,
                                style = TextStyles.footnote,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    items(group.items, key = { "${group.groupName}_${it.uid}" }) { user ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable(role = Role.Button) { onPick(user) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CommunityAvatar(face = user.face, name = user.name, size = 34.dp)
                            Column(modifier = Modifier.weight(1f)) {
                                Text(user.name, style = TextStyles.bodyCompact, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (user.fans > 0L) {
                                    Text("粉丝 ${user.fans}", style = TextStyles.footnote, color = colors.textSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun readImageBytes(context: Context, uri: Uri, maxBytes: Long): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取图片")
    input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("图片超过大小上限")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
