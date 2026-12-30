package dev.biliglass.data.storage

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RecoveryOrderTest {
    @Test
    fun startupRecoveryRunsFixedStagesAndSchedulesRefreshLast() = runBlocking {
        val events = mutableListOf<String>()
        val recovery = StartupRecovery(
            loadIdentityAndTheme = {
                events.add("identity")
                DeviceSettings(textScale = 1.2f)
            },
            restoreNavigationAndSnapshot = { settings ->
                events.add("navigation:${settings.textScale}")
                null
            },
            restoreValidTasks = {
                events.add("tasks")
                ValidTasksRecovery()
            },
            scheduleBackgroundRefresh = {
                events.add("background-refresh")
            },
        )
        val report = recovery.run()
        assertEquals(
            listOf("identity", "navigation:1.2", "tasks", "background-refresh"),
            events,
        )
        assertEquals(
            listOf(
                RecoveryStage.IdentityAndTheme,
                RecoveryStage.NavigationAndSnapshot,
                RecoveryStage.ValidTasks,
                RecoveryStage.BackgroundRefresh,
            ),
            report.stages,
        )
    }
}
