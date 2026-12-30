package dev.biliglass.designsystem.theme

import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.staticCompositionLocalOf

/** Whether press feedback should trigger a light haptic; defaults to enabled. */
val LocalHapticsEnabled = staticCompositionLocalOf { true }

object Haptics {
    fun shouldTriggerPressHaptic(hapticsEnabled: Boolean, interaction: Interaction): Boolean =
        hapticsEnabled && interaction is PressInteraction.Press
}
