package dev.biliglass.designsystem.glass

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import dev.biliglass.designsystem.theme.ExtendedTheme
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

internal object WallpaperKey

/** Below the scaffold content, which is captured at the default zIndex of 0. */
internal const val WallpaperZIndex = -1f

/** Above the scaffold content, for chrome that glass drawn over it should see. */
internal const val LensTargetZIndex = 1f

/**
 * What floating chrome samples: the sources in [state] keyed [key], plus the translucent theme's
 * wallpaper if it is in the same state. A null key takes every source.
 */
@Immutable
class GlassSource(val state: HazeState, val key: Any? = null) {
    val input: HazeInput.Sources = if (key == null) {
        HazeInput.Sources(state)
    } else {
        HazeInput.Sources(state, HazeSourceSelection.Behind.where { it.key === key || it.key === WallpaperKey })
    }

    /**
     * [input] without chrome marked with [lensTarget], for the material of such chrome. Haze leaves
     * out the source a material is drawn inside only once it has found it among its ancestors.
     */
    val belowLensTargets: HazeInput.Sources = HazeInput.Sources(
        state,
        HazeSourceSelection.Behind.where { (key == null || it.key === key || it.key === WallpaperKey) && it.zIndex < LensTargetZIndex },
    )
}

/** The content that floating chrome samples, provided by the enclosing scaffold. */
val LocalGlassSource = staticCompositionLocalOf<GlassSource?> { null }

/** The state the translucent theme's wallpaper is captured in, once under every page. */
val LocalWallpaperGlass = staticCompositionLocalOf<HazeState?> { null }

fun Modifier.wallpaperGlassSource(state: HazeState): Modifier =
    hazeSource(state, zIndex = WallpaperZIndex, key = WallpaperKey)

@Composable
internal fun currentGlassSource(): GlassSource? =
    LocalGlassSource.current ?: LocalWallpaperGlass.current?.let { remember(it) { GlassSource(it, WallpaperKey) } }

/**
 * Lets glass drawn above this chrome see it along with the content behind it.
 */
@Composable
fun Modifier.lensTarget(): Modifier {
    val source = currentGlassSource()
    if (source == null || currentGlassTier() != GlassTier.Glass) return this
    return hazeSource(source.state, zIndex = LensTargetZIndex, key = source.key)
}

/**
 * Glass follows the light/dark appearance of [LocalConfiguration], but the app picks its own
 * theme independently of the system. Host glass in a configuration that matches the app theme.
 */
@Composable
fun ProvideGlassAppearance(content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val night = ExtendedTheme.colors.isNightMode
    val adjusted = remember(configuration, night) {
        Configuration(configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (night) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
    }
    CompositionLocalProvider(LocalConfiguration provides adjusted, content = content)
}
