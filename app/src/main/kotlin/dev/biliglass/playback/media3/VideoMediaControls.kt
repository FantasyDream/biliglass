package dev.biliglass.playback.media3

import android.app.Notification
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.MediaSession
import androidx.media3.ui.DefaultMediaDescriptionAdapter
import androidx.media3.ui.PlayerNotificationManager
import dev.biliglass.MainActivity
import dev.biliglass.platform.android.NotificationChannels
import java.io.File

internal fun normalizePlaybackArtworkUri(raw: String?): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    val normalized = when {
        trimmed.startsWith("//") -> "https:$trimmed"
        trimmed.startsWith("/") -> return File(trimmed).toURI().toString()
        trimmed.startsWith("http://", ignoreCase = true) -> "https://" + trimmed.substring(7)
        else -> trimmed
    }
    val uri = runCatching { java.net.URI(normalized) }.getOrNull() ?: return null
    return when (uri.scheme?.lowercase()) {
        "https", "content" -> normalized.takeUnless { uri.host.isNullOrEmpty() }
        "file" -> normalized.takeIf { uri.path?.startsWith("/") == true }
        else -> null
    }
}

internal fun videoMetadata(
    title: String,
    author: String? = null,
    artworkUri: String? = null,
): MediaMetadata = MediaMetadata.Builder().apply {
    setTitle(title.ifBlank { "BiliGlass" })
    setArtist(author?.takeIf { it.isNotBlank() })
    normalizePlaybackArtworkUri(artworkUri)?.let { setArtworkUri(Uri.parse(it)) }
    setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
}.build()

internal fun playbackActivity(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

@OptIn(markerClass = [UnstableApi::class])
internal fun playbackArtworkLoader(context: Context): CacheBitmapLoader {
    val http = DefaultHttpDataSource.Factory()
        .setDefaultRequestProperties(mapOf("Referer" to "https://www.bilibili.com/"))
    return CacheBitmapLoader(
        DataSourceBitmapLoader.Builder(context)
            .setDataSourceFactory(DefaultDataSource.Factory(context, http))
            .setMaximumOutputDimension(512)
            .build(),
    )
}

internal const val VIDEO_NOTIFICATION_ID = 1002

/** Only the visible detail owns the system controls, even while two NavEntries are composed. */
@OptIn(markerClass = [UnstableApi::class])
internal class VideoMediaControls(private val context: Application) {
    private var session: MediaSession? = null
    private var notification: PlayerNotificationManager? = null

    internal var postedNotification: Notification? = null
        private set
    internal var keepAliveRequested = false
        private set

    @MainThread
    fun keepAlive() {
        if (session == null || keepAliveRequested) return
        keepAliveRequested = true
        try {
            ContextCompat.startForegroundService(context, Intent(context, VideoKeepAliveService::class.java))
        } catch (_: IllegalStateException) {
            // Android can deny a late foreground service start. Leave the active player untouched.
            keepAliveRequested = false
        } catch (_: SecurityException) {
            keepAliveRequested = false
        }
    }

    @MainThread
    fun endKeepAlive() {
        if (!keepAliveRequested) return
        keepAliveRequested = false
        context.stopService(Intent(context, VideoKeepAliveService::class.java))
    }

    @MainThread
    fun attach(player: Player) {
        val previous = session?.player
        if (previous === player) return
        if (previous != null) {
            previous.pause()
            detach(previous)
        }
        val activity = playbackActivity(context)
        val current = MediaSession.Builder(context, player)
            .setId("video-detail")
            .setBitmapLoader(playbackArtworkLoader(context))
            .setSessionActivity(activity)
            .build()
        session = current
        notification = PlayerNotificationManager.Builder(context, VIDEO_NOTIFICATION_ID, NotificationChannels.PLAYBACK_CHANNEL_ID)
            .setNotificationListener(object : PlayerNotificationManager.NotificationListener {
                override fun onNotificationPosted(notificationId: Int, notification: Notification, ongoing: Boolean) {
                    if (session === current) postedNotification = notification
                }

                override fun onNotificationCancelled(notificationId: Int, dismissedByUser: Boolean) {
                    if (session === current) {
                        postedNotification = null
                        endKeepAlive()
                    }
                }
            })
            .setMediaDescriptionAdapter(object : PlayerNotificationManager.MediaDescriptionAdapter
                by DefaultMediaDescriptionAdapter(activity) {
                override fun getCurrentLargeIcon(
                    player: Player,
                    callback: PlayerNotificationManager.BitmapCallback,
                ): Bitmap? {
                    // The default adapter only reads embedded bytes. Reuse the session's cached URI load.
                    val artwork = current.bitmapLoader.loadBitmapFromMetadata(player.mediaMetadata) ?: return null
                    if (artwork.isDone) return runCatching { artwork.get() }.getOrNull()
                    artwork.addListener({
                        if (session === current) {
                            runCatching { artwork.get() }.getOrNull()?.let(callback::onBitmap)
                        }
                    }, ContextCompat.getMainExecutor(context))
                    return null
                }
            })
            .build().apply {
                setMediaSessionToken(current.platformToken)
                setUseNextAction(false)
                setUsePreviousAction(false)
                setUseRewindActionInCompactView(true)
                setUseFastForwardActionInCompactView(true)
                setPlayer(player)
            }
    }

    @MainThread
    fun detach(player: Player) {
        if (session?.player !== player) return
        endKeepAlive()
        postedNotification = null
        notification?.setPlayer(null)
        notification = null
        session?.release()
        session = null
    }
}
