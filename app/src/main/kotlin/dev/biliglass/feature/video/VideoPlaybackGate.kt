package dev.biliglass.feature.video

/** Navigation and app visibility are separate: background audio never authorizes a covered page. */
internal class VideoPlaybackGate {
    private var active = false
    private var backgroundBlocked = false
    private var resumePending = false
    val allowed: Boolean get() = active && !backgroundBlocked

    fun setVisibility(pageActive: Boolean, blockBackground: Boolean, playWhenReady: Boolean): Boolean {
        if (allowed && (!pageActive || blockBackground)) resumePending = playWhenReady
        active = pageActive
        backgroundBlocked = blockBackground
        if (!allowed || !resumePending) return false
        resumePending = false
        return true
    }

    fun requestPlay(): Boolean {
        resumePending = !allowed
        return allowed
    }

    fun cancelResume() {
        resumePending = false
    }
}
