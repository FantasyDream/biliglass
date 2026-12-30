package dev.biliglass.feature.member

import android.content.Context
import android.net.Uri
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.biliglass.BiliGlassApp
import dev.biliglass.data.member.MemberRepository
import dev.biliglass.data.member.ProfileField
import dev.biliglass.data.member.UserProfile
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import dev.biliglass.designsystem.components.GlassButton
import dev.biliglass.designsystem.components.GlassChip
import dev.biliglass.designsystem.components.GlassSettingsGroup
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.biliglass.designsystem.theme.TextStyles
import dev.biliglass.feature.settings.EmptyStateCard
import dev.biliglass.feature.settings.GlassInputField
import dev.biliglass.feature.settings.GlassPageScaffold
import dev.biliglass.feature.settings.StatusBanner
import dev.biliglass.navigation.LocalNavigator
import dev.biliglass.navigation.Login
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

@Composable
fun EditProfilePage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as BiliGlassApp
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val repo = remember { MemberRepository(app.apiClient, app.httpClients) }
    val sessions by app.accountStore.sessions.collectAsStateWithLifecycle()
    val loggedIn = sessions[AccountRole.Main]?.isAuthenticated == true
    var profile by remember { mutableStateOf<UserProfile?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var avatarUploading by remember { mutableStateOf(false) }
    var confirmNickname by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var nickname by remember { mutableStateOf("") }
    var signText by remember { mutableStateOf("") }
    var sex by remember { mutableStateOf(0) }
    var birthday by remember { mutableStateOf("") }

    LaunchedEffect(loggedIn, reloadKey) {
        if (!loggedIn) {
            loading = false
            profile = null
            return@LaunchedEffect
        }
        loading = true
        errorMessage = null
        when (val result = repo.loadMyProfile()) {
            is ApiResult.Success -> {
                val loaded = result.value
                profile = loaded
                nickname = loaded.name
                signText = loaded.sign
                sex = loaded.sex
                birthday = loaded.birthday
            }
            is ApiResult.Failure -> errorMessage = result.error.message
        }
        loading = false
    }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        avatarUploading = true
        statusMessage = "正在上传头像…"
        statusError = false
        scope.launch {
            val bytes = runCatching {
                withContext(Dispatchers.IO) { readAvatarBytes(context, uri, 2L * 1024L * 1024L) }
            }.getOrNull()
            if (bytes == null) {
                statusMessage = "头像读取失败或超过 2 MiB"
                statusError = true
                avatarUploading = false
                return@launch
            }
            val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "avatar.jpg"
            when (val outcome = repo.updateAvatar(bytes, name, mime)) {
                is WriteOutcome.Confirmed -> {
                    statusMessage = "头像已更新"
                    statusError = false
                    when (val refreshed = repo.loadMyProfile()) {
                        is ApiResult.Success -> profile = refreshed.value
                        is ApiResult.Failure -> Unit
                    }
                }
                is WriteOutcome.Rejected -> {
                    statusMessage = "头像更新被拒绝：${outcome.error.message}"
                    statusError = true
                }
                is WriteOutcome.Uncertain -> {
                    statusMessage = "头像更新状态未确认，请刷新资料查看；草稿仍保留"
                    statusError = true
                }
            }
            avatarUploading = false
        }
    }

    fun saveProfile() {
        val current = profile ?: return
        if (saving) return
        val normalizedBirthday = birthday.trim()
        if (normalizedBirthday.isNotEmpty() && !Regex("\\d{4}-\\d{2}-\\d{2}").matches(normalizedBirthday)) {
            statusMessage = "生日格式应为 yyyy-MM-dd，草稿已保留"
            statusError = true
            return
        }
        val changes = buildList {
            if (nickname.trim() != current.name) add(ProfileField.Nickname to nickname.trim())
            if (signText.trim() != current.sign) add(ProfileField.Sign to signText.trim())
            if (sex != current.sex) add(ProfileField.Sex to sex.toString())
            if (normalizedBirthday != current.birthday) add(ProfileField.Birthday to normalizedBirthday)
        }
        if (changes.isEmpty()) {
            statusMessage = "没有需要保存的修改"
            statusError = false
            return
        }
        if (changes.any { it.first == ProfileField.Nickname } && !confirmNickname) {
            confirmNickname = true
            statusMessage = "修改昵称将消耗硬币（以服务端扣费为准），请再次点击“保存修改”确认"
            statusError = false
            return
        }
        saving = true
        confirmNickname = false
        statusMessage = "正在保存资料…"
        statusError = false
        scope.launch {
            var savedNickname = current.name
            var savedSign = current.sign
            var savedSex = current.sex
            var savedBirthday = current.birthday
            var allSaved = true
            for ((field, value) in changes) {
                when (val outcome = repo.updateProfileField(field, value)) {
                    is WriteOutcome.Confirmed -> {
                        when (field) {
                            ProfileField.Nickname -> savedNickname = value
                            ProfileField.Sign -> savedSign = value
                            ProfileField.Sex -> savedSex = value.toIntOrNull() ?: savedSex
                            ProfileField.Birthday -> savedBirthday = value
                        }
                    }
                    is WriteOutcome.Rejected -> {
                        statusMessage = "保存${field.label}失败：${outcome.error.message}；草稿已保留"
                        statusError = true
                        allSaved = false
                        break
                    }
                    is WriteOutcome.Uncertain -> {
                        statusMessage = "${field.label}保存状态未确认，请刷新资料确认；草稿已保留，未自动重试"
                        statusError = true
                        allSaved = false
                        break
                    }
                }
            }
            if (allSaved) {
                profile = current.copy(
                    name = savedNickname,
                    sign = savedSign,
                    sex = savedSex,
                    birthday = savedBirthday,
                )
                statusMessage = "资料已保存"
                statusError = false
                when (val refreshed = repo.loadMyProfile()) {
                    is ApiResult.Success -> profile = refreshed.value
                    is ApiResult.Failure -> Unit
                }
            } else {
                profile = current.copy(
                    name = savedNickname,
                    sign = savedSign,
                    sex = savedSex,
                    birthday = savedBirthday,
                )
            }
            saving = false
        }
    }

    GlassPageScaffold(title = "编辑资料", modifier = modifier, onBack = onBack) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            statusMessage?.let { StatusBanner(it, isError = statusError) }
            if (!loggedIn) {
                EmptyStateCard(
                    title = "登录后编辑资料",
                    message = "修改昵称、签名、性别、生日与头像需要主账号登录。",
                    actionText = "去登录",
                    onAction = { navigator.navigate(Login) },
                )
            } else {
            when {
                loading && profile == null -> EmptyStateCard(title = "正在加载资料", message = "正在获取账号资料…")
                errorMessage != null && profile == null -> EmptyStateCard(
                    title = "无法加载资料",
                    message = errorMessage.orEmpty(),
                    actionText = "重试",
                    onAction = { reloadKey++ },
                )
                else -> {
                    val current = profile
                    if (current == null) {
                        EmptyStateCard(
                            title = "无法加载资料",
                            message = "资料尚未加载完成，请稍后重试。",
                            actionText = "重试",
                            onAction = { reloadKey++ },
                        )
                    } else {
                    GlassSettingsGroup(title = "头像") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MemberAvatar(current.face, current.name, size = 64.dp)
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(current.name.ifBlank { "账号 ${current.mid}" }, style = TextStyles.name, color = ExtendedTheme.colors.text)
                                if (current.coins > 0) {
                                    Text("硬币：${current.coins}", style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                                }
                                Text("支持 JPG/PNG，GIF 会被明确拒绝；最多 2 MiB", style = TextStyles.footnote, color = ExtendedTheme.colors.textSecondary)
                            }
                            GlassButton(
                                text = if (avatarUploading) "上传中…" else "更换头像",
                                prominent = false,
                                enabled = !avatarUploading,
                                onClick = { avatarPicker.launch("image/*") },
                            )
                        }
                    }
                    GlassSettingsGroup(title = "基础资料") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("昵称", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            GlassInputField(
                                value = nickname,
                                onValueChange = { nickname = it.take(16) },
                                placeholder = "最多 16 个字符",
                                enabled = !saving,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("个性签名", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            GlassInputField(
                                value = signText,
                                onValueChange = { signText = it.take(70) },
                                placeholder = "介绍一下自己",
                                enabled = !saving,
                                singleLine = false,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text("性别", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0 to "保密", 1 to "男", 2 to "女").forEach { (value, label) ->
                                    GlassChip(
                                        text = label,
                                        selected = sex == value,
                                        onClick = { if (!saving) sex = value },
                                    )
                                }
                            }
                            Text("生日", style = TextStyles.caption, color = ExtendedTheme.colors.textSecondary)
                            GlassInputField(
                                value = birthday,
                                onValueChange = { birthday = it.take(10) },
                                placeholder = "yyyy-MM-dd（可留空）",
                                enabled = !saving,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                "资料修改接口需要登录凭据中的 access_key；若提示缺失，请重新登录主账号。保存失败时上方草稿不会丢失。",
                                style = TextStyles.footnote,
                                color = ExtendedTheme.colors.textSecondary,
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        GlassButton(
                            text = if (saving) "保存中…" else "保存修改",
                            enabled = !saving && !avatarUploading,
                            onClick = { saveProfile() },
                        )
                        GlassButton(
                            text = "放弃草稿",
                            prominent = false,
                            enabled = !saving,
                            onClick = {
                                nickname = current.name
                                signText = current.sign
                                sex = current.sex
                                birthday = current.birthday
                                statusMessage = "已恢复为当前资料"
                                statusError = false
                            },
                        )
                    }
                    }
                }
            }
            }
        }
    }
}

private fun readAvatarBytes(context: Context, uri: Uri, maxBytes: Long): ByteArray {
    val input = context.contentResolver.openInputStream(uri) ?: throw IOException("无法读取头像")
    input.use { stream ->
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw IOException("头像超过大小上限")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }
}
