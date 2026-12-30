package dev.biliglass.playback.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/** Process-wide bounded media cache. One SimpleCache instance owns the directory per process. */
@OptIn(markerClass = [UnstableApi::class])
object MediaCacheController {
    const val DEFAULT_MAX_BYTES: Long = 512L * 1024L * 1024L
    private const val LEGACY_CACHE_DIR = "media3-cache"
    private const val CACHE_DIR = "media3-cache-v2"
    @Volatile
    private var configuredMaxBytes: Long = DEFAULT_MAX_BYTES

    @Volatile
    private var instance: Cache? = null

    fun cache(context: Context): Cache {
        instance?.let { return it }
        return synchronized(this) {
            instance ?: run {
                val appContext = context.applicationContext
                runCatching { File(appContext.cacheDir, LEGACY_CACHE_DIR).deleteRecursively() }
                SimpleCache(
                    File(appContext.cacheDir, CACHE_DIR),
                    LeastRecentlyUsedCacheEvictor(configuredMaxBytes),
                    StandaloneDatabaseProvider(appContext),
                ).also { instance = it }
            }
        }
    }

    fun configureCacheLimitMb(limitMb: Int) {
        val safe = limitMb.coerceIn(64, 8192)
        configuredMaxBytes = safe.toLong() * 1024L * 1024L
    }

    fun wrap(context: Context, upstream: DataSource.Factory): DataSource.Factory {
        val cache = cache(context)
        return CacheDataSource.Factory()
            .setCache(cache)
            .setCacheWriteDataSinkFactory(
                CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(5L * 1024L * 1024L),
            )
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    /** Test hook; production never calls this while a player is active. */
    fun resetForTests() {
        synchronized(this) {
            runCatching { (instance as? SimpleCache)?.release() }
            instance = null
        }
    }
}
