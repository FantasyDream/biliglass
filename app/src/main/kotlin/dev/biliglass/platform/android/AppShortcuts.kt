package dev.biliglass.platform.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import dev.biliglass.MainActivity
import dev.biliglass.R

enum class AppShortcutTarget(val id: String, val label: String, val deepLink: String) {
    Search("biliglass.pinned.search", "搜索", "bilibili://search"),
    History("biliglass.pinned.history", "历史记录", "bilibili://history"),
    Favorites("biliglass.pinned.favorites", "收藏夹", "bilibili://favorites"),
}

sealed interface PinShortcutResult {
    data object Requested : PinShortcutResult
    data object Unsupported : PinShortcutResult
    data class Failed(val message: String) : PinShortcutResult
}

/** Pins launcher shortcuts on API 26+ using the platform prompt; never fails the caller. */
object AppShortcuts {
    fun isSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            runCatching { ShortcutManagerCompat.isRequestPinShortcutSupported(context) }.getOrDefault(false)

    fun requestPin(context: Context, target: AppShortcutTarget): PinShortcutResult {
        if (!isSupported(context)) return PinShortcutResult.Unsupported
        return runCatching {
            val shortcut = ShortcutInfoCompat.Builder(context, target.id)
                .setShortLabel(target.label)
                .setLongLabel(target.label)
                .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
                .setIntent(shortcutIntent(context, target))
                .build()
            if (ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)) {
                PinShortcutResult.Requested
            } else {
                PinShortcutResult.Unsupported
            }
        }.getOrElse { error ->
            PinShortcutResult.Failed(error.message?.takeIf { it.isNotBlank() } ?: "无法添加到桌面")
        }
    }

    fun shortcutIntent(context: Context, target: AppShortcutTarget): Intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(target.deepLink)).apply {
            setClass(context, MainActivity::class.java)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }

    fun messageFor(result: PinShortcutResult, target: AppShortcutTarget): String = when (result) {
        PinShortcutResult.Requested -> "已请求将“${target.label}”添加到桌面"
        PinShortcutResult.Unsupported -> "当前桌面启动器不支持添加快捷方式"
        is PinShortcutResult.Failed -> "添加失败：${result.message}"
    }
}
