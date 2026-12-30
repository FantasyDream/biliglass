package dev.biliglass.data.danmaku

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import dev.biliglass.data.session.AccountRole
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DanmakuBlockSyncCoordinatorTest {
    private class FakeRemote(
        initial: List<DanmakuBlockRemoteRule> = emptyList(),
        private val uncertainAdd: Boolean = false,
    ) : DanmakuBlockRemoteSource {
        val rules = initial.toMutableList()

        override suspend fun load(role: AccountRole): ApiResult<List<DanmakuBlockRemoteRule>> =
            ApiResult.Success(rules.toList())

        override suspend fun add(kind: String, value: String, role: AccountRole): WriteOutcome<DanmakuBlockRemoteRule> {
            if (uncertainAdd) {
                return WriteOutcome.Uncertain(
                    DomainError.Timeout("timeout", "danmaku-sync-timeout"),
                    "danmaku-sync-timeout",
                )
            }
            val rule = DanmakuBlockRemoteRule(
                id = rules.maxOfOrNull { it.id }?.plus(1) ?: 1,
                type = when (kind) {
                    "regex" -> 1
                    "user" -> 2
                    else -> 0
                },
                filter = value,
            )
            rules.add(rule)
            return WriteOutcome.Confirmed(rule)
        }

        override suspend fun remove(rule: DanmakuBlockRemoteRule, role: AccountRole): WriteOutcome<Unit> {
            rules.removeAll { it.id == rule.id }
            return WriteOutcome.Confirmed(Unit)
        }
    }

    @Test
    fun diffSeparatesOnlyLocalAndOnlyRemoteRules() {
        val local = DanmakuFilterSettings(
            keywords = listOf("local"),
            regexRules = listOf("^ad"),
            blockedUserHashes = listOf("hash-local"),
        )
        val remote = listOf(
            DanmakuBlockRemoteRule(1, 0, "remote"),
            DanmakuBlockRemoteRule(2, 1, "^ad"),
            DanmakuBlockRemoteRule(3, 2, "hash-remote"),
        )
        val conflicts = DanmakuBlockConflictPolicy.diff(local, remote)
        assertEquals(4, conflicts.size)
        assertTrue(conflicts.any { it.kind == "keyword" && it.localValue == "local" && it.remoteValue.isEmpty() })
        assertTrue(conflicts.any { it.kind == "keyword" && it.remoteValue == "remote" })
        assertTrue(conflicts.none { it.kind == "regex" && (it.localValue == "^ad" || it.remoteValue == "^ad") })
        val mapped = DanmakuBlockConflictPolicy.settingsFromRemote(remote)
        assertEquals(listOf("remote"), mapped.keywords)
        assertEquals(listOf("^ad"), mapped.regexRules)
        assertEquals(listOf("hash-remote"), mapped.blockedUserHashes)
    }

    @Test
    fun syncDrainsQueuedAddsAndRemovesAndSkipsAlreadyPresentRules() = runTest {
        val file = File.createTempFile("biliglass-danmaku-sync-", ".json")
        try {
            val queue = DanmakuBlockSyncQueue(file)
            queue.enqueue("keyword", "old", add = false)
            queue.enqueue("keyword", "new", add = true)
            queue.enqueue("keyword", "already", add = true)
            val remote = FakeRemote(
                initial = listOf(
                    DanmakuBlockRemoteRule(1, 0, "old"),
                    DanmakuBlockRemoteRule(2, 0, "already"),
                ),
            )
            val coordinator = DanmakuBlockSyncCoordinator(queue, remote, clock = { 1_000L })
            val state = coordinator.sync(
                localRules = DanmakuFilterSettings(keywords = listOf("new", "already")),
            )
            assertEquals(0, state.pendingOperations)
            assertEquals(0, queue.load().size)
            assertEquals(setOf("new", "already"), remote.rules.map { it.filter }.toSet())
            assertEquals("弹幕屏蔽规则已同步", state.message)
            assertFalse(state.conflicts.any { it.kind == "keyword" && it.localValue == "new" })
            assertTrue(queue.conflicts(localRules = DanmakuFilterSettings(keywords = listOf("x")), remoteRules = DanmakuFilterSettings(keywords = listOf("y"))).isNotEmpty())
        } finally {
            file.delete()
        }
    }

    @Test
    fun uncertainWriteKeepsOfflineQueueForExplicitRetry() = runTest {
        val file = File.createTempFile("biliglass-danmaku-uncertain-", ".json")
        try {
            val queue = DanmakuBlockSyncQueue(file)
            queue.enqueue("keyword", "unsure", add = true)
            val remote = FakeRemote(uncertainAdd = true)
            val coordinator = DanmakuBlockSyncCoordinator(queue, remote)
            val state = coordinator.sync(DanmakuFilterSettings(keywords = listOf("unsure")))
            assertEquals(1, state.pendingOperations)
            assertEquals(1, queue.load().size)
            assertTrue(state.message.orEmpty().contains("不会自动重放"))
            val rejected = coordinator.uploadLocalRule("keyword", "   ")
            assertTrue(rejected is WriteOutcome.Rejected)
        } finally {
            file.delete()
        }
    }
}
