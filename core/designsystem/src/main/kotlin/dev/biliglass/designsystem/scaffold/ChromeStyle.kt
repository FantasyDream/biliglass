package dev.biliglass.designsystem.scaffold

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf

/** How the app's bars are laid out: floating glass capsules, or classic bands. */
enum class ChromeStyle { Floating, Classic }

val LocalChromeStyle = compositionLocalOf { ChromeStyle.Floating }

@Composable
fun ProvideChromeStyle(style: ChromeStyle = ChromeStyle.Floating, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalChromeStyle provides style, content = content)
}

internal val LocalOnClassicBar = staticCompositionLocalOf { false }
