package dev.biliglass.playback.effects

/** A feasibility answer for one playback enhancement; unsupported entries carry a reason. */
data class EffectCapability(
    val id: String,
    val label: String,
    val supported: Boolean,
    val degradedReason: String?,
)

object EffectCapabilityProbe {
    fun probe(
        sdkInt: Int,
        isLowRamDevice: Boolean,
        displaySupportsHdr10: Boolean,
        hasVulkan: Boolean,
    ): List<EffectCapability> = listOf(
        EffectCapability(
            id = "hdr10_passthrough",
            label = "HDR10 直通",
            supported = sdkInt >= 29 && displaySupportsHdr10 && !isLowRamDevice,
            degradedReason = when {
                sdkInt < 29 -> "需要 Android 10+"
                isLowRamDevice -> "低内存设备降级为 SDR"
                !displaySupportsHdr10 -> "当前显示面板不支持 HDR10"
                else -> null
            },
        ),
        EffectCapability(
            id = "super_resolution",
            label = "超分辨率",
            supported = false,
            degradedReason = "未找到可验证的系统超分接口，保留降级",
        ),
        EffectCapability(
            id = "loudness_normalization",
            label = "响度归一",
            supported = sdkInt >= 31 && !isLowRamDevice,
            degradedReason = when {
                sdkInt < 31 -> "需要 Android 12+ 音频效果链"
                isLowRamDevice -> "低内存设备默认关闭"
                else -> null
            },
        ),
        EffectCapability(
            id = "frame_interpolation",
            label = "插帧",
            supported = false,
            degradedReason = if (hasVulkan) {
                "无系统级插帧银路径，Surface 采样链尚未验证"
            } else {
                "缺少 Vulkan 与 Surface 采样验证"
            },
        ),
    )

    fun formatSummary(capabilities: List<EffectCapability>): String =
        capabilities.joinToString("; ") { capability ->
            if (capability.supported) {
                "${capability.id}=supported"
            } else {
                "${capability.id}=degraded(${capability.degradedReason})"
            }
        }
}
