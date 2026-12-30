package dev.biliglass.data.account

import dev.biliglass.data.contract.NavProfileDto
import dev.biliglass.data.network.ApiClient
import dev.biliglass.data.network.ApiEnvelope
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.asExactLong
import dev.biliglass.data.network.asStringOrNull
import dev.biliglass.data.network.map
import dev.biliglass.data.session.AccountCredentials
import dev.biliglass.data.session.AccountRole
import dev.biliglass.data.session.AccountStore
import dev.biliglass.data.message.MessageUnreadCenter
import dev.biliglass.data.settings.BiliAppSign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File

enum class RoleSlotMode { SharedWithMain, Independent, Anonymous }

@Serializable
data class AccountProfileEntry(
    val accountId: Long,
    val uname: String = "",
    val face: String? = null,
    val updatedAt: Long = 0L,
)

@Serializable
data class LoginRecordEntry(
    val id: String,
    val accountId: Long? = null,
    val uname: String? = null,
    val method: String = LoginMethod.Qr.name,
    val success: Boolean = true,
    val timestampMs: Long = 0L,
    val detail: String? = null,
)

@Serializable
private data class AccountMetadataFile(
    val profiles: List<AccountProfileEntry> = emptyList(),
    val records: List<LoginRecordEntry> = emptyList(),
)

data class AccountSummary(
    val accountId: Long,
    val roles: Set<AccountRole>,
    val uname: String?,
    val face: String?,
    val isMain: Boolean,
)

data class RoleSlotState(
    val role: AccountRole,
    val mode: RoleSlotMode,
    val accountId: Long?,
    val displayName: String?,
)

data class AccountManagementSnapshot(
    val accounts: List<AccountSummary>,
    val slots: List<RoleSlotState>,
    val records: List<LoginRecordEntry>,
    val mainAccountId: Long?,
)

data class LoginLogItem(
    val timeAt: String,
    val ip: String,
    val geo: String,
)

data class LoginDeviceItem(
    val deviceName: String,
    val latestLoginAt: String,
    val source: String,
    val isCurrentDevice: Boolean,
)

/**
 * Multi-account and role management over the immutable AccountStore snapshots. Profiles and local
 * login records are stored as a small JSON metadata file in the app-private directory. Credentials
 * themselves stay in the encrypted session store; records never contain cookies or tokens.
 */
class AccountRoleRepository(
    private val accountStore: AccountStore,
    private val directory: File? = null,
    private val api: ApiClient? = null,
    private val passportBaseUrl: HttpUrl = "https://passport.bilibili.com/".toHttpUrl(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idFactory: () -> String = { java.util.UUID.randomUUID().toString() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex: Mutex get() = SharedMetadataMutex
    private val metadataFile: File? get() = directory?.resolve("accounts_meta.json")

    fun credentialsFor(accountId: Long): AccountCredentials? =
        accountStore.accountCredentials(accountId)

    suspend fun snapshotState(): AccountManagementSnapshot {
        val metadata = readMetadata()
        val profiles = metadata.profiles.associateBy { it.accountId }
        val mainId = accountStore.snapshot(AccountRole.Main).accountId
        val slots = AccountRole.entries.map { role ->
            val snapshot = accountStore.snapshot(role)
            val mode = when {
                role == AccountRole.History && snapshot.resolvedFrom == AccountRole.Main ->
                    RoleSlotMode.SharedWithMain
                snapshot.accountId == null -> RoleSlotMode.Anonymous
                role == AccountRole.Main -> RoleSlotMode.Independent
                role != AccountRole.History && snapshot.accountId == mainId ->
                    RoleSlotMode.SharedWithMain
                else -> RoleSlotMode.Independent
            }
            RoleSlotState(
                role = role,
                mode = mode,
                accountId = snapshot.accountId,
                displayName = snapshot.accountId?.let { profiles[it]?.uname?.takeIf(String::isNotBlank) },
            )
        }
        return AccountManagementSnapshot(
            accounts = buildAccounts(metadata.profiles),
            slots = slots,
            records = metadata.records.sortedByDescending { it.timestampMs },
            mainAccountId = mainId,
        )
    }

    private fun buildAccounts(profiles: List<AccountProfileEntry>): List<AccountSummary> {
        val profileMap = profiles.associateBy { it.accountId }
        val mainId = accountStore.snapshot(AccountRole.Main).accountId
        val rolesByAccount = linkedMapOf<Long, MutableSet<AccountRole>>()
        accountStore.storedAccounts().keys.forEach { id -> rolesByAccount.getOrPut(id) { linkedSetOf() } }
        AccountRole.entries.forEach { role ->
            val id = accountStore.snapshot(role).accountId ?: return@forEach
            rolesByAccount.getOrPut(id) { linkedSetOf() }.add(role)
        }
        return rolesByAccount.entries
            .sortedBy { entry -> if (entry.key == mainId) 0 else 1 }
            .map { (id, roles) ->
                val profile = profileMap[id]
                AccountSummary(
                    accountId = id,
                    roles = roles.toSet(),
                    uname = profile?.uname?.takeIf(String::isNotBlank),
                    face = profile?.face,
                    isMain = id == mainId,
                )
            }
    }

    suspend fun rememberProfile(profile: NavProfileDto) {
        if (profile.mid <= 0L) return
        updateMetadata { current ->
            val entry = AccountProfileEntry(
                accountId = profile.mid,
                uname = profile.uname,
                face = profile.face,
                updatedAt = clock(),
            )
            current.copy(
                profiles = current.profiles.filterNot { it.accountId == profile.mid } + entry,
            )
        }
    }

    suspend fun recordLogin(
        method: LoginMethod,
        success: Boolean,
        accountId: Long?,
        uname: String? = null,
        detail: String? = null,
    ) {
        updateMetadata { current ->
            val entry = LoginRecordEntry(
                id = idFactory(),
                accountId = accountId,
                uname = uname,
                method = method.name,
                success = success,
                timestampMs = clock(),
                detail = detail?.takeIf { it.isNotBlank() }?.take(200),
            )
            val merged = (listOf(entry) + current.records)
                .sortedByDescending { it.timestampMs }
                .take(MaxLoginRecords)
            current.copy(records = merged)
        }
    }

    suspend fun clearRecords() {
        updateMetadata { it.copy(records = emptyList()) }
    }

    suspend fun switchMain(accountId: Long): Boolean {
        val credentials = credentialsFor(accountId) ?: return false
        val currentMain = accountStore.snapshot(AccountRole.Main)
        if (currentMain.accountId == accountId) return false
        val oldMainId = currentMain.accountId
        val sharedRoles = if (oldMainId != null) {
            AccountRole.entries.filter { role ->
                role != AccountRole.Main && role != AccountRole.History &&
                    accountStore.snapshot(role).accountId == oldMainId
            }
        } else {
            emptyList()
        }
        accountStore.setRole(AccountRole.Main, credentials)
        sharedRoles.forEach { role ->
            if (accountStore.snapshot(role).accountId == oldMainId) {
                accountStore.setRole(role, credentials)
            }
        }
        return true
    }

    suspend fun assignRole(role: AccountRole, accountId: Long?): Boolean {
        if (role == AccountRole.Main) {
            if (accountId == null) {
                accountStore.logout(AccountRole.Main)
                return true
            }
            return switchMain(accountId) || accountStore.snapshot(AccountRole.Main).accountId == accountId
        }
        if (accountId == null) {
            accountStore.setRole(role, null)
            return true
        }
        val credentials = credentialsFor(accountId) ?: return false
        accountStore.setRole(role, credentials)
        return true
    }

    suspend fun shareWithMain(role: AccountRole): Boolean {
        if (role == AccountRole.Main) return true
        if (role == AccountRole.History) {
            accountStore.setRole(AccountRole.History, null)
            return true
        }
        val main = accountStore.snapshot(AccountRole.Main).credentials ?: return false
        accountStore.setRole(role, main)
        return true
    }

    suspend fun setAnonymous(role: AccountRole): Boolean {
        if (role == AccountRole.Main) {
            accountStore.logout(AccountRole.Main)
            return true
        }
        accountStore.setAnonymousRole(role)
        return true
    }

    suspend fun logout(role: AccountRole) {
        accountStore.logout(role)
    }

    suspend fun deleteAccount(accountId: Long): Boolean {
        val wasMain = accountStore.snapshot(AccountRole.Main).accountId == accountId
        val changed = accountStore.deleteAccount(accountId)
        if (changed) {
            if (wasMain) MessageUnreadCenter.clear()
            updateMetadata { current ->
                current.copy(profiles = current.profiles.filterNot { it.accountId == accountId })
            }
        }
        return changed
    }

    suspend fun logoutAccount(accountId: Long): Boolean = accountStore.logoutAccount(accountId)

    suspend fun clearAll() {
        accountStore.clear()
        MessageUnreadCenter.clear()
        updateMetadata { it.copy(profiles = emptyList()) }
    }

    /**
     * AccountStore now retains every stored account independently of role slots. This method
     * remains as a compatibility check that the current Main credentials are still saved; it no
     * longer hijacks an anonymous Recommend/Video slot.
     */
    suspend fun preserveCurrentMain(): Boolean {
        val mainId = accountStore.snapshot(AccountRole.Main).accountId ?: return false
        return accountStore.accountCredentials(mainId) != null
    }

    suspend fun fetchLoginLogs(): ApiResult<List<LoginLogItem>> {
        val api = api ?: return missingApiFailure("login-log")
        return api.getEnvelope(
            role = AccountRole.Main,
            path = "/x/member/web/login/log",
            query = mapOf("jsonp" to "jsonp", "web_location" to "333.33"),
            queryKey = "login-log",
        ).map { envelope -> parseLoginLogs(envelope) }
    }

    suspend fun fetchLoginDevices(): ApiResult<List<LoginDeviceItem>> {
        val api = api ?: return missingApiFailure("login-devices")
        val snapshot = accountStore.snapshot(AccountRole.Main)
        val credentials = snapshot.credentials
        val csrf = credentials?.cookies?.get("bili_jct").orEmpty()
        val buvid = credentials?.buvid ?: credentials?.cookies?.get("buvid3").orEmpty()
        val baseQuery = buildMap {
            put("local_id", buvid)
            put("buvid", buvid)
            put("device_name", "android")
            put("device_platform", "android")
            put("mobi_app", "android_hd")
            put("platform", "android")
            put("csrf", csrf)
            credentials?.accessKey?.takeIf { it.isNotBlank() }?.let { put("access_key", it) }
        }
        val query = BiliAppSign.sign(baseQuery)
        return api.getEnvelope(
            role = AccountRole.Main,
            path = passportUrl("x/safecenter/user_login_devices"),
            query = query,
            queryKey = "login-devices",
        ).map { envelope -> parseLoginDevices(envelope) }
    }

    private fun parseLoginLogs(envelope: ApiEnvelope): List<LoginLogItem> {
        val data = envelope.data as? JsonObject ?: return emptyList()
        val list = data["list"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            LoginLogItem(
                timeAt = obj["time_at"].asText().ifBlank { obj["time"].asText() },
                ip = obj["ip"].asText(),
                geo = obj["geo"].asText(),
            )
        }
    }

    private fun parseLoginDevices(envelope: ApiEnvelope): List<LoginDeviceItem> {
        val data = envelope.data as? JsonObject ?: return emptyList()
        val list = data["devices"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
        return list.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            LoginDeviceItem(
                deviceName = obj["device_name"].asText().ifBlank { "未知设备" },
                latestLoginAt = obj["latest_login_at"].asText(),
                source = obj["source"].asText(),
                isCurrentDevice = obj["is_current_device"].asBool(),
            )
        }
    }

    private fun missingApiFailure(key: String): ApiResult.Failure = ApiResult.Failure(
        error = dev.biliglass.data.common.DomainError.Unavailable(
            code = "no-api",
            message = "账号安全记录客户端未配置",
            diagnosticId = "account-$key-no-api",
        ),
        layer = dev.biliglass.data.network.FailureLayer.Protocol,
        diagnostic = "account-$key-no-api",
    )

    private suspend fun readMetadata(): AccountMetadataFile {
        val file = metadataFile ?: return AccountMetadataFile()
        return mutex.withLock {
            readMetadataLocked(file)
        }
    }

    private suspend fun updateMetadata(transform: (AccountMetadataFile) -> AccountMetadataFile) {
        val file = metadataFile ?: return
        mutex.withLock {
            val next = transform(readMetadataLocked(file))
            writeMetadataLocked(file, next)
        }
    }

    private suspend fun readMetadataLocked(file: File): AccountMetadataFile = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext AccountMetadataFile()
        runCatching { json.decodeFromString(AccountMetadataFile.serializer(), file.readText()) }
            .getOrDefault(AccountMetadataFile())
    }

    private suspend fun writeMetadataLocked(file: File, data: AccountMetadataFile) = withContext(Dispatchers.IO) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(json.encodeToString(AccountMetadataFile.serializer(), data))
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                error("failed to replace account metadata")
            }
        }
    }

    private fun passportUrl(path: String): String =
        (passportBaseUrl.resolve(path) ?: error("cannot resolve passport path: $path")).toString()

    private fun JsonElement?.asText(): String {
        if (this == null || this is JsonNull) return ""
        return asStringOrNull() ?: (asExactLong()?.toString() ?: "")
    }

    private fun JsonElement?.asBool(): Boolean {
        val primitive = this as? JsonPrimitive ?: return false
        if (primitive is JsonNull) return false
        return primitive.content.equals("true", ignoreCase = true) ||
            primitive.content == "1" ||
            primitive.content.equals("yes", ignoreCase = true)
    }

    private companion object {
        const val MaxLoginRecords = 60
        val SharedMetadataMutex = Mutex()
    }
}
