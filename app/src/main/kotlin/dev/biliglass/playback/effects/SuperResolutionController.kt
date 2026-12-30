package dev.biliglass.playback.effects

data class SuperResolutionDecision(
    val active: Boolean,
    val supported: Boolean,
    val degradedReason: String? = null,
    val capability: EffectCapability,
)

/** Capability-gated super resolution. No platform effect is claimed unless probing confirms it. */
class SuperResolutionController(
    private val capabilities: List<EffectCapability> = EffectCapabilityProbe.probe(
        sdkInt = 0,
        isLowRamDevice = true,
        displaySupportsHdr10 = false,
        hasVulkan = false,
    ),
) {
    fun capability(): EffectCapability = capabilities.firstOrNull { it.id == SUPERRES_ID }
        ?: EffectCapability(
            id = SUPERRES_ID,
            label = "超分辨率",
            supported = false,
            degradedReason = "能力探测未返回超分接口",
        )

    fun request(enabled: Boolean): SuperResolutionDecision {
        val capability = capability()
        return if (enabled && !capability.supported) {
            SuperResolutionDecision(
                active = false,
                supported = false,
                degradedReason = capability.degradedReason ?: "当前设备不支持超分",
                capability = capability,
            )
        } else {
            SuperResolutionDecision(
                active = enabled,
                supported = capability.supported,
                degradedReason = if (!capability.supported) capability.degradedReason else null,
                capability = capability,
            )
        }
    }

    companion object {
        const val SUPERRES_ID = "super_resolution"
    }
}
