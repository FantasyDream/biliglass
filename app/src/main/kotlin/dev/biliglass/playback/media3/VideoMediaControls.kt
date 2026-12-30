package dev.biliglass.playback.media3

import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.MainThread
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.ui.DefaultMediaDescriptionAdapter
import androidx.media3.ui.PlayerNotificationManager
import dev.biliglass.MainActivity
import dev.biliglass.platform.android.NotificationChannels

internal fun videoMetadata(title: String, author: String? = null): MediaMetadata =
    MediaMetadata.Builder()
        .setTitle(title.ifBlank { "BiliGlass" })
        .setArtist(author?.takeIf { it.isNotBlank() })
        .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO)
        .build()

internal fun playbackActivity(context: Context): PendingIntent = PendingIntent.getActivity(
    context,
    0,
    Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
)

private const val NOTIFICATION_ID = 1002

/** Only the visible detail owns the system controls, even while two NavEntries are composed. */
@OptIn(markerClass = [UnstableApi::class])
internal class VideoMediaControls(private val context: Application) {
    private var session: MediaSession? = null
    private var notification: PlayerNotificationManager? = null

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
            .setSessionActivity(activity)
            .build()
        session = current
        notification = PlayerNotificationManager.Builder(context, NOTIFICATION_ID, NotificationChannels.PLAYBACK_CHANNEL_ID)
            .setMediaDescriptionAdapter(DefaultMediaDescriptionAdapter(activity))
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
        notification?.setPlayer(null)
        notification = null
        session?.release()
        session = null
    }
}
