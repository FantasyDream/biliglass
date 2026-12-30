package dev.biliglass.media

import android.content.Context
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import okio.Path.Companion.toOkioPath

/** The app's single Coil image loader: bounded memory/disk caches and no crossfade. */
object AppImageLoader {
    @Volatile
    private var instance: ImageLoader? = null
    @Volatile
    private var imageDiskLimitBytes: Long = 256L * 1024 * 1024

    fun configureCacheLimitMb(totalLimitMb: Int) {
        val safeTotal = totalLimitMb.coerceIn(64, 8192)
        imageDiskLimitBytes = (safeTotal / 2L).coerceIn(32L, 4096L) * 1024L * 1024L
    }

    fun get(context: Context): ImageLoader = instance ?: synchronized(this) {
        instance ?: create(context.applicationContext).also { instance = it }
    }

    fun create(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory())
        }
        .memoryCache {
            MemoryCache.Builder()
                .maxSizePercent(context, 0.25)
                .build()
        }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                .maxSizeBytes(imageDiskLimitBytes)
                .build()
        }
        .crossfade(false)
        .build()
}
