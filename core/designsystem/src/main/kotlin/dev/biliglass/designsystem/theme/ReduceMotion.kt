package dev.biliglass.designsystem.theme

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Whether motion is reduced by setting or the system's animator duration scale. */
@Composable
fun rememberReduceMotion(setting: Boolean = false): Boolean {
    return rememberMotionMode(setting) != MotionMode.Normal
}

/** Resolves motion mode with priority: SystemAnimationsOff > ReduceMotion > Normal. */
@Composable
fun rememberMotionMode(setting: Boolean = false): MotionMode {
    val context = LocalContext.current.applicationContext
    val off = remember { mutableStateOf(animationsOff(context)) }
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                off.value = animationsOff(context)
            }
        }
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        context.contentResolver.registerContentObserver(uri, false, observer)
        off.value = animationsOff(context)
        onDispose { context.contentResolver.unregisterContentObserver(observer) }
    }
    return resolveMotionMode(systemAnimationsOff = off.value, userReduceMotion = setting)
}

internal fun resolveMotionMode(systemAnimationsOff: Boolean, userReduceMotion: Boolean): MotionMode = when {
    systemAnimationsOff -> MotionMode.SystemAnimationsOff
    userReduceMotion -> MotionMode.ReduceMotion
    else -> MotionMode.Normal
}

private fun animationsOff(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
