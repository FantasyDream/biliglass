package dev.biliglass.designsystem.theme

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap as animSnap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.PI

/** Priority order: SystemAnimationsOff > ReduceMotion > Normal. */
enum class MotionMode { Normal, ReduceMotion, SystemAnimationsOff }

@Immutable
data class MotionConfig(
    val mode: MotionMode = MotionMode.Normal,
) {
    val reduceMotion: Boolean get() = mode != MotionMode.Normal
    val bounceless: Boolean get() = mode != MotionMode.Normal
    val instant: Boolean get() = mode == MotionMode.SystemAnimationsOff

    fun <T> press(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.2f, visibilityThreshold, bounceless)

    fun <T> release(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.9f, 0.35f, visibilityThreshold, bounceless)

    fun <T> snap(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.82f, 0.35f, visibilityThreshold, bounceless)

    fun <T> morph(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.85f, 0.4f, visibilityThreshold, bounceless)

    fun <T> page(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.35f, visibilityThreshold, bounceless)

    fun <T> settle(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.4f, visibilityThreshold, bounceless)

    fun <T> present(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.9f, 0.3f, visibilityThreshold, bounceless)

    fun <T> dismiss(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.3f, visibilityThreshold, bounceless)

    fun <T> fadeIn(): TweenSpec<T> =
        tween(durationMillis = if (instant) 0 else 120, easing = LinearOutSlowInEasing)

    fun <T> fadeOut(): TweenSpec<T> =
        tween(durationMillis = if (instant) 0 else 100, easing = FastOutLinearInEasing)
}

val LocalMotionConfig = staticCompositionLocalOf { MotionConfig() }

/**
 * Springs given as damping and response (seconds per oscillation), adapted from Oolong.
 */
object Motion {
    fun <T> press(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(1f, 0.2f, visibilityThreshold)
    fun <T> release(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(0.9f, 0.35f, visibilityThreshold)
    fun <T> snap(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(0.82f, 0.35f, visibilityThreshold)
    fun <T> morph(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(0.85f, 0.4f, visibilityThreshold)
    fun <T> page(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(1f, 0.35f, visibilityThreshold)
    fun <T> pop(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(0.55f, 0.35f, visibilityThreshold)
    fun <T> settle(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(1f, 0.4f, visibilityThreshold)
    fun <T> present(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(0.9f, 0.3f, visibilityThreshold)
    fun <T> dismiss(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(1f, 0.3f, visibilityThreshold)

    fun <T> fadeIn(): TweenSpec<T> = tween(durationMillis = 120, easing = LinearOutSlowInEasing)
    fun <T> fadeOut(): TweenSpec<T> = tween(durationMillis = 100, easing = FastOutLinearInEasing)

    const val ProgressThreshold = 0.001f

    @Volatile
    var bounceless: Boolean = false
}

val LocalReduceMotion = staticCompositionLocalOf { false }

private fun <T> motionSpring(
    damping: Float,
    response: Float,
    visibilityThreshold: T?,
    bounceless: Boolean = Motion.bounceless,
): SpringSpec<T> {
    val omega = 2 * PI.toFloat() / response
    val ratio = if (bounceless) maxOf(damping, 1f) else damping
    return spring(dampingRatio = ratio, stiffness = omega * omega, visibilityThreshold = visibilityThreshold)
}
