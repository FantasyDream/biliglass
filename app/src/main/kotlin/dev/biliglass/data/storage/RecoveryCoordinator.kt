package dev.biliglass.data.storage

import dev.biliglass.data.download.DownloadAudit
import dev.biliglass.data.feed.CachedFeedSnapshot
import dev.biliglass.data.pending.RecoveredPendingAction

enum class RecoveryStage(val stableKey: String) {
    IdentityAndTheme("identity_theme"),
    NavigationAndSnapshot("navigation_snapshot"),
    ValidTasks("valid_tasks"),
    BackgroundRefresh("background_refresh"),
}

data class ValidTasksRecovery(
    val pendingActions: List<RecoveredPendingAction> = emptyList(),
    val downloadAudit: DownloadAudit? = null,
)

data class RecoveryReport(
    val deviceSettings: DeviceSettings,
    val savedFeed: CachedFeedSnapshot?,
    val pendingActions: List<RecoveredPendingAction>,
    val downloadAudit: DownloadAudit?,
    val stages: List<RecoveryStage>,
)

/**
 * Fixed startup recovery order: identity/theme first, navigation and local snapshot next, valid
 * tasks then deferred background refresh. All callbacks are suspending so callers run this on IO,
 * never synchronously on the first-frame thread.
 */
class StartupRecovery(
    private val loadIdentityAndTheme: suspend () -> DeviceSettings,
    private val restoreNavigationAndSnapshot: suspend (DeviceSettings) -> CachedFeedSnapshot?,
    private val restoreValidTasks: suspend () -> ValidTasksRecovery,
    private val scheduleBackgroundRefresh: () -> Unit,
) {
    suspend fun run(): RecoveryReport {
        val stages = mutableListOf<RecoveryStage>()
        val settings = loadIdentityAndTheme()
        stages.add(RecoveryStage.IdentityAndTheme)
        val feed = restoreNavigationAndSnapshot(settings)
        stages.add(RecoveryStage.NavigationAndSnapshot)
        val tasks = restoreValidTasks()
        stages.add(RecoveryStage.ValidTasks)
        scheduleBackgroundRefresh()
        stages.add(RecoveryStage.BackgroundRefresh)
        return RecoveryReport(
            deviceSettings = settings,
            savedFeed = feed,
            pendingActions = tasks.pendingActions,
            downloadAudit = tasks.downloadAudit,
            stages = stages,
        )
    }
}
