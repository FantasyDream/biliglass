package dev.biliglass.feature.video

/** Decides whether video detail hands playback to the media foreground service when leaving. */
internal object VideoBackgroundPlaybackPolicy {
    fun shouldHandoff(
        backgroundPlayback: Boolean,
        audioOnly: Boolean,
        playing: Boolean,
        inPip: Boolean,
        autoEnterPip: Boolean,
    ): Boolean = playing && !inPip && !autoEnterPip && (backgroundPlayback || audioOnly)

    fun shouldBlockInBackground(
        backgroundPlayback: Boolean,
        audioOnly: Boolean,
        inPip: Boolean,
    ): Boolean = !backgroundPlayback && !audioOnly && !inPip
}
