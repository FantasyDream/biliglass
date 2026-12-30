package dev.biliglass.platform.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider

/** Creates the Media3 playback channel up front so it has a localized name and stable behavior. */
@OptIn(markerClass = [UnstableApi::class])
object NotificationChannels {
    const val PLAYBACK_CHANNEL_ID = DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID

    fun ensureDefaults(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            PLAYBACK_CHANNEL_ID,
            "媒体播放",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "后台播放控制与媒体键"
            setShowBadge(false)
            setSound(null, null)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }
}
