package dev.biliglass.feature.video.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.res.Configuration
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Rational
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

internal fun pipAspectMilli(aspect: Float): Int =
    if (!aspect.isFinite() || aspect <= 0f) 1778 else (aspect * 1000f).toInt().coerceIn(419, 2390)

object PictureInPictureController {
    @Volatile
    private var lastEnterActivity: Activity? = null
    @Volatile
    private var lastEnterAtMs: Long = 0L

    fun isSupported(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    fun enter(activity: Activity, aspect: Float = 16f / 9f): Boolean {
        if (!isSupported(activity)) return false
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(pipAspectMilli(aspect), 1000))
            .build()
        return runCatching { activity.enterPictureInPictureMode(params) }.getOrDefault(false).also { entered ->
            if (entered) {
                lastEnterActivity = activity
                lastEnterAtMs = SystemClock.uptimeMillis()
            }
        }
    }

    fun setAutoEnterEnabled(activity: Activity, enabled: Boolean, aspect: Float = 16f / 9f) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isSupported(activity)) {
            val params = PictureInPictureParams.Builder()
                .setAspectRatio(Rational(pipAspectMilli(aspect), 1000))
                .setAutoEnterEnabled(enabled)
                .build()
            runCatching { activity.setPictureInPictureParams(params) }
        }
    }

    fun inPictureInPicture(activity: Activity): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity.isInPictureInPictureMode

    fun isEnteringPictureInPicture(activity: Activity): Boolean =
        inPictureInPicture(activity) ||
            (lastEnterActivity === activity && SystemClock.uptimeMillis() - lastEnterAtMs < 800L)

    fun isLandscape(activity: Activity?): Boolean =
        activity?.resources?.configuration?.orientation == Configuration.ORIENTATION_LANDSCAPE

    fun toggleOrientation(activity: Activity) {
        activity.requestedOrientation = if (isLandscape(activity)) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    /** Requests a landscape initial orientation without entering fullscreen or hiding bars. */
    fun applyInitialLandscape(activity: Activity) {
        if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    /** Restores the activity default orientation when leaving the detail page. */
    fun resetOrientation(activity: Activity) {
        if (activity.requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun applyFullscreen(
        activity: Activity,
        fullscreen: Boolean,
        landscape: Boolean = true,
        mode: String = "auto",
    ) {
        val metrics = activity.resources.displayMetrics
        activity.requestedOrientation = if (fullscreen) {
            fullscreenOrientation(mode, landscape, metrics.widthPixels, metrics.heightPixels)
        } else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
        if (fullscreen) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

internal fun fullscreenOrientation(mode: String, landscape: Boolean, width: Int, height: Int): Int {
    val portrait = ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    val horizontal = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    return when (mode) {
        "none" -> ActivityInfo.SCREEN_ORIENTATION_LOCKED
        "gravity" -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        "vertical" -> portrait
        "horizontal" -> horizontal
        "ratio" -> if (!landscape || maxOf(width, height) < minOf(width, height) * 1.2f) portrait else horizontal
        else -> if (landscape) horizontal else portrait
    }
}
