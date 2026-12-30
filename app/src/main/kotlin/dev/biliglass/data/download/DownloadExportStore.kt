package dev.biliglass.data.download

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri

sealed interface ExportDirectoryStatus {
    data object NotSelected : ExportDirectoryStatus

    data class Ready(val uri: Uri) : ExportDirectoryStatus

    data class Revoked(val uri: Uri) : ExportDirectoryStatus
}

sealed interface ExportDirectorySelectionResult {
    data class Success(val status: ExportDirectoryStatus.Ready) : ExportDirectorySelectionResult

    data class Failure(val message: String) : ExportDirectorySelectionResult
}

interface ExportDirectoryPermissions {
    fun takePersistable(context: Context, uri: Uri)

    fun hasPersisted(context: Context, uri: Uri): Boolean
}

object AndroidExportDirectoryPermissions : ExportDirectoryPermissions {
    override fun takePersistable(context: Context, uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    }

    override fun hasPersisted(context: Context, uri: Uri): Boolean =
        context.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == uri && permission.isReadPermission && permission.isWritePermission
        }
}

class DownloadExportStore(
    private val context: Context,
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    ),
    private val permissions: ExportDirectoryPermissions = AndroidExportDirectoryPermissions,
) {
    fun selectTree(uri: Uri): ExportDirectorySelectionResult {
        return try {
            permissions.takePersistable(context, uri)
            if (!permissions.hasPersisted(context, uri)) {
                ExportDirectorySelectionResult.Failure("导出目录未获得持久读写权限")
            } else {
                preferences.edit().putString(KEY_TREE_URI, uri.toString()).apply()
                ExportDirectorySelectionResult.Success(ExportDirectoryStatus.Ready(uri))
            }
        } catch (error: Exception) {
            ExportDirectorySelectionResult.Failure(
                error.message?.takeIf { it.isNotBlank() }?.let { "无法保存导出目录授权：$it" }
                    ?: "无法保存导出目录授权",
            )
        }
    }

    fun status(): ExportDirectoryStatus = status(context)

    fun status(context: Context): ExportDirectoryStatus {
        val stored = preferences.getString(KEY_TREE_URI, null)?.takeIf { it.isNotBlank() }
            ?: return ExportDirectoryStatus.NotSelected
        val uri = runCatching { Uri.parse(stored) }.getOrNull() ?: return ExportDirectoryStatus.NotSelected
        val persisted = runCatching { permissions.hasPersisted(context, uri) }.getOrDefault(false)
        return if (persisted) ExportDirectoryStatus.Ready(uri) else ExportDirectoryStatus.Revoked(uri)
    }

    fun clear() {
        preferences.edit().remove(KEY_TREE_URI).apply()
    }

    companion object {
        const val PREFERENCES_NAME = "download_export"
        private const val KEY_TREE_URI = "tree_uri"
    }
}
