package dev.biliglass.designsystem.glass

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.util.lerp

/**
 * How floating chrome (bars, pills) is rendered. Every tier lays out identically; only the
 * material behind the chrome changes.
 */
enum class GlassTier {
    /** Refraction, blur and highlights. Needs RuntimeShader. */
    Glass,

    /** Backdrop blur without refraction. Needs RenderEffect. */
    Blur,

    /** Opaque colour, no backdrop sampling. */
    Solid;

    companion object {
        fun forApi(api: Int): GlassTier = when {
            api >= Build.VERSION_CODES.TIRAMISU -> Glass
            api >= Build.VERSION_CODES.S -> Blur
            else -> Solid
        }

        fun forDevice(): GlassTier = forApi(Build.VERSION.SDK_INT)
    }
}

/** The tiers a device at [api] can draw, best first. */
fun GlassTier.Companion.availableAt(api: Int): List<GlassTier> =
    GlassTier.entries.drop(GlassTier.entries.indexOf(forApi(api)))

val GlassTier.Companion.available: List<GlassTier>
    get() = availableAt(Build.VERSION.SDK_INT)

const val DefaultGlassClarity = 0.5f

/** Immutable glass input resolved from API capability and user preference. */
@Immutable
data class GlassOptions(
    val preferredTier: GlassTier? = null,
    val clarity: Float = DefaultGlassClarity,
    val reduceTransparency: Boolean = false,
) {
    /** Resolves the tier this device can actually draw, never above its API capability. */
    fun resolve(api: Int = Build.VERSION.SDK_INT): GlassTier {
        val capability = GlassTier.forApi(api)
        val wanted = when {
            reduceTransparency -> GlassTier.Solid
            preferredTier != null -> preferredTier
            else -> capability
        }
        return maxOf(wanted, capability)
    }

    val frost: Float get() = frostAt(clarity)
}

/** Forces a tier, for previews and screenshot tests. */
val LocalGlassTier = staticCompositionLocalOf<GlassTier?> { null }

val LocalGlassOptions = staticCompositionLocalOf { GlassOptions() }

@Composable
fun ProvideGlassOptions(options: GlassOptions, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalGlassOptions provides options, content = content)
}

/** The material chosen for chrome, as far as the device draws it. */
@Composable
fun chosenGlassTier(): GlassTier = LocalGlassOptions.current.resolve()

@Composable
fun currentGlassTier(): GlassTier = LocalGlassTier.current ?: chosenGlassTier()

/** How much more than at [DefaultGlassClarity] glass blurs and tints: 1 there, more towards frosted. */
@Composable
fun glassFrost(): Float = frostAt(LocalGlassOptions.current.clarity)

fun frostAt(clarity: Float): Float {
    val c = clarity.coerceIn(0f, 1f)
    return if (c < DefaultGlassClarity) {
        lerp(MostFrost, 1f, c / DefaultGlassClarity)
    } else {
        lerp(1f, LeastFrost, (c - DefaultGlassClarity) / (1f - DefaultGlassClarity))
    }
}

private const val MostFrost = 2f
private const val LeastFrost = 0.25f
