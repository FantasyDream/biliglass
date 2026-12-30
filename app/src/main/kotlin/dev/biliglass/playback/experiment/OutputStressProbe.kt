package dev.biliglass.playback.experiment

/** Policy checks for P04 output stress: one active session and generation-gated callbacks. */
data class OutputStressPolicy(
    val maxConcurrentSessions: Int = 1,
    val surfaceHandoffClearsPrevious: Boolean = true,
    val rejectStaleGenerationCallbacks: Boolean = true,
)

data class OutputStressObservation(
    val iteration: Int,
    val openError: String?,
    val prepareError: String?,
    val released: Boolean,
    val stateAfterRelease: String,
    val surfaceAttachedBeforeRelease: Boolean,
)

object OutputStressGate {
    fun acceptsCallback(
        expectedGeneration: Long,
        currentGeneration: Long,
        released: Boolean,
        policy: OutputStressPolicy = OutputStressPolicy(),
    ): Boolean {
        if (released) return false
        if (!policy.rejectStaleGenerationCallbacks) return true
        return expectedGeneration == currentGeneration
    }

    fun canOpenAnother(activeSessions: Int, policy: OutputStressPolicy = OutputStressPolicy()): Boolean =
        activeSessions < policy.maxConcurrentSessions
}
