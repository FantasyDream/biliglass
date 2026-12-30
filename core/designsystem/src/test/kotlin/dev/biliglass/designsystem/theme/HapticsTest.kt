package dev.biliglass.designsystem.theme

import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticsTest {
    @Test
    fun triggersOnlyForPressWhenEnabled() {
        val press = PressInteraction.Press(Offset.Zero)
        assertTrue(Haptics.shouldTriggerPressHaptic(true, press))
        assertFalse(Haptics.shouldTriggerPressHaptic(false, press))
        assertFalse(Haptics.shouldTriggerPressHaptic(true, PressInteraction.Release(press)))
        assertFalse(Haptics.shouldTriggerPressHaptic(true, PressInteraction.Cancel(press)))
        assertFalse(Haptics.shouldTriggerPressHaptic(true, HoverInteraction.Enter()))
        assertFalse(Haptics.shouldTriggerPressHaptic(true, FocusInteraction.Focus()))
        assertFalse(Haptics.shouldTriggerPressHaptic(true, object : Interaction {}))
    }
}
