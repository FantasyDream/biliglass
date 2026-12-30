package dev.biliglass.data.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.test.assertFailsWith

@OptIn(ExperimentalCoroutinesApi::class)
class SessionRouterTest {
    private fun credentials(
        id: Long,
        tag: String,
        accessKey: String? = "access-$tag",
        refresh: String? = "refresh-$tag",
        buvid: String? = "buvid-$tag",
    ): AccountCredentials = AccountCredentials(
        accountId = id,
        cookies = mapOf(
            "SESSDATA" to "sess-$tag",
            "bili_jct" to "csrf-$tag",
            "DedeUserID" to id.toString(),
        ),
        accessKey = accessKey,
        refreshToken = refresh,
        buvid = buvid,
    )

    @Test
    fun rolesResolveIndependentlyAndHistoryFallsBackToMain() = runTest {
        val store = AccountStore()
        val router = SessionRouter(store)
        val userA = credentials(1001, "A")
        val userB = credentials(2002, "B")

        store.setRole(AccountRole.Main, userA)
        store.setRole(AccountRole.Recommend, userB)

        assertEquals(1001L, router.snapshot(AccountRole.Main).accountId)
        assertEquals(1001L, router.snapshot(AccountRole.History).accountId)
        assertEquals(AccountRole.Main, router.snapshot(AccountRole.History).resolvedFrom)
        assertEquals(2002L, router.snapshot(AccountRole.Recommend).accountId)
        assertTrue(router.snapshot(AccountRole.Video).isAnonymous)
        assertNull(router.snapshot(AccountRole.Video).credentials)

        val mainKey = router.cachePartition(AccountRole.Main, "home")
        val historyKey = router.cachePartition(AccountRole.History, "history")
        val recommendKey = router.cachePartition(AccountRole.Recommend, "home")
        val videoKey = router.cachePartition(AccountRole.Video, "video")
        assertNotEquals(mainKey, historyKey)
        assertNotEquals(mainKey, recommendKey)
        assertNotEquals(mainKey, videoKey)
        assertTrue(mainKey.contains("main:1001:"))
        assertTrue(historyKey.contains("history:1001:"))
        assertTrue(videoKey.contains("video:anon:"))

        val scope = router.snapshot(AccountRole.Recommend).scope("rcmd:1")
        assertEquals("recommend", scope.role)
        assertEquals(2002L, scope.accountId)
        assertEquals("rcmd:1", scope.queryKey)

        store.setRole(AccountRole.History, userA)
        assertEquals(AccountRole.History, router.snapshot(AccountRole.History).resolvedFrom)
        assertEquals(1001L, router.snapshot(AccountRole.History).accountId)
    }

    @Test
    fun switchUpdatesSlotEpochAndInvalidatesOldSnapshotsAndHistoryFallback() = runTest {
        val store = AccountStore()
        val router = SessionRouter(store)
        val userA = credentials(1001, "A")
        val userB = credentials(2002, "B")
        store.setRole(AccountRole.Main, userA)

        val historyBefore = router.snapshot(AccountRole.History)
        val historyKeyBefore = router.cachePartition(AccountRole.History, "q")
        store.setRole(AccountRole.Main, userB)

        assertFalse(router.isCurrent(historyBefore))
        val historyAfter = router.snapshot(AccountRole.History)
        assertEquals(2002L, historyAfter.accountId)
        assertTrue(historyAfter.epoch > historyBefore.epoch)
        assertNotEquals(historyKeyBefore, router.cachePartition(AccountRole.History, "q"))

        store.logout(AccountRole.Main)
        assertTrue(router.snapshot(AccountRole.Main).isAnonymous)
        assertTrue(router.snapshot(AccountRole.History).isAnonymous)
        assertFalse(router.isCurrent(historyAfter))
    }

    @Test
    fun sharedIdentityKeepsOtherRoleAliveOnLogoutAndRemovesAllOnDelete() = runTest {
        val store = AccountStore()
        val router = SessionRouter(store)
        val userA = credentials(1001, "A")
        val userB = credentials(2002, "B")
        store.setRole(AccountRole.Main, userA)
        store.setRole(AccountRole.Video, userA)
        store.setRole(AccountRole.Recommend, userB)

        val mainBefore = router.snapshot(AccountRole.Main)
        val videoBefore = router.snapshot(AccountRole.Video)
        val recommendBefore = router.snapshot(AccountRole.Recommend)

        store.logout(AccountRole.Main)
        assertTrue(router.snapshot(AccountRole.Main).isAnonymous)
        assertFalse(router.isCurrent(mainBefore))
        // Video still shares the same identity, so its credentials and epoch stay valid.
        assertEquals(1001L, router.snapshot(AccountRole.Video).accountId)
        assertEquals("sess-A", router.snapshot(AccountRole.Video).credentials?.cookies?.get("SESSDATA"))
        assertTrue(router.isCurrent(videoBefore))
        assertTrue(router.isCurrent(recommendBefore))
        assertEquals(2002L, router.snapshot(AccountRole.Recommend).accountId)

        assertTrue(store.deleteAccount(1001L))
        assertTrue(router.snapshot(AccountRole.Video).isAnonymous)
        assertFalse(router.isCurrent(videoBefore))
        assertEquals(2002L, router.snapshot(AccountRole.Recommend).accountId)
    }

    @Test
    fun concurrentCredentialRefreshCoalescesPerAccountAndUpdatesSharedRoles() = runTest {
        val store = AccountStore()
        val router = SessionRouter(store)
        val userA = credentials(1001, "A", accessKey = "old-access")
        store.setRole(AccountRole.Main, userA)
        store.setRole(AccountRole.Video, userA)
        store.setRole(AccountRole.Recommend, credentials(2002, "B"))

        val mainBefore = router.snapshot(AccountRole.Main)
        val videoBefore = router.snapshot(AccountRole.Video)
        val recommendBefore = router.snapshot(AccountRole.Recommend)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var refreshCalls = 0

        val jobs = List(3) {
            async {
                store.refreshCredentials(1001L) { current ->
                    refreshCalls++
                    started.complete(Unit)
                    release.await()
                    current.copy(
                        accessKey = "new-access",
                        cookies = current.cookies + ("SESSDATA" to "sess-new"),
                    )
                }
            }
        }
        started.await()
        repeat(4) { yield() }
        assertEquals(1, refreshCalls)
        release.complete(Unit)
        val results = jobs.awaitAll()

        assertEquals(1, refreshCalls)
        results.forEach { assertEquals("new-access", it?.accessKey) }
        val mainAfter = router.snapshot(AccountRole.Main)
        val videoAfter = router.snapshot(AccountRole.Video)
        assertEquals("new-access", mainAfter.credentials?.accessKey)
        assertEquals("new-access", videoAfter.credentials?.accessKey)
        assertEquals("sess-new", videoAfter.credentials?.cookies?.get("SESSDATA"))
        assertTrue(mainAfter.epoch > mainBefore.epoch)
        assertTrue(videoAfter.epoch > videoBefore.epoch)
        assertFalse(router.isCurrent(mainBefore))
        assertFalse(router.isCurrent(videoBefore))
        // An unrelated account/role is not invalidated by user A's refresh.
        assertTrue(router.isCurrent(recommendBefore))
    }

    @Test
    fun failedRefreshKeepsPreviousCredentialsAndDoesNotInstallAfterDelete() = runTest {
        val store = AccountStore()
        val router = SessionRouter(store)
        store.setRole(AccountRole.Main, credentials(1001, "A", accessKey = "original"))
        val before = router.snapshot(AccountRole.Main)

        assertFailsWith<IllegalStateException> {
            store.refreshCredentials(1001L) { error("refresh rejected") }
        }
        assertEquals("original", router.snapshot(AccountRole.Main).credentials?.accessKey)
        assertTrue(router.isCurrent(before))

        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val refresh = async {
            store.refreshCredentials(1001L) { current ->
                started.complete(Unit)
                release.await()
                current.copy(accessKey = "late-access")
            }
        }
        started.await()
        assertTrue(store.deleteAccount(1001L))
        release.complete(Unit)
        assertNull(refresh.await())
        assertTrue(router.snapshot(AccountRole.Main).isAnonymous)
        assertNull(router.snapshot(AccountRole.Main).credentials)
    }

    @Test
    fun logoutRevokesAllResourceKindsForRoleAndDeleteRemovesSharedRole() = runTest {
        val store = AccountStore()
        val events = mutableListOf<String>()
        store.setRole(AccountRole.Main, credentials(1001, "A"))
        store.setRole(AccountRole.Video, credentials(1001, "A"))
        store.setRole(AccountRole.Recommend, credentials(2002, "B"))

        SessionResource.entries.forEach { resource ->
            store.revocations.register(resource, 1001L, AccountRole.Main) {
                events.add("a-main-${resource.name}")
            }
            store.revocations.register(resource, 2002L, AccountRole.Recommend) {
                events.add("b-recommend-${resource.name}")
            }
        }
        store.revocations.register(SessionResource.Tasks, 1001L, AccountRole.Video) {
            events.add("a-video-task")
        }
        store.revocations.register(SessionResource.CacheAccess, 1001L, null) {
            events.add("a-wide-cache")
        }

        var cancelled = false
        val pending = launch {
            try {
                awaitCancellation()
            } finally {
                cancelled = true
            }
        }
        yield()
        store.revocations.register(SessionResource.PendingOperations, 1001L, AccountRole.Main) {
            pending.cancel()
        }

        store.logout(AccountRole.Main)
        advanceUntilIdle()
        assertTrue(cancelled)
        assertTrue(events.containsAll(SessionResource.entries.map { "a-main-${it.name}" }))
        assertFalse(events.contains("a-video-task"))
        assertFalse(events.any { it.startsWith("b-recommend-") })
        // Account still active on video, so account-wide handlers remain until deletion.
        assertFalse(events.contains("a-wide-cache"))

        store.deleteAccount(1001L)
        assertTrue(events.contains("a-video-task"))
        assertTrue(events.contains("a-wide-cache"))
        assertFalse(events.any { it.startsWith("b-recommend-") })
        assertEquals(4, store.revocations.size()) // only user B's 4 registrations remain

        store.clear()
        assertTrue(events.count { it.startsWith("b-recommend-") } == 4)
        assertTrue(SessionResource.entries.all { store.snapshot(AccountRole.Main).isAnonymous })
    }

    @Test
    fun anonymousResourcesAreRevokedOnLoginSwitch() = runTest {
        val store = AccountStore()
        var revoked = false
        store.revocations.register(SessionResource.Tasks, null, AccountRole.Main) { revoked = true }
        store.setRole(AccountRole.Main, credentials(1001, "A"))
        assertTrue(revoked)
        assertTrue(store.snapshot(AccountRole.Main).isAuthenticated)
    }

    @Test
    fun credentialsAndSnapshotToStringNeverExposeSecrets() {
        val userA = credentials(1001, "A")
        val credentialsText = userA.toString()
        val snapshotText = SessionSnapshot(
            role = AccountRole.Main,
            accountId = 1001L,
            epoch = 1L,
            credentials = userA,
        ).toString()
        listOf("sess-A", "csrf-A", "access-A", "refresh-A", "buvid-A").forEach { secret ->
            assertFalse(credentialsText.contains(secret))
            assertFalse(snapshotText.contains(secret))
        }
        assertTrue(credentialsText.contains("[REDACTED]"))
        assertTrue(snapshotText.contains("[REDACTED]"))
    }
}
