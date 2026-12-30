package dev.biliglass.playback

enum class PlaybackBackendChoice {
    Media3ExoPlayer,
}

enum class DecisionStatus {
    PendingDeviceMeasurements,
    Accepted,
    Rejected,
}

data class PerformanceThresholds(
    val firstFrameMsMax: Long = 1_500L,
    val seekLatencyMsMax: Long = 800L,
    val droppedFrameRatioMax: Double = 0.02,
    val surfaceReattachMsMax: Long = 300L,
)

data class EngineDecision(
    val backend: PlaybackBackendChoice,
    val status: DecisionStatus,
    val thresholds: PerformanceThresholds,
    val notes: List<String>,
)

/**
 * P06 decision record. The Media3 single-backend choice is fixed for M0; accepting the
 * thresholds requires device measurements that are not available without hardware.
 */
object EngineDecisionRecord {
    fun current(): EngineDecision = EngineDecision(
        backend = PlaybackBackendChoice.Media3ExoPlayer,
        status = DecisionStatus.PendingDeviceMeasurements,
        thresholds = PerformanceThresholds(),
        notes = listOf(
            "单一 Media3 后端：source factory 与 track selector 共享",
            "P01/P03 样本与计划测试已就绪，首帧/seek/掉帧阈值待真机测量",
        ),
    )
}
