package dev.biliglass.data.archive

import dev.biliglass.data.settings.DiagnosticsRepository
import dev.biliglass.data.settings.SettingsCatalog
import dev.biliglass.data.settings.SettingControl
import dev.biliglass.data.storage.ArchiveApplyReport
import dev.biliglass.data.storage.LocalDataSettings
import dev.biliglass.data.storage.PreferenceKeys
import dev.biliglass.data.storage.PreferencesArchiveSnapshot
import dev.biliglass.data.storage.PreferencesStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

const val SETTINGS_ARCHIVE_TYPE = "biliglass.settings.archive"
const val SETTINGS_ARCHIVE_SCHEMA = 1
const val SETTINGS_ARCHIVE_VERSION = 1
const val SETTINGS_ARCHIVE_MAX_TOTAL_BYTES = 64L * 1024L * 1024L
const val SETTINGS_ARCHIVE_MAX_SINGLE_FILE_BYTES = 16L * 1024L * 1024L
const val SETTINGS_ARCHIVE_MAX_ENTRIES = 256

private const val META_ENTRY = "meta.json"
private const val SETTINGS_ENTRY = "settings.json"
private const val LOCAL_DATA_ENTRY = "local-data.json"
private const val ACCOUNT_META_ENTRY = "account-meta.json"
private const val FONT_PREFIX = "fonts/"
private val fontExtensions = setOf("ttf", "otf", "ttc")
private val entryNamePattern = Regex("[A-Za-z0-9._-]{1,96}")
private val drivePrefix = Regex("^[A-Za-z]:")

@Serializable
data class ArchiveMeta(
    val type: String = SETTINGS_ARCHIVE_TYPE,
    val schema: Int = SETTINGS_ARCHIVE_SCHEMA,
    val version: Int = SETTINGS_ARCHIVE_VERSION,
    val time: Long = 0L,
    val appVersion: String = "",
    val includesFont: Boolean = false,
    val includesAccountMeta: Boolean = false,
    val redacted: Boolean = true,
    val contentHash: String = "",
)

@Serializable
private data class SettingsDocument(
    val values: Map<String, String> = emptyMap(),
)

@Serializable
private data class LocalDataDocument(
    val blacklistMids: List<Long> = emptyList(),
    val searchHistory: List<String> = emptyList(),
    val localComments: List<String> = emptyList(),
)

/** Only non-secret account metadata can enter an archive; cookies and tokens have no field here. */
@Serializable
data class ArchiveAccountMetadata(
    val redacted: Boolean = true,
    val mainAccountPresent: Boolean = false,
    val note: String = "账号凭据、Cookie、Token 与 WebDAV 密码不会导出",
)

data class SettingsArchiveData(
    val meta: ArchiveMeta,
    val snapshot: PreferencesArchiveSnapshot,
    val accountMetadata: ArchiveAccountMetadata? = null,
    val fontName: String? = null,
    val fontBytes: ByteArray? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SettingsArchiveData) return false
        return meta == other.meta &&
            snapshot == other.snapshot &&
            accountMetadata == other.accountMetadata &&
            fontName == other.fontName &&
            (fontBytes?.contentEquals(other.fontBytes ?: ByteArray(0)) ?: (other.fontBytes == null))
    }

    override fun hashCode(): Int {
        var result = meta.hashCode()
        result = 31 * result + snapshot.hashCode()
        result = 31 * result + (accountMetadata?.hashCode() ?: 0)
        result = 31 * result + (fontName?.hashCode() ?: 0)
        result = 31 * result + (fontBytes?.contentHashCode() ?: 0)
        return result
    }
}

sealed interface ArchiveInspectResult {
    data class Success(val archive: SettingsArchiveData) : ArchiveInspectResult
    data class Rejected(val message: String) : ArchiveInspectResult
}

enum class ArchiveConflictChoice { KeepLocal, Overwrite }

data class ArchiveConflict(
    val key: String,
    val title: String,
    val localSummary: String,
    val archiveSummary: String,
)

data class ArchivePreview(
    val archive: SettingsArchiveData,
    val conflicts: List<ArchiveConflict>,
    val localSnapshot: PreferencesArchiveSnapshot,
)

sealed interface ArchiveImportResult {
    data class Success(
        val report: ArchiveApplyReport,
        val fontApplied: Boolean,
        val conflictsKeptLocal: List<String>,
    ) : ArchiveImportResult

    data class Rejected(val message: String) : ArchiveImportResult
    data class Failed(val message: String, val rolledBack: Boolean) : ArchiveImportResult
}

/** ZIP settings archive codec with strict entry, size and path validation. */
class SettingsArchive(
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxTotalBytes: Long = SETTINGS_ARCHIVE_MAX_TOTAL_BYTES,
    private val maxSingleFileBytes: Long = SETTINGS_ARCHIVE_MAX_SINGLE_FILE_BYTES,
    private val maxEntries: Int = SETTINGS_ARCHIVE_MAX_ENTRIES,
    private val maxCompressionRatio: Long = 200L,
) {
    private val knownKeys: Set<String> by lazy {
        SettingsCatalog.all()
            .filter { it.control != SettingControl.Action }
            .map { it.key }
            .toSet() + setOf(
            PreferenceKeys.NAV_HIDDEN_ROOT_TABS,
            PreferenceKeys.NAV_HIDDEN_HOME_TABS,
            PreferenceKeys.FONT_CUSTOM_FAMILY,
            PreferenceKeys.PLAYBACK_HISTORY_PAUSED,
            PreferenceKeys.MESSAGE_NOTIFY_REPLIES,
            PreferenceKeys.MESSAGE_NOTIFY_MENTIONS,
            PreferenceKeys.MESSAGE_NOTIFY_LIKES,
            PreferenceKeys.MESSAGE_NOTIFY_SYSTEM,
            PreferenceKeys.MESSAGE_NOTIFY_WHISPERS,
            PreferenceKeys.MESSAGE_SHOW_UNFOLLOWED,
            PreferenceKeys.MESSAGE_AUTO_DOWNLOAD_IMAGES,
            PreferenceKeys.MESSAGE_SOUND,
            PreferenceKeys.MESSAGE_VIBRATION,
            PreferenceKeys.MESSAGE_BLOCKED_KEYWORDS,
        )
    }

    fun export(
        snapshot: PreferencesArchiveSnapshot,
        appVersion: String = "",
        accountMetadata: ArchiveAccountMetadata? = null,
        fontName: String? = null,
        fontBytes: ByteArray? = null,
        redactAccountMetadata: Boolean = true,
    ): ByteArray {
        val safeFontName = fontName?.let { sanitizeFontName(it) }
        val safeFontBytes = fontBytes?.takeIf { it.isNotEmpty() }
        if (safeFontName == null && safeFontBytes != null) {
            throw IllegalArgumentException("字体文件缺少有效的扩展名")
        }
        if (safeFontBytes != null && safeFontBytes.size > maxSingleFileBytes) {
            throw IllegalArgumentException("字体文件超过单文件上限")
        }
        val safeValues = snapshot.values.filterKeys { it in knownKeys }
        val safeAccount = accountMetadata?.let { metadata ->
            metadata.copy(redacted = if (redactAccountMetadata) true else metadata.redacted)
        }
        val localDoc = LocalDataDocument(
            blacklistMids = snapshot.localData.blacklistMids.distinct().take(5_000),
            searchHistory = snapshot.localData.searchHistory.take(500),
            localComments = snapshot.localData.localComments.take(500),
        )
        val settingsBytes = json.encodeToString(SettingsDocument(safeValues)).encodeToByteArray()
        val localBytes = json.encodeToString(localDoc).encodeToByteArray()
        val accountBytes = safeAccount?.let { json.encodeToString(it).encodeToByteArray() }
        val meta = ArchiveMeta(
            time = clock(),
            appVersion = appVersion.take(64),
            includesFont = safeFontBytes != null,
            includesAccountMeta = safeAccount != null,
            redacted = true,
            contentHash = contentDigest(
                settingsBytes = settingsBytes,
                localBytes = localBytes,
                accountBytes = accountBytes,
                fontName = safeFontName?.takeIf { safeFontBytes != null },
                fontBytes = safeFontBytes,
            ),
        )
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            writeEntry(zip, META_ENTRY, json.encodeToString(meta).encodeToByteArray())
            writeEntry(zip, SETTINGS_ENTRY, settingsBytes)
            writeEntry(zip, LOCAL_DATA_ENTRY, localBytes)
            if (accountBytes != null) {
                writeEntry(zip, ACCOUNT_META_ENTRY, accountBytes)
            }
            if (safeFontName != null && safeFontBytes != null) {
                writeEntry(zip, FONT_PREFIX + safeFontName, safeFontBytes)
            }
        }
        return out.toByteArray()
    }

    fun writeExport(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                throw IOException("无法写入归档文件")
            }
        }
    }

    fun inspect(bytes: ByteArray): ArchiveInspectResult {
        if (bytes.isEmpty()) return ArchiveInspectResult.Rejected("归档文件为空")
        if (bytes.size.toLong() > maxTotalBytes + 1024L * 1024L) {
            return ArchiveInspectResult.Rejected("归档文件过大")
        }
        val entries = LinkedHashMap<String, ByteArray>()
        var totalBytes = 0L
        var declaredTotalBytes = 0L
        var entryCount = 0
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                var entry: ZipEntry? = zip.nextEntry
                while (entry != null) {
                    val rawName = entry.name
                    val normalized = validateEntryPath(rawName)
                        ?: return ArchiveInspectResult.Rejected("归档包含非法路径")
                    if (!entry.isDirectory) {
                        entryCount++
                        if (entryCount > maxEntries) {
                            return ArchiveInspectResult.Rejected("归档文件数量超过上限")
                        }
                        if (normalized in entries) {
                            return ArchiveInspectResult.Rejected("归档包含重复条目")
                        }
                        if (!isWhitelistedEntry(normalized)) {
                            return ArchiveInspectResult.Rejected("归档包含不支持的条目")
                        }
                        if (entry.size > maxSingleFileBytes) {
                            return ArchiveInspectResult.Rejected("归档单个文件超过上限")
                        }
                        if (entry.size > 0L) {
                            declaredTotalBytes += entry.size
                            if (declaredTotalBytes > maxTotalBytes) {
                                return ArchiveInspectResult.Rejected("归档解压总量超过 64 MiB 上限")
                            }
                            if (entry.compressedSize > 0L &&
                                entry.size > (entry.compressedSize * maxCompressionRatio).coerceAtLeast(1024L * 1024L)
                            ) {
                                return ArchiveInspectResult.Rejected("归档压缩比异常，已拒绝解压")
                            }
                        }
                        val buffer = ByteArrayOutputStream()
                        val chunk = ByteArray(8 * 1024)
                        var entryBytes = 0L
                        while (true) {
                            val read = zip.read(chunk)
                            if (read < 0) break
                            entryBytes += read
                            if (entryBytes > maxSingleFileBytes) {
                                return ArchiveInspectResult.Rejected("归档单个文件超过上限")
                            }
                            totalBytes += read
                            if (totalBytes > maxTotalBytes) {
                                return ArchiveInspectResult.Rejected("归档解压总量超过 64 MiB 上限")
                            }
                            buffer.write(chunk, 0, read)
                        }
                        entries[normalized] = buffer.toByteArray()
                    }
                    zip.closeEntry()
                    entry = zip.nextEntry
                }
            }
        } catch (_: ZipException) {
            return ArchiveInspectResult.Rejected("归档文件已损坏或格式不正确")
        } catch (_: IOException) {
            return ArchiveInspectResult.Rejected("无法读取归档文件")
        } catch (_: IllegalArgumentException) {
            return ArchiveInspectResult.Rejected("归档文件格式不正确")
        }
        if (totalBytes > (bytes.size.toLong() * maxCompressionRatio).coerceAtLeast(1024L * 1024L)) {
            return ArchiveInspectResult.Rejected("归档压缩比异常，已拒绝解压")
        }
        val metaBytes = entries[META_ENTRY]
            ?: return ArchiveInspectResult.Rejected("归档缺少 meta.json")
        val settingsBytes = entries[SETTINGS_ENTRY]
            ?: return ArchiveInspectResult.Rejected("归档缺少 settings.json")
        val meta = runCatching {
            json.decodeFromString<ArchiveMeta>(metaBytes.decodeToString())
        }.getOrNull() ?: return ArchiveInspectResult.Rejected("meta.json 已损坏")
        if (meta.type != SETTINGS_ARCHIVE_TYPE) {
            return ArchiveInspectResult.Rejected("不是 BiliGlass 设置归档")
        }
        if (meta.schema != SETTINGS_ARCHIVE_SCHEMA) {
            return ArchiveInspectResult.Rejected("不支持的归档 schema：${meta.schema}")
        }
        if (meta.version != SETTINGS_ARCHIVE_VERSION) {
            return ArchiveInspectResult.Rejected("不支持的归档版本：${meta.version}")
        }
        if (meta.time <= 0L) {
            return ArchiveInspectResult.Rejected("归档元数据缺少导出时间")
        }
        val document = runCatching {
            json.decodeFromString<SettingsDocument>(settingsBytes.decodeToString())
        }.getOrNull() ?: return ArchiveInspectResult.Rejected("settings.json 已损坏")
        val unknown = document.values.keys.filterNot { it in knownKeys }
        if (unknown.isNotEmpty()) {
            return ArchiveInspectResult.Rejected("归档包含未知设置键：${unknown.take(3).joinToString()}")
        }
        val localDoc = entries[LOCAL_DATA_ENTRY]?.let { raw ->
            runCatching { json.decodeFromString<LocalDataDocument>(raw.decodeToString()) }.getOrNull()
                ?: return ArchiveInspectResult.Rejected("local-data.json 已损坏")
        } ?: LocalDataDocument()
        val accountMeta = entries[ACCOUNT_META_ENTRY]?.let { raw ->
            runCatching { json.decodeFromString<ArchiveAccountMetadata>(raw.decodeToString()) }.getOrNull()
                ?.copy(redacted = true)
                ?: return ArchiveInspectResult.Rejected("account-meta.json 已损坏")
        }
        val fontEntries = entries.filterKeys { it.startsWith(FONT_PREFIX) }
        if (fontEntries.size > 1) {
            return ArchiveInspectResult.Rejected("归档包含多个字体文件")
        }
        val fontEntry = fontEntries.entries.firstOrNull()
        val fontName = fontEntry?.key?.removePrefix(FONT_PREFIX)
        if (fontName != null && sanitizeFontName(fontName) == null) {
            return ArchiveInspectResult.Rejected("字体文件类型或名称不受支持")
        }
        if (meta.includesFont != (fontEntry != null)) {
            return ArchiveInspectResult.Rejected("归档字体信息与文件不一致")
        }
        if (meta.contentHash.isBlank()) {
            return ArchiveInspectResult.Rejected("归档缺少内容哈希，无法校验完整性")
        }
        val actualHash = contentDigest(
            settingsBytes = settingsBytes,
            localBytes = entries[LOCAL_DATA_ENTRY] ?: ByteArray(0),
            accountBytes = entries[ACCOUNT_META_ENTRY],
            fontName = fontName,
            fontBytes = fontEntry?.value,
        )
        if (!actualHash.equals(meta.contentHash, ignoreCase = true)) {
            return ArchiveInspectResult.Rejected("归档内容哈希校验失败，文件可能已被修改")
        }
        val snapshot = PreferencesArchiveSnapshot(
            values = document.values,
            localData = LocalDataSettings(
                blacklistMids = localDoc.blacklistMids,
                searchHistory = localDoc.searchHistory,
                localComments = localDoc.localComments,
            ).sanitizedForArchive(),
            customFontFamily = document.values[PreferenceKeys.FONT_CUSTOM_FAMILY].orEmpty(),
        )
        return ArchiveInspectResult.Success(
            SettingsArchiveData(
                meta = meta,
                snapshot = snapshot,
                accountMetadata = accountMeta,
                fontName = fontName,
                fontBytes = fontEntry?.value,
            ),
        )
    }

    fun preview(archive: SettingsArchiveData, localSnapshot: PreferencesArchiveSnapshot): ArchivePreview {
        val conflicts = mutableListOf<ArchiveConflict>()
        for ((key, archiveValue) in archive.snapshot.values) {
            val localValue = localSnapshot.values[key] ?: continue
            if (localValue != archiveValue) {
                conflicts += ArchiveConflict(
                    key = key,
                    title = SettingsCatalog.find(key)?.title ?: key,
                    localSummary = summarizeValue(key, localValue),
                    archiveSummary = summarizeValue(key, archiveValue),
                )
            }
        }
        if (archive.snapshot.localData != localSnapshot.localData) {
            conflicts += ArchiveConflict(
                key = LOCAL_DATA_CONFLICT,
                title = "本地行为数据",
                localSummary = summarizeLocalData(localSnapshot.localData),
                archiveSummary = summarizeLocalData(archive.snapshot.localData),
            )
        }
        if (archive.fontBytes != null && archive.fontName != null && localSnapshot.customFontFamily.isNotBlank()) {
            conflicts += ArchiveConflict(
                key = FONT_CONFLICT,
                title = "自定义字体文件",
                localSummary = localSnapshot.customFontFamily.take(48),
                archiveSummary = archive.fontName,
            )
        }
        return ArchivePreview(archive, conflicts, localSnapshot)
    }

    suspend fun import(
        preferencesStore: PreferencesStore,
        owner: String,
        archive: SettingsArchiveData,
        choices: Map<String, ArchiveConflictChoice> = emptyMap(),
        defaultChoice: ArchiveConflictChoice = ArchiveConflictChoice.KeepLocal,
        commitFont: (suspend (String, ByteArray) -> Unit)? = null,
    ): ArchiveImportResult {
        val oldSnapshot = preferencesStore.exportArchiveSnapshot(owner)
        val preview = preview(archive, oldSnapshot)
        val conflictKeys = preview.conflicts.map { it.key }.toSet()
        fun choiceFor(key: String): ArchiveConflictChoice =
            choices[key] ?: if (key in conflictKeys) defaultChoice else ArchiveConflictChoice.Overwrite

        val valuesToApply = archive.snapshot.values.filter { (key, _) ->
            key !in conflictKeys || choiceFor(key) == ArchiveConflictChoice.Overwrite
        }
        val localToApply = if (LOCAL_DATA_CONFLICT in conflictKeys &&
            choiceFor(LOCAL_DATA_CONFLICT) == ArchiveConflictChoice.KeepLocal
        ) {
            oldSnapshot.localData
        } else {
            archive.snapshot.localData
        }
        val applyFont = archive.fontName != null && archive.fontBytes != null &&
            (FONT_CONFLICT !in conflictKeys || choiceFor(FONT_CONFLICT) == ArchiveConflictChoice.Overwrite)
        if (applyFont && commitFont == null) {
            return ArchiveImportResult.Rejected("归档包含自定义字体，但当前无法保存字体文件")
        }
        val report = try {
            preferencesStore.applyArchiveSnapshot(owner, valuesToApply, localToApply)
        } catch (_: Throwable) {
            return ArchiveImportResult.Failed("写入设置失败，未应用任何更改", rolledBack = true)
        }
        if (report.rejected.isNotEmpty()) {
            return ArchiveImportResult.Rejected(
                "归档包含无效设置：" + report.rejected.entries.take(3).joinToString { "${it.key}(${it.value})" },
            )
        }
        var fontApplied = false
        if (applyFont && commitFont != null && archive.fontName != null && archive.fontBytes != null) {
            try {
                commitFont(archive.fontName, archive.fontBytes)
                fontApplied = true
            } catch (_: Throwable) {
                val rolledBack = runCatching {
                    preferencesStore.applyArchiveSnapshot(owner, oldSnapshot.values, oldSnapshot.localData)
                }.isSuccess
                return ArchiveImportResult.Failed(
                    if (rolledBack) "保存字体失败，设置已回滚" else "保存字体失败，回滚设置时发生错误",
                    rolledBack = rolledBack,
                )
            }
        }
        val kept = conflictKeys.filter { choiceFor(it) == ArchiveConflictChoice.KeepLocal }.sorted()
        DiagnosticsRepository.Shared.info(
            "archive",
            "导入设置归档：应用 ${report.appliedKeys.size} 项，保留本地 ${kept.size} 项",
        )
        return ArchiveImportResult.Success(report, fontApplied, kept)
    }

    private fun writeEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun validateEntryPath(rawName: String): String? {
        if (rawName.isBlank() || rawName.indexOf('\u0000') >= 0) return null
        val normalized = rawName.replace('\\', '/')
        if (normalized.startsWith("/") || drivePrefix.containsMatchIn(normalized)) return null
        val segments = normalized.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return normalized
    }

    private fun isWhitelistedEntry(name: String): Boolean = when {
        name == META_ENTRY || name == SETTINGS_ENTRY || name == LOCAL_DATA_ENTRY || name == ACCOUNT_META_ENTRY -> true
        name.startsWith(FONT_PREFIX) -> !name.removePrefix(FONT_PREFIX).contains('/')
        else -> false
    }

    private fun sanitizeFontName(rawName: String): String? {
        val base = rawName.substringAfterLast('/').substringAfterLast('\\')
        if (base.isEmpty() || base.startsWith('.') || base.contains("..")) return null
        if (!entryNamePattern.matches(base)) return null
        val ext = base.substringAfterLast('.', "").lowercase()
        if (ext !in fontExtensions) return null
        return base
    }

    private fun summarizeValue(key: String, value: String): String {
        if (value.length <= 48) return value.ifBlank { "（空）" }
        val digest = (value.hashCode().toLong() and 0xFFFF_FFFFL).toString(16)
        return "长度 ${value.length} · ${digest.take(8)}"
    }

    private fun summarizeLocalData(data: LocalDataSettings): String =
        "黑名单 ${data.blacklistMids.size} · 搜索 ${data.searchHistory.size} · 评论 ${data.localComments.size}"

    private companion object {
        const val LOCAL_DATA_CONFLICT = "__local_data__"
        const val FONT_CONFLICT = "__font__"
    }
}

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun contentDigest(
    settingsBytes: ByteArray,
    localBytes: ByteArray,
    accountBytes: ByteArray?,
    fontName: String?,
    fontBytes: ByteArray?,
): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun updatePart(tag: String, bytes: ByteArray?) {
        digest.update(tag.encodeToByteArray())
        digest.update(0)
        if (bytes == null) {
            digest.update(-1)
        } else {
            digest.update((bytes.size ushr 24).toByte())
            digest.update((bytes.size ushr 16).toByte())
            digest.update((bytes.size ushr 8).toByte())
            digest.update(bytes.size.toByte())
            digest.update(bytes)
        }
        digest.update(0)
    }
    updatePart("settings", settingsBytes)
    updatePart("local", localBytes)
    updatePart("account", accountBytes)
    updatePart("font-name", fontName?.encodeToByteArray())
    updatePart("font", fontBytes)
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun LocalDataSettings.sanitizedForArchive(): LocalDataSettings = copy(
    blacklistMids = blacklistMids.distinct().take(5_000),
    searchHistory = searchHistory.map { it.trim().take(120) }.filter { it.isNotEmpty() }.distinct().take(500),
    localComments = localComments.map { it.take(2_000) }.filter { it.isNotBlank() }.take(500),
)
