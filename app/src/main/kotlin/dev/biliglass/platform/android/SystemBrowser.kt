package dev.biliglass.platform.android

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/** Opens external links through the system browser without crashing on missing handlers. */
object SystemBrowser {
    private val blockedSchemes = setOf("javascript", "file", "content", "view-source", "data", "blob")

    fun open(context: Context, rawUrl: String?): Boolean {
        val target = rawUrl?.trim().orEmpty()
        if (target.isEmpty()) return false
        val uri = runCatching { Uri.parse(target) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme.isEmpty() || scheme in blockedSchemes) return false
        val baseIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            if (scheme == "http" || scheme == "https") {
                openWeb(context, baseIntent)
            } else {
                context.startActivity(baseIntent)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun openWeb(context: Context, baseIntent: Intent): Boolean {
        val components = context.packageManager
            .queryIntentActivities(baseIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .mapNotNull { resolveInfo ->
                val activityInfo = resolveInfo.activityInfo ?: return@mapNotNull null
                if (activityInfo.packageName == context.packageName) return@mapNotNull null
                ComponentName(activityInfo.packageName, activityInfo.name)
            }
            .distinct()
        if (components.isEmpty()) return false
        if (components.size == 1) {
            context.startActivity(Intent(baseIntent).setComponent(components.first()))
            return true
        }
        val candidates = components.map { Intent(baseIntent).setComponent(it) }
        val chooser = Intent.createChooser(candidates.first(), null).apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, candidates.drop(1).toTypedArray())
            if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
        return true
    }
}
