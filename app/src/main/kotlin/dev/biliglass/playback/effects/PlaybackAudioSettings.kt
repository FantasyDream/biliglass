package dev.biliglass.playback.effects

import dev.biliglass.data.playback.AudioNormalizationMode

internal fun AudioNormalizationMode.toNormalizationMode(): NormalizationMode = when (this) {
    AudioNormalizationMode.Off -> NormalizationMode.Off
    AudioNormalizationMode.Dynamic -> NormalizationMode.Dynamic
    AudioNormalizationMode.Loudness -> NormalizationMode.Loudness
    AudioNormalizationMode.Custom -> NormalizationMode.Custom
}
