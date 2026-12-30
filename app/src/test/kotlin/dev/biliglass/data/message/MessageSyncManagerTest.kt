package dev.biliglass.data.message

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

private class FakeMessageGateway : MessageGateway {
    var unread = MessageUnread(reply = 1, mention = 2)
    var sessions: List<WhisperSession> = emptyList()
    val textOutcomes = ArrayDeque<WriteOutcome<String?>>()
    var sendTextCalls = 0
    var existsCalls = 0
    var exists = false
    var loadUnreadCalls = 0
    var loadSessionCalls = 0

    override suspend fun loadUnread(): ApiResult<MessageUnread> {
        loadUnreadCalls++
        return ApiResult.Success(unread)
    }

    override suspend fun loadSessions(folded: Boolean): ApiResult<List<WhisperSession>> {
        loadSessionCalls++
        return ApiResult.Success(sessions)
    }

    override suspend fun sendText(talkerId: Long, text: String): WriteOutcome<String?> {
        sendTextCalls++
        return textOutcomes.removeFirstOrNull() ?: WriteOutcome.Confirmed("server-$sendTextCalls")
    }

    override suspend fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String): WriteOutcome<String> =
        WriteOutcome.Confirmed("https://i0.hdslb.com/upload.jpg")

    override suspend fun sendImage(
        talkerId: Long,
        imageUrl: String,
        width: Int?,
        height: Int?,
        sizeKb: Double?,
        imageType: String?,
    ): WriteOutcome<String?> = WriteOutcome.Confirmed("img-key")

    override suspend fun sendShare(talkerId: Long, share: ShareCardContent): WriteOutcome<String?> =
        WriteOutcome.Confirmed("share-key")

    override suspend fun recentMessageExists(talkerId: Long, outgoing: OutgoingMessage): ApiResult<Boolean> {
        existsCalls++
        return ApiResult.Success(exists)
    }
}

class MessageSyncManagerTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun storage() = MessageOutboxStore(
        file = File(temporaryFolder.root, "message/outbox.json"),
        ioDispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun switchAccountClearsMemoryAndKeepsPerAccountOutbox() = runTest {
        val gateway = FakeMessageGateway()
        var current: SyncAccount? = SyncAccount(1001, 1)
        val manager = MessageSyncManager(
            gateway = gateway,
            outboxStore = storage(),
            accountProvider = { current },
            ioDispatcher = Dispatchers.Unconfined,
            clock = { 1_000L },
        )
        manager.switchAccount(current)
        val first = manager.sendText(555, "hello")
        assertEquals(OutgoingStatus.Sent, first?.status)
        assertEquals("server-1", first?.serverMsgKey)
        assertEquals(1, manager.state.value.outbox.size)

        manager.refreshOnce()
        assertEquals(2, manager.state.value.unread.mention)
        assertEquals(1, gateway.loadUnreadCalls)
        assertEquals(1, gateway.loadSessionCalls)

        current = SyncAccount(2002, 2)
        manager.switchAccount(current)
        assertEquals(2002L, manager.state.value.accountId)
        assertTrue(manager.state.value.outbox.isEmpty())
        assertEquals(MessageUnread(), manager.state.value.unread)

        current = SyncAccount(1001, 1)
        manager.switchAccount(current)
        assertEquals(1, manager.state.value.outbox.size)
        assertEquals("hello", manager.state.value.outbox.single().text)

        manager.clearMemory()
        assertEquals(null, manager.state.value.accountId)
        assertTrue(manager.state.value.outbox.isEmpty())
        manager.stopPolling()
    }

    @Test
    fun unknownWriteIsCheckedButNeverReplayedAutomatically() = runTest {
        val gateway = FakeMessageGateway()
        val account = SyncAccount(1001, 1)
        val manager = MessageSyncManager(
            gateway = gateway,
            outboxStore = storage(),
            accountProvider = { account },
            ioDispatcher = Dispatchers.Unconfined,
            clock = { 1_000L },
        )
        manager.switchAccount(account)
        gateway.textOutcomes.add(
            WriteOutcome.Uncertain(DomainError.Timeout(diagnosticId = "timeout"), "timeout"),
        )
        val sent = manager.sendText(555, "uncertain")
        assertEquals(OutgoingStatus.Unknown, sent?.status)
        assertEquals(1, gateway.sendTextCalls)
        val clientId = sent!!.clientId

        gateway.exists = false
        manager.refreshOnce()
        assertEquals(1, gateway.existsCalls)
        assertEquals(1, gateway.sendTextCalls)
        assertEquals(OutgoingStatus.Unknown, manager.state.value.outbox.single().status)
        val retry = manager.retry(clientId)
        assertEquals(OutgoingStatus.Unknown, retry?.status)
        assertEquals(1, gateway.sendTextCalls)

        gateway.exists = true
        val confirmed = manager.resolveUnknown(clientId)
        assertEquals(OutgoingStatus.Sent, confirmed?.status)
        assertEquals(1, gateway.sendTextCalls)
    }

    @Test
    fun failedWriteRetriesAtMostConfiguredTimesAndExplicitAbsentResendChecksFirst() = runTest {
        val gateway = FakeMessageGateway()
        val account = SyncAccount(1001, 1)
        var now = 1_000L
        val manager = MessageSyncManager(
            gateway = gateway,
            outboxStore = storage(),
            accountProvider = { account },
            ioDispatcher = Dispatchers.Unconfined,
            clock = { now },
            maxAutoRetries = 2,
            minRetryIntervalMillis = 5_000L,
        )
        manager.switchAccount(account)
        gateway.textOutcomes.add(
            WriteOutcome.Rejected(DomainError.BusinessRejected("被拒绝", "rejected"), FailureLayer.Business),
        )
        val failed = manager.sendText(555, "will retry")
        assertEquals(OutgoingStatus.Failed, failed?.status)
        assertEquals(1, gateway.sendTextCalls)
        gateway.textOutcomes.add(WriteOutcome.Confirmed("ok-after-retry"))
        now += 10_000L
        manager.refreshOnce()
        assertEquals(OutgoingStatus.Sent, manager.state.value.outbox.single().status)
        assertEquals(2, gateway.sendTextCalls)

        gateway.textOutcomes.add(WriteOutcome.Uncertain(DomainError.Timeout(), "timeout"))
        val uncertain = manager.sendText(555, "check before resend")!!
        assertEquals(OutgoingStatus.Unknown, uncertain.status)
        gateway.exists = false
        gateway.textOutcomes.add(WriteOutcome.Confirmed("resent"))
        val resent = manager.resolveUnknown(uncertain.clientId, resendIfAbsent = true)
        assertEquals(OutgoingStatus.Sent, resent?.status)
        assertEquals(1, gateway.existsCalls)
        assertEquals(4, gateway.sendTextCalls)
    }

    @Test
    fun deduplicatorMergesMessagesByKeyAndSortsSessions() {
        val a = WhisperMessage("k1", seqno = 1, senderId = 1, timestampSeconds = 10, text = "a")
        val b = WhisperMessage("k2", seqno = 2, senderId = 1, timestampSeconds = 20, text = "b")
        val bUpdated = b.copy(text = "b2")
        val merged = MessageDeduplicator.mergeMessages(listOf(b, a), listOf(bUpdated))
        assertEquals(listOf("k1", "k2"), merged.map { it.msgKey })
        assertEquals("b2", merged.last().text)
        val pinned = WhisperSession(talkerId = 1, lastTimestampSeconds = 10, isPinned = true)
        val newer = WhisperSession(talkerId = 2, lastTimestampSeconds = 100)
        val sessions = MessageDeduplicator.mergeSessions(listOf(newer), listOf(pinned))
        assertEquals(listOf(1L, 2L), sessions.map { it.talkerId })
    }

    @Test
    fun outboxStoreIsolatesAccountsAndRoundTripsDefaults() = runTest {
        val store = MessageOutboxStore(
            file = File(temporaryFolder.root, "outbox.json"),
            ioDispatcher = Dispatchers.Unconfined,
        )
        val msg = OutgoingMessage(
            clientId = "c1",
            accountId = 1,
            talkerId = 2,
            kind = OutgoingKind.Text,
            text = "draft",
            createdAtMillis = 123,
        )
        store.save(1, listOf(msg))
        assertTrue(store.load(2).isEmpty())
        assertEquals("draft", store.load(1).single().text)
        store.clear(1)
        assertFalse(File(temporaryFolder.root, "outbox.json").readText().contains("\"draft\""))
    }
}
