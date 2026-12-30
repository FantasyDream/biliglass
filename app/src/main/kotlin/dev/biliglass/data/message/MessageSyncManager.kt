package dev.biliglass.data.message

import dev.biliglass.data.common.DomainError
import dev.biliglass.data.network.ApiResult
import dev.biliglass.data.network.FailureLayer
import dev.biliglass.data.network.WriteOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

data class SyncAccount(val accountId: Long, val epoch: Long)

/**
 * Coordinates message polling, deduplication and the local outbox. Only explicitly failed writes
 * may be retried automatically; an uncertain write is first reconciled against the server and is
 * never replayed blindly. Switching or clearing the account invalidates all in-memory state.
 */
class MessageSyncManager(
    private val gateway: MessageGateway,
    private val outboxStore: MessageOutboxStore? = null,
    private val accountProvider: () -> SyncAccount? = { null },
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val autoRetryFailed: Boolean = true,
    private val maxAutoRetries: Int = 2,
    private val minRetryIntervalMillis: Long = 5_000L,
    private val clientIdProvider: () -> String = { UUID.randomUUID().toString() },
) {
    private val stateMutex = Mutex()
    private val generation = AtomicLong(0L)

    @Volatile
    private var activeAccount: SyncAccount? = null

    @Volatile
    private var pollingJob: Job? = null

    private val _state = MutableStateFlow(MessageSyncState())
    val state: StateFlow<MessageSyncState> = _state.asStateFlow()

    val currentAccount: SyncAccount? get() = activeAccount

    suspend fun switchAccount(account: SyncAccount?) {
        val old = activeAccount
        if (old == account && _state.value.epoch == (account?.epoch ?: 0L)) {
            pollingJob?.cancel()
            pollingJob = null
            _state.value = _state.value.copy(polling = false)
            return
        }
        pollingJob?.cancel()
        pollingJob = null
        val nextGeneration = generation.incrementAndGet()
        stateMutex.withLock {
            if (generation.get() != nextGeneration) return@withLock
            activeAccount = account
            val store = outboxStore
            val stored = if (account != null && store != null) {
                runCatching { store.load(account.accountId) }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val normalized = stored.map { msg ->
                if (msg.status == OutgoingStatus.Sending) {
                    msg.copy(status = OutgoingStatus.Unknown, error = msg.error ?: "上次发送状态未确认")
                } else {
                    msg
                }
            }
            _state.value = MessageSyncState(
                accountId = account?.accountId,
                epoch = account?.epoch ?: 0L,
                outbox = normalized,
                polling = false,
            )
            if (account != null) {
                MessageUnreadCenter.reset(account.accountId, account.epoch)
            } else {
                MessageUnreadCenter.clear()
            }
            if (account != null && store != null && normalized != stored) {
                runCatching { store.save(account.accountId, normalized) }
            }
        }
    }

    suspend fun clearMemory() {
        pollingJob?.cancel()
        pollingJob = null
        generation.incrementAndGet()
        stateMutex.withLock {
            activeAccount = null
            _state.value = MessageSyncState()
        }
        MessageUnreadCenter.clear()
    }

    suspend fun refreshOnce(): MessageSyncState {
        val providerAccount = accountProvider()
        if (providerAccount == null) {
            if (_state.value.accountId != null) clearMemory()
            return _state.value
        }
        if (activeAccount != providerAccount) switchAccount(providerAccount)
        val account = activeAccount ?: return _state.value
        val expectedGeneration = generation.get()
        stateMutex.withLock {
            if (generation.get() == expectedGeneration) {
                _state.value = _state.value.copy(polling = true, lastError = null)
            }
        }
        val unreadResult = callGateway { gateway.loadUnread() }
        if (generation.get() != expectedGeneration) return _state.value
        val sessionResult = callGateway { gateway.loadSessions(folded = false) }
        if (generation.get() != expectedGeneration) return _state.value

        var error: String? = null
        val unread = when (unreadResult) {
            is ApiResult.Success -> unreadResult.value
            is ApiResult.Failure -> {
                error = unreadResult.error.message
                _state.value.unread
            }
        }
        val sessions = when (sessionResult) {
            is ApiResult.Success -> MessageDeduplicator.mergeSessions(emptyList(), sessionResult.value)
            is ApiResult.Failure -> {
                error = error ?: sessionResult.error.message
                _state.value.sessions
            }
        }

        val before = _state.value.outbox
        val reconciled = reconcileUnknown(account, before)
        val committed = commit(account, expectedGeneration) { current ->
            current.map { existing ->
                reconciled.firstOrNull { it.clientId == existing.clientId } ?: existing
            }
        } ?: before
        val reconciledChanged = reconciled != before
        if (committed != before || reconciledChanged) persist(account, committed)
        if (generation.get() != expectedGeneration) return _state.value

        stateMutex.withLock {
            if (generation.get() != expectedGeneration || activeAccount != account) return@withLock
            _state.value = _state.value.copy(
                unread = unread,
                sessions = sessions,
                outbox = committed,
                lastSyncAtMillis = clock(),
                lastError = error,
                polling = false,
            )
            MessageUnreadCenter.publish(account.accountId, account.epoch, unread)
        }
        persist(account, committed)

        if (autoRetryFailed) {
            val now = clock()
            val retryCandidates = _state.value.outbox.filter { msg ->
                msg.status == OutgoingStatus.Failed &&
                    msg.retryCount < maxAutoRetries &&
                    (msg.lastAttemptAtMillis == null || now - msg.lastAttemptAtMillis >= minRetryIntervalMillis)
            }
            retryCandidates.forEach { candidate ->
                if (generation.get() == expectedGeneration) dispatch(candidate.clientId)
            }
        }
        return _state.value
    }

    private suspend fun reconcileUnknown(
        account: SyncAccount,
        messages: List<OutgoingMessage>,
    ): List<OutgoingMessage> {
        var result = messages
        for (message in result.filter { it.status == OutgoingStatus.Unknown }) {
            if (activeAccount != account) break
            val exists = callGateway { gateway.recentMessageExists(message.talkerId, message) }
            if (exists is ApiResult.Success) {
                result = result.map { current ->
                    if (current.clientId != message.clientId) current
                    else if (exists.value) current.copy(status = OutgoingStatus.Sent, error = null)
                    else current.copy(error = "发送状态尚未确认，未自动重发")
                }
            }
        }
        return result
    }

    suspend fun sendText(talkerId: Long, text: String): OutgoingMessage? {
        if (talkerId <= 0L || text.trim().isEmpty()) return null
        val account = ensureAccount() ?: return null
        return enqueueAndSend(
            OutgoingMessage(
                clientId = clientIdProvider(),
                accountId = account.accountId,
                talkerId = talkerId,
                kind = OutgoingKind.Text,
                text = text.trim(),
                createdAtMillis = clock(),
            ),
        )
    }

    suspend fun sendImage(
        talkerId: Long,
        imageUrl: String,
        width: Int? = null,
        height: Int? = null,
        sizeKb: Double? = null,
        imageType: String? = null,
    ): OutgoingMessage? {
        if (talkerId <= 0L || imageUrl.isBlank()) return null
        val account = ensureAccount() ?: return null
        return enqueueAndSend(
            OutgoingMessage(
                clientId = clientIdProvider(),
                accountId = account.accountId,
                talkerId = talkerId,
                kind = OutgoingKind.Image,
                imageUrl = imageUrl,
                imageWidth = width,
                imageHeight = height,
                imageSizeKb = sizeKb,
                imageType = imageType,
                createdAtMillis = clock(),
            ),
        )
    }

    suspend fun sendShare(talkerId: Long, share: ShareCardContent): OutgoingMessage? {
        if (talkerId <= 0L) return null
        val account = ensureAccount() ?: return null
        return enqueueAndSend(
            OutgoingMessage(
                clientId = clientIdProvider(),
                accountId = account.accountId,
                talkerId = talkerId,
                kind = OutgoingKind.Share,
                share = share,
                createdAtMillis = clock(),
            ),
        )
    }

    suspend fun enqueueAndSend(message: OutgoingMessage): OutgoingMessage? {
        val account = activeAccount ?: ensureAccount() ?: return null
        if (message.accountId != account.accountId) return null
        val expectedGeneration = generation.get()
        val queued = message.copy(status = OutgoingStatus.Queued, error = null)
        val committed = commit(account, expectedGeneration) { current ->
            current.filterNot { it.clientId == queued.clientId } + queued
        } ?: return null
        persist(account, committed)
        return dispatch(queued.clientId)
    }

    /** Retries a locally rejected/failed message; unknown writes must be resolved first. */
    suspend fun retry(clientId: String): OutgoingMessage? {
        val message = _state.value.outbox.firstOrNull { it.clientId == clientId } ?: return null
        if (message.status != OutgoingStatus.Failed) return message
        return dispatch(clientId)
    }

    /**
     * Checks an uncertain write against the server. Unless [resendIfAbsent] is explicitly true,
     * an absent message stays Unknown instead of being replayed.
     */
    suspend fun resolveUnknown(clientId: String, resendIfAbsent: Boolean = false): OutgoingMessage? {
        val message = _state.value.outbox.firstOrNull { it.clientId == clientId } ?: return null
        if (message.status != OutgoingStatus.Unknown) return message
        val account = activeAccount ?: return message
        val expectedGeneration = generation.get()
        val exists = callGateway { gateway.recentMessageExists(message.talkerId, message) }
        if (exists is ApiResult.Success && exists.value) {
            val updated = commit(account, expectedGeneration) { list ->
                list.map {
                    if (it.clientId == clientId) it.copy(status = OutgoingStatus.Sent, error = null) else it
                }
            }
            updated?.let { persist(account, it) }
            return updated?.firstOrNull { it.clientId == clientId }
        }
        if (exists is ApiResult.Success && resendIfAbsent) {
            val updated = commit(account, expectedGeneration) { list ->
                list.map {
                    if (it.clientId == clientId) it.copy(status = OutgoingStatus.Failed, error = "确认未发送，已转为待重试") else it
                }
            }
            updated?.let { persist(account, it) }
            return dispatch(clientId)
        }
        return message
    }

    suspend fun removeLocal(clientId: String): Boolean {
        val account = activeAccount ?: return false
        val expectedGeneration = generation.get()
        val updated = commit(account, expectedGeneration) { list ->
            list.filterNot { it.clientId == clientId && it.status != OutgoingStatus.Sending }
        } ?: return false
        persist(account, updated)
        return true
    }

    fun startPolling(scope: CoroutineScope, intervalMillis: Long = 15_000L): Job {
        pollingJob?.cancel()
        val job = scope.launch(ioDispatcher) {
            while (isActive) {
                try {
                    refreshOnce()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // Keep polling; refreshOnce already records user-facing failures.
                }
                delay(intervalMillis.coerceAtLeast(1_000L))
            }
        }
        pollingJob = job
        return job
    }

    fun stopPolling() {
        pollingJob?.cancel()
        pollingJob = null
        _state.value = _state.value.copy(polling = false)
    }

    private suspend fun ensureAccount(): SyncAccount? {
        val account = accountProvider() ?: return null
        if (activeAccount != account) switchAccount(account)
        return activeAccount
    }

    private suspend fun dispatch(clientId: String): OutgoingMessage? {
        val message = _state.value.outbox.firstOrNull { it.clientId == clientId } ?: return null
        val account = activeAccount ?: return message
        if (message.status != OutgoingStatus.Queued && message.status != OutgoingStatus.Failed) return message
        val expectedGeneration = generation.get()
        val sending = message.copy(
            status = OutgoingStatus.Sending,
            retryCount = message.retryCount + 1,
            lastAttemptAtMillis = clock(),
            error = null,
        )
        var outbox = commit(account, expectedGeneration) { list ->
            list.map { if (it.clientId == clientId) sending else it }
        } ?: return message
        persist(account, outbox)

        val outcome: WriteOutcome<String?> = try {
            when (message.kind) {
                OutgoingKind.Text -> gateway.sendText(message.talkerId, message.text)
                OutgoingKind.Image -> gateway.sendImage(
                    talkerId = message.talkerId,
                    imageUrl = message.imageUrl.orEmpty(),
                    width = message.imageWidth,
                    height = message.imageHeight,
                    sizeKb = message.imageSizeKb,
                    imageType = message.imageType,
                )
                OutgoingKind.Share -> {
                    val share = message.share
                    if (share == null) {
                        WriteOutcome.Rejected(
                            DomainError.BusinessRejected("分享内容为空", "empty-share"),
                            FailureLayer.Business,
                        )
                    } else {
                        gateway.sendShare(message.talkerId, share)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            val unknown = message.copy(
                status = OutgoingStatus.Unknown,
                error = "发送被中断，状态未确认",
                retryCount = sending.retryCount,
                lastAttemptAtMillis = sending.lastAttemptAtMillis,
            )
            commit(account, expectedGeneration) { list ->
                list.map { if (it.clientId == clientId) unknown else it }
            }?.let { persist(account, it) }
            throw cancelled
        } catch (_: Throwable) {
            WriteOutcome.Uncertain(
                DomainError.ProtocolFailure("发送状态未确认", "send-transport"),
                "send-transport",
            )
        }
        val finished = when (outcome) {
            is WriteOutcome.Confirmed -> sending.copy(status = OutgoingStatus.Sent, serverMsgKey = outcome.value, error = null)
            is WriteOutcome.Rejected -> sending.copy(status = OutgoingStatus.Failed, error = outcome.error.message)
            is WriteOutcome.Uncertain -> sending.copy(status = OutgoingStatus.Unknown, error = outcome.error.message)
        }
        outbox = commit(account, expectedGeneration) { list ->
            list.map { if (it.clientId == clientId) finished else it }
        } ?: return finished
        persist(account, outbox)
        return outbox.firstOrNull { it.clientId == clientId } ?: finished
    }

    private suspend fun commit(
        account: SyncAccount,
        expectedGeneration: Long,
        transform: (List<OutgoingMessage>) -> List<OutgoingMessage>,
    ): List<OutgoingMessage>? = stateMutex.withLock {
        if (generation.get() != expectedGeneration || activeAccount != account) return@withLock null
        val updated = transform(_state.value.outbox)
        _state.value = _state.value.copy(outbox = updated)
        updated
    }

    private suspend fun persist(account: SyncAccount, messages: List<OutgoingMessage>) {
        outboxStore?.let { store -> runCatching { store.save(account.accountId, messages) } }
    }

    private suspend fun <T> callGateway(block: suspend () -> ApiResult<T>): ApiResult<T> = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Throwable) {
        ApiResult.Failure(
            error = DomainError.ProtocolFailure(error.message ?: "消息请求失败", "message-gateway"),
            layer = FailureLayer.Transport,
            diagnostic = "message-gateway",
        )
    }
}
