package dev.biliglass.designsystem.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape

/**
 * Floating chrome container backed by the same [floatingGlass] material used by top bars and
 * floating controls, keeping optics, tint, rim highlight, blur tier and solid fallback uniform
 * across top and bottom navigation surfaces.
 */
@Composable
fun TranslucentSurface(
    shape: Shape,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    pressable: Boolean = false,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier.floatingGlass(
            shape = shape,
            barButton = false,
            pressable = pressable,
            alpha = alpha,
        ),
    ) {
        content()
    }
}
