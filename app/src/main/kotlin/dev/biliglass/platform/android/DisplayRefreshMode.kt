package dev.biliglass.platform.android

import kotlin.math.abs

/** Pure display refresh-rate selection; Android window application stays in MainActivity. */
object DisplayRefreshMode {
    const val System = "system"
    const val High = "high"
    const val Standard = "standard"
    const val DefaultDisplayModeId = 0
    private const val TargetStandardHz = 60f

    data class Mode(val id: Int, val refreshRate: Float)

    fun selectMode(mode: String, modes: List<Mode>): Mode? {
        if (modes.isEmpty()) return null
        return when (mode.trim().lowercase()) {
            High -> modes.maxByOrNull { it.refreshRate }
            Standard -> modes.minByOrNull { abs(it.refreshRate - TargetStandardHz) }
            else -> null
        }
    }

    fun preferredDisplayModeId(mode: String, modes: List<Mode>): Int =
        selectMode(mode, modes)?.id ?: DefaultDisplayModeId
}
