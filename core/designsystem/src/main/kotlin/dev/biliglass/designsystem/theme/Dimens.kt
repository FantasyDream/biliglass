package dev.biliglass.designsystem.theme

import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** Corner radii. Nested corners take the outer radius minus the inset. */
object Radius {
    val xs = 6.dp
    val sm = 10.dp
    val md = 16.dp
    val lg = 22.dp
    val xl = 28.dp
}

/** The corner shapes for [Radius], all smooth. */
object Corners {
    val xs: Shape = SmoothCornerShape(Radius.xs)
    val sm: Shape = SmoothCornerShape(Radius.sm)
    val md: Shape = SmoothCornerShape(Radius.md)
    val lg: Shape = SmoothCornerShape(Radius.lg)
    val xl: Shape = SmoothCornerShape(Radius.xl)
    val full: Shape = SmoothCornerShape.Capsule
}

/** Spacing on a 4dp grid. */
object Spacing {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 20.dp
    val xl = 24.dp
    val xxl = 32.dp
}

/** Fixed sizes. */
object Dimens {
    val PageGutter = 16.dp
    val PageGutterWide = 24.dp
    val MinTouchTarget = 48.dp
    val ButtonHeight = 40.dp
    val SettingsRowMinHeight = 52.dp
    val SettingsGroupGap = 24.dp
}
