package dev.biliglass.platform.android

import android.annotation.SuppressLint
import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.biliglass.MainActivity
import dev.biliglass.R
import dev.biliglass.data.message.MessageNotificationPolicy
import dev.biliglass.data.message.MessageNotificationSettings
import dev.biliglass.data.message.MessageUnreadBadge
import dev.biliglass.data.message.MessageUnreadCenter

/**
 * Posts local notifications when a synced unread snapshot grows. The first sync after an account
 * baseline only records existing unread counts; later polls notify actual deltas.
 */
object MessageNotificationCenter {
    private const val NOTIFICATION_ID = 2101
    private const val CHANNEL_PREFIX = "biliglass_messages"

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var settingsProvider: () -> MessageNotificationSettings = { MessageNotificationSettings() }

    private var baselineAccountId: Long? = null
    private var baselineEpoch: Long = -1L
    private var armed = false

    fun initialize(
        context: Context,
        settings: () -> MessageNotificationSettings,
    ) {
        appContext = context.applicationContext
        settingsProvider = settings
        baselineAccountId = null
        baselineEpoch = -1L
        armed = false
        MessageUnreadCenter.onPublished = { previous, next, baselineOnly ->
            handlePublished(previous, next, baselineOnly)
        }
    }

    fun resetForTests() {
        appContext = null
        settingsProvider = { MessageNotificationSettings() }
        baselineAccountId = null
        baselineEpoch = -1L
        armed = false
        MessageUnreadCenter.onPublished = null
    }

    private fun handlePublished(
        previous: MessageUnreadBadge,
        next: MessageUnreadBadge,
        baselineOnly: Boolean,
    ) {
        val context = appContext ?: return
        val manager = NotificationManagerCompat.from(context)
        val accountId = next.accountId
        if (accountId == null) {
            baselineAccountId = null
            baselineEpoch = -1L
            armed = false
            runCatching { manager.cancel(NOTIFICATION_ID) }
            return
        }
        if (baselineOnly || accountId != baselineAccountId || next.epoch != baselineEpoch) {
            baselineAccountId = accountId
            baselineEpoch = next.epoch
            armed = false
            if (baselineOnly) runCatching { manager.cancel(NOTIFICATION_ID) }
            return
        }
        if (!armed) {
            armed = true
            return
        }
        val settings = settingsProvider()
        val deltas = MessageNotificationPolicy.changedKinds(previous, next, settings)
        if (deltas.isEmpty()) return
        if (!canPostNotifications(context)) return
        post(context, manager, MessageNotificationPolicy.summary(deltas), settings)
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    @SuppressLint("MissingPermission")
    private fun post(
        context: Context,
        manager: NotificationManagerCompat,
        summary: String,
        settings: MessageNotificationSettings,
    ) {
        val channelId = ensureChannel(context, settings)
        val open = PendingIntent.getActivity(
            context,
            1,
            Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://message")).apply {
                setClass(context, MainActivity::class.java)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val silent = !settings.soundEnabled && !settings.vibrationEnabled
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(summary)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setWhen(System.currentTimeMillis())
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setSilent(silent)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun ensureChannel(context: Context, settings: MessageNotificationSettings): String {
        val key = "s${if (settings.soundEnabled) 1 else 0}v${if (settings.vibrationEnabled) 1 else 0}"
        val channelId = "${CHANNEL_PREFIX}_$key"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return channelId
            val existing = manager.getNotificationChannel(channelId)
            if (existing == null) {
                val channel = NotificationChannel(
                    channelId,
                    "消息提醒",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = "回复、@、点赞、系统通知与私信提醒"
                    setShowBadge(true)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
                    if (settings.soundEnabled) {
                        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                        setSound(
                            sound,
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build(),
                        )
                    } else {
                        setSound(null, null)
                    }
                    enableVibration(settings.vibrationEnabled)
                    if (settings.vibrationEnabled) vibrationPattern = longArrayOf(0L, 180L)
                }
                manager.createNotificationChannel(channel)
            }
        }
        return channelId
    }
}
