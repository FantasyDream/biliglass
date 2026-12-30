package dev.biliglass.platform.android

import android.content.Context
import android.graphics.Typeface
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.biliglass.data.settings.FontLibrary
import java.io.File

/** Loads an imported font from the app-private font directory; invalid names fall back safely. */
object CustomFont {
    private val cachedFamilies = HashMap<String, CachedFamily>()
    private val cacheLock = Any()

    private data class CachedFamily(val stamp: String, val family: FontFamily?)

    fun resolveFile(context: Context, name: String?): File? =
        FontLibrary(File(context.filesDir, "fonts")).resolve(name)

    fun loadFamily(context: Context, name: String?): FontFamily? {
        val file = resolveFile(context, name) ?: return null
        val stamp = "${file.absolutePath}:${file.lastModified()}:${file.length()}"
        synchronized(cacheLock) {
            cachedFamilies[file.absolutePath]?.takeIf { it.stamp == stamp }?.let { return it.family }
        }
        val loadable = runCatching { Typeface.createFromFile(file) != null }.getOrDefault(false)
        val family = if (loadable) {
            runCatching { FontFamily(Font(file = file, weight = FontWeight.Normal)) }.getOrNull()
        } else {
            null
        }
        synchronized(cacheLock) {
            if (cachedFamilies.size > 16) cachedFamilies.clear()
            cachedFamilies[file.absolutePath] = CachedFamily(stamp, family)
        }
        return family
    }
}
