package dev.biliglass.playback.media3

import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.biliglass.BiliGlassApp
import dev.biliglass.platform.android.NotificationChannels

/**
 * Keeps a visible detail's existing player alive while the activity is stopped. The detail
 * retains the audio focus, session and timeline. Queue playback has its own PlaybackService.
 */
class VideoKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val controls = (application as BiliGlassApp).videoMediaControls
        val notification = controls.postedNotification ?: NotificationCompat.Builder(
            this, NotificationChannels.PLAYBACK_CHANNEL_ID,
        ).setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("BiliGlass 后台播放")
            .setContentIntent(playbackActivity(this))
            .setSilent(true)
            .build()
        startForeground(VIDEO_NOTIFICATION_ID, notification)
        if (!controls.keepAliveRequested) stopSelf(startId)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // PlayerNotificationManager still owns this same notification when the UI returns.
        val controls = (application as BiliGlassApp).videoMediaControls
        stopForeground(if (controls.postedNotification != null) STOP_FOREGROUND_DETACH else STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
