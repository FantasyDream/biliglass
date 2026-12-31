package dev.biliglass.designsystem.theme

import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap as instantSpec
import androidx.compose.animation.core.TweenSpec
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
        motionSpring(1f, 0.21f, visibilityThreshold, bounceless)

    fun <T> release(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.96f, 0.39f, visibilityThreshold, bounceless)

    fun <T> snap(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.91f, 0.42f, visibilityThreshold, bounceless)

    /** Positional changes must not spring across the screen in reduced motion mode. */
    fun <T> selection(): FiniteAnimationSpec<T> = if (reduceMotion) instantSpec() else snap()

    fun <T> morph(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.94f, 0.45f, visibilityThreshold, bounceless)

    fun <T> page(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.42f, visibilityThreshold, bounceless)

    fun <T> settle(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.4f, visibilityThreshold, bounceless)

    fun <T> present(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(0.95f, 0.43f, visibilityThreshold, bounceless)

    fun <T> dismiss(visibilityThreshold: T? = null): SpringSpec<T> =
        motionSpring(1f, 0.34f, visibilityThreshold, bounceless)

    fun <T> fadeIn(): TweenSpec<T> =
        tween(durationMillis = if (instant) 0 else if (reduceMotion) 110 else 200, easing = LinearOutSlowInEasing)

    fun <T> fadeOut(): TweenSpec<T> =
        tween(durationMillis = if (instant) 0 else if (reduceMotion) 90 else 155, easing = FastOutLinearInEasing)
}

val LocalMotionConfig = staticCompositionLocalOf { MotionConfig() }

/**
 * Springs given as damping and response (seconds per oscillation), adapted from Oolong.
 */
object Motion {
    private val normal = MotionConfig()
    private val reduced = MotionConfig(MotionMode.ReduceMotion)
    private val config get() = if (bounceless) reduced else normal

    fun <T> press(visibilityThreshold: T? = null): SpringSpec<T> = config.press(visibilityThreshold)
    fun <T> release(visibilityThreshold: T? = null): SpringSpec<T> = config.release(visibilityThreshold)
    fun <T> snap(visibilityThreshold: T? = null): SpringSpec<T> = config.snap(visibilityThreshold)
    fun <T> morph(visibilityThreshold: T? = null): SpringSpec<T> = config.morph(visibilityThreshold)
    fun <T> page(visibilityThreshold: T? = null): SpringSpec<T> = config.page(visibilityThreshold)
    fun <T> settle(visibilityThreshold: T? = null): SpringSpec<T> = config.settle(visibilityThreshold)
    fun <T> present(visibilityThreshold: T? = null): SpringSpec<T> = config.present(visibilityThreshold)
    fun <T> dismiss(visibilityThreshold: T? = null): SpringSpec<T> = config.dismiss(visibilityThreshold)
    fun <T> pop(visibilityThreshold: T? = null): SpringSpec<T> = motionSpring(0.82f, 0.41f, visibilityThreshold)

    fun <T> fadeIn(): TweenSpec<T> = config.fadeIn()
    fun <T> fadeOut(): TweenSpec<T> = config.fadeOut()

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
