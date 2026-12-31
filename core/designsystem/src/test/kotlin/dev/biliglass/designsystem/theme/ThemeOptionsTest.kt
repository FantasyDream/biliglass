package dev.biliglass.designsystem.theme

import androidx.compose.ui.graphics.Color
import dev.biliglass.designsystem.glass.DefaultGlassClarity
import dev.biliglass.designsystem.glass.GlassOptions
import dev.biliglass.designsystem.glass.GlassTier
import dev.biliglass.designsystem.glass.availableAt
import dev.biliglass.designsystem.glass.frostAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeOptionsTest {
    @Test
    fun resolvesLightDarkAmoledAndTranslucent() {
        val light = colorsFor(ThemeOptions(dark = false))
        assertFalse(light.isNightMode)
        assertEquals(1f, light.background.alpha, 0f)

        val dark = colorsFor(ThemeOptions(dark = true))
        assertTrue(dark.isNightMode)
        assertEquals("dark", dark.theme)

        val amoled = colorsFor(ThemeOptions(dark = true, pureBlack = true))
        assertEquals("amoled", amoled.theme)
        assertEquals(0f, amoled.background.red + amoled.background.green + amoled.background.blue, 0f)

        val translucent = colorsFor(ThemeOptions(dark = true, translucent = true))
        assertEquals("translucent_dark", translucent.theme)
        assertTrue(translucent.isTranslucent)
    }

    @Test
    fun neutralChromeKeepsDistinctLinksAndHonorsCustomAccents() {
        val light = colorsFor(ThemeOptions())
        assertEquals(Color.White, light.background)
        assertFalse(light.background == light.card)
        assertEquals(light.accent, light.emphasis)
        assertEquals(light.accent, light.invertChip)
        assertEquals(light.onAccent, light.onInvertChip)
        val custom = Color(0xFF7835B4)
        assertEquals(custom, colorsFor(ThemeOptions(accent = custom)).emphasis)
        val dark = colorsFor(ThemeOptions(dark = true))
        assertEquals(dark.onAccent, dark.onEmphasis)
    }

    @Test
    fun themeChangeInterpolationKeepsEndpoints() {
        val light = lightColors()
        val dark = darkColors()
        assertEquals(light, lerpColors(light, dark, 0f))
        assertEquals(dark, lerpColors(light, dark, 1f))
        val middle = lerpColors(light, dark, 0.5f)
        assertTrue(middle.background.red in dark.background.red..light.background.red)
    }

    @Test
    fun glassTierFollowsApiCapability() {
        assertEquals(GlassTier.Solid, GlassTier.forApi(26))
        assertEquals(GlassTier.Solid, GlassTier.forApi(30))
        assertEquals(GlassTier.Blur, GlassTier.forApi(31))
        assertEquals(GlassTier.Blur, GlassTier.forApi(32))
        assertEquals(GlassTier.Glass, GlassTier.forApi(33))
        assertEquals(listOf(GlassTier.Solid), GlassTier.availableAt(26))
        assertEquals(listOf(GlassTier.Blur, GlassTier.Solid), GlassTier.availableAt(31))
        assertEquals(GlassTier.entries, GlassTier.availableAt(33))
    }

    @Test
    fun glassOptionsNeverRiseAboveDeviceCapability() {
        assertEquals(GlassTier.Solid, GlassOptions(preferredTier = GlassTier.Glass).resolve(api = 26))
        assertEquals(GlassTier.Blur, GlassOptions(preferredTier = GlassTier.Glass).resolve(api = 31))
        assertEquals(GlassTier.Solid, GlassOptions(preferredTier = GlassTier.Glass, reduceTransparency = true).resolve(api = 33))
        assertEquals(GlassTier.Glass, GlassOptions(preferredTier = GlassTier.Glass).resolve(api = 33))
    }

    @Test
    fun clarityMapsAroundDefault() {
        assertEquals(1f, frostAt(DefaultGlassClarity), 0.001f)
        assertTrue(frostAt(0f) > 1f)
        assertTrue(frostAt(1f) < 1f)
        assertEquals(2f, frostAt(0f), 0.001f)
        assertEquals(0.25f, frostAt(1f), 0.001f)
    }

    @Test
    fun motionSpringsAreBouncelessWhenReduced() {
        val normalConfig = MotionConfig(MotionMode.Normal)
        val reducedConfig = MotionConfig(MotionMode.ReduceMotion)
        val offConfig = MotionConfig(MotionMode.SystemAnimationsOff)

        assertTrue(normalConfig.snap<Float>().dampingRatio < 1f)
        assertTrue(reducedConfig.snap<Float>().dampingRatio >= 1f)
        assertTrue(offConfig.snap<Float>().dampingRatio >= 1f)
        assertTrue(normalConfig.fadeIn<Float>().durationMillis > normalConfig.fadeOut<Float>().durationMillis)
        assertTrue(normalConfig.fadeIn<Float>().durationMillis > reducedConfig.fadeIn<Float>().durationMillis)
        assertTrue(normalConfig.press<Float>().stiffness > normalConfig.release<Float>().stiffness)
        assertTrue(normalConfig.dismiss<Float>().stiffness > normalConfig.present<Float>().stiffness)
        assertEquals(0, offConfig.fadeIn<Float>().durationMillis)
        assertEquals(0, offConfig.fadeOut<Float>().durationMillis)
        assertEquals(MotionMode.SystemAnimationsOff, resolveMotionMode(systemAnimationsOff = true, userReduceMotion = false))
        assertEquals(MotionMode.ReduceMotion, resolveMotionMode(systemAnimationsOff = false, userReduceMotion = true))
        assertEquals(MotionMode.Normal, resolveMotionMode(systemAnimationsOff = false, userReduceMotion = false))
    }
}
