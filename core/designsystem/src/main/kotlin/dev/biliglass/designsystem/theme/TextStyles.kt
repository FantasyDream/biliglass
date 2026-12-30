package dev.biliglass.designsystem.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

internal object ThemeFontWeightState {
    @Volatile
    var weight: Int = 400

    fun adjust(base: FontWeight): FontWeight =
        FontWeight((base.weight + (weight - 400)).coerceIn(100, 900))
}

/** The text styles the design uses, named after what they are for. */
object TextStyles {
    val display get() = TextStyle(fontSize = 24.sp, lineHeight = 32.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Bold))
    val threadTitle get() = TextStyle(fontSize = 22.sp, lineHeight = 32.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val title get() = TextStyle(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Bold))
    val videoTitle get() = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Medium))
    val bodyLead get() = TextStyle(fontSize = 17.sp, lineHeight = 30.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val body get() = TextStyle(fontSize = 16.sp, lineHeight = 27.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val name get() = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.SemiBold))
    val bodyCompact get() = TextStyle(fontSize = 15.sp, lineHeight = 22.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val reply get() = TextStyle(fontSize = 15.sp, lineHeight = 24.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val replyDense get() = TextStyle(fontSize = 14.sp, lineHeight = 22.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val nameCompact get() = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.SemiBold))
    val label get() = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Medium))
    val caption get() = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val footnote get() = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Normal))
    val chip get() = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.SemiBold))
    val micro get() = TextStyle(fontSize = 10.sp, lineHeight = 14.sp, fontWeight = ThemeFontWeightState.adjust(FontWeight.Bold))
}
