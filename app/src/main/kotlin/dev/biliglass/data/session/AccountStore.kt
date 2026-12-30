package dev.biliglass.data.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

enum class SessionResource { Tasks, Listeners, CacheAccess, PendingOperations }

enum class InvalidationReason { Logout, DeleteAccount, SwitchRole, ClearAll, CredentialRefresh }

data class SessionInvalidation(
    val accountId: Long?,
    val affectedRoles: Set<AccountRole>,
    val epoch: Long,
    val reason: InvalidationReason,
    val wholeAccount: Boolean,
)

/**
 * Resource revocation registry. Handlers are registered per resource/account/role; logout revokes
 * the affected role, deleting an account revokes all roles and account-wide handlers.
 */
class SessionRevocations {
    private data class Entry(
        val id: Long,
        val resource: SessionResource,
        val accountId: Long?,
        val role: AccountRole?,
        val onRevoke: () -> Unit,
    )

    private val lock = Any()
    private var nextId = 0L
    private val entries = mutableMapOf<Long, Entry>()

    class Registration internal constructor(
        private val owner: SessionRevocations,
        private val id: Long,
    ) : AutoCloseable {
        override fun close() = owner.remove(id)
    }

    fun register(
        resource: SessionResource,
        accountId: Long?,
        role: AccountRole? = null,
        onRevoke: () -> Unit,
    ): Registration {
        val id = synchronized(lock) {
            val id = ++nextId
            entries[id] = Entry(id, resource, accountId, role, onRevoke)
            id
        }
        return Registration(this, id)
    }

    private fun remove(id: Long) {
        synchronized(lock) { entries.remove(id) }
    }

    fun revoke(invalidation: SessionInvalidation): Int {
        val matching = synchronized(lock) {
            entries.values.filter { entry ->
                entry.accountId == invalidation.accountId &&
                    (
                        invalidation.wholeAccount ||
                            (entry.role != null && entry.role in invalidation.affectedRoles)
                        )
            }.also { list -> list.forEach { entries.remove(it.id) } }
        }
        matching.forEach { runCatching(it.onRevoke) }
        return matching.size
    }

    fun revokeAll(epoch: Long, reason: InvalidationReason): Int {
        val matching = synchronized(lock) {
            entries.values.toList().also { entries.clear() }
        }
        matching.forEach { runCatching(it.onRevoke) }
        return matching.size
    }

    fun size(): Int = synchronized(lock) { entries.size }
}

private data class StoreState(
    val epoch: Long = 0,
    val roleEpochs: Map<AccountRole, Long> = AccountRole.entries.associateWith { 0L },
    val slots: Map<AccountRole, Long?> = AccountRole.entries.associateWith { null },
    val accounts: Map<Long, AccountCredentials> = emptyMap(),
)

/**
 * Owns the four role slots, account credentials, epoch transitions and revocation. All mutations
 * are serialized, persisted before publication, and readers only see immutable snapshots.
 */
class AccountStore(
    private val persistence: CredentialPersistence = InMemoryCredentialPersistence(),
    val revocations: SessionRevocations = SessionRevocations(),
) {
    private val mutex = Mutex()
    private val inflightRefresh = ConcurrentHashMap<Long, Deferred<AccountCredentials?>>()

    @Volatile private var state = StoreState()
    private val _epoch = MutableStateFlow(0L)
    val epoch: StateFlow<Long> = _epoch.asStateFlow()
    private val _sessions = MutableStateFlow(snapshotAll(state))
    val sessions: StateFlow<Map<AccountRole, SessionSnapshot>> = _sessions.asStateFlow()

    suspend fun load() {
        mutex.withLock {
            val persisted = persistence.load() ?: return@withLock
            val loadedAccounts = persisted.accounts.associate { it.accountId to it.toCredentials() }
            val slots = AccountRole.entries.associateWith { role ->
                val id = persisted.roles.roleId(role)
                when {
                    role == AccountRole.History && id == ExplicitAnonymousSlot -> ExplicitAnonymousSlot
                    id != null && loadedAccounts.containsKey(id) -> id
                    else -> null
                }
            }
            val next = StoreState(
                epoch = persisted.epoch,
                roleEpochs = AccountRole.entries.associateWith { role ->
                    persisted.roleEpochs[role.key] ?: persisted.epoch
                },
                slots = slots,
                accounts = loadedAccounts,
            )
            state = next
            publish(next)
        }
    }

    fun snapshot(role: AccountRole): SessionSnapshot = snapshotFrom(state, role)

    /** All credentials kept on disk, including accounts not currently assigned to a slot. */
    fun storedAccounts(): Map<Long, AccountCredentials> = state.accounts.toMap()

    fun accountCredentials(accountId: Long): AccountCredentials? = state.accounts[accountId]

    /**
     * Saves or updates an account without changing any role slot. Used when adding a new account
     * while Main is already logged in (PiliPlus keeps the current Main and stores the account).
     */
    suspend fun saveAccount(credentials: AccountCredentials): Boolean {
        var changed = false
        var invalidation: SessionInvalidation? = null
        mutex.withLock {
            val current = state
            if (current.accounts[credentials.accountId] == credentials) return@withLock
            val affectedRoles = current.slots.filterValues { it == credentials.accountId }.keys
            val newRoleEpochs = current.roleEpochs.toMutableMap()
            affectedRoles.forEach { role ->
                newRoleEpochs[role] = (newRoleEpochs[role] ?: 0L) + 1
            }
            val next = StoreState(
                epoch = current.epoch + 1,
                roleEpochs = newRoleEpochs,
                slots = current.slots,
                accounts = current.accounts + (credentials.accountId to credentials),
            )
            persistence.save(toStored(next))
            state = next
            publish(next)
            changed = true
            if (affectedRoles.isNotEmpty()) {
                invalidation = SessionInvalidation(
                    accountId = credentials.accountId,
                    affectedRoles = affectedRoles,
                    epoch = next.epoch,
                    reason = InvalidationReason.CredentialRefresh,
                    wholeAccount = false,
                )
            }
        }
        invalidation?.let(revocations::revoke)
        return changed
    }

    fun isCurrent(snapshot: SessionSnapshot): Boolean {
        val current = state
        val fresh = snapshotFrom(current, snapshot.role)
        return fresh.epoch == snapshot.epoch &&
            fresh.accountId == snapshot.accountId &&
            fresh.resolvedFrom == snapshot.resolvedFrom
    }

    suspend fun setRole(role: AccountRole, credentials: AccountCredentials?): SessionSnapshot =
        applySlotChange(role, credentials, InvalidationReason.SwitchRole)

    /** Explicitly anonymous history role; distinct from a null slot, which falls back to Main. */
    suspend fun setAnonymousRole(role: AccountRole): SessionSnapshot =
        if (role == AccountRole.History) {
            applySlotChange(role, null, InvalidationReason.SwitchRole, explicitAnonymous = true)
        } else {
            applySlotChange(role, null, InvalidationReason.SwitchRole)
        }

    suspend fun logout(role: AccountRole): SessionSnapshot =
        applySlotChange(role, null, InvalidationReason.Logout)

    private suspend fun applySlotChange(
        role: AccountRole,
        credentials: AccountCredentials?,
        changeReason: InvalidationReason,
        explicitAnonymous: Boolean = false,
    ): SessionSnapshot {
        val (result, invalidation) = mutex.withLock<Pair<SessionSnapshot, SessionInvalidation?>> {
            val current = state
            val oldSlotValue = current.slots[role]
            val oldAccountId = oldSlotValue?.takeIf { it > 0L }
            val newAccountId = credentials?.accountId
            val newSlotValue: Long? = if (explicitAnonymous && role == AccountRole.History) {
                ExplicitAnonymousSlot
            } else {
                newAccountId
            }
            val credentialsChanged = credentials != null &&
                current.accounts[credentials.accountId] != credentials
            if (oldSlotValue == newSlotValue && !credentialsChanged) {
                return@withLock snapshotFrom(current, role) to null
            }
            val newSlots = current.slots + (role to newSlotValue)
            val newAccounts = current.accounts.toMutableMap()
            if (credentials != null) newAccounts[credentials.accountId] = credentials
            val referenced = newSlots.values.filterNotNull().filter { it > 0L }.toSet()
            val rolesToBump = if (oldAccountId != null && oldAccountId == newAccountId && credentialsChanged) {
                AccountRole.entries.filter { newSlots[it] == oldAccountId }.toSet()
            } else {
                setOf(role)
            }
            val newRoleEpochs = current.roleEpochs.toMutableMap()
            rolesToBump.forEach { changedRole ->
                newRoleEpochs[changedRole] = (current.roleEpochs[changedRole] ?: 0L) + 1
            }
            val next = StoreState(
                epoch = current.epoch + 1,
                roleEpochs = newRoleEpochs,
                slots = newSlots,
                accounts = newAccounts,
            )
            persistence.save(toStored(next))
            state = next
            publish(next)
            val invalidation = when {
                oldAccountId != null && oldAccountId == newAccountId && credentialsChanged -> SessionInvalidation(
                    accountId = oldAccountId,
                    affectedRoles = rolesToBump,
                    epoch = next.epoch,
                    reason = InvalidationReason.CredentialRefresh,
                    wholeAccount = false,
                )
                oldAccountId != null -> SessionInvalidation(
                    accountId = oldAccountId,
                    affectedRoles = setOf(role),
                    epoch = next.epoch,
                    reason = changeReason,
                    wholeAccount = oldAccountId !in referenced,
                )
                newAccountId != null -> SessionInvalidation(
                    accountId = null,
                    affectedRoles = setOf(role),
                    epoch = next.epoch,
                    reason = changeReason,
                    wholeAccount = false,
                )
                else -> null
            }
            snapshotFrom(next, role) to invalidation
        }
        invalidation?.let(revocations::revoke)
        return result
    }

    suspend fun deleteAccount(accountId: Long): Boolean {
        var changed = false
        var invalidation: SessionInvalidation? = null
        mutex.withLock {
            val current = state
            if (accountId !in current.accounts) return@withLock
            val affectedRoles = current.slots.filterValues { it == accountId }.keys
            val newSlots = current.slots.mapValues { (_, id) -> if (id == accountId) null else id }
            val newRoleEpochs = current.roleEpochs.toMutableMap()
            affectedRoles.forEach { changedRole ->
                newRoleEpochs[changedRole] = (current.roleEpochs[changedRole] ?: 0L) + 1
            }
            val next = StoreState(
                epoch = current.epoch + 1,
                roleEpochs = newRoleEpochs,
                slots = newSlots,
                accounts = current.accounts - accountId,
            )
            persistence.save(toStored(next))
            state = next
            publish(next)
            changed = true
            invalidation = SessionInvalidation(
                accountId = accountId,
                affectedRoles = affectedRoles,
                epoch = next.epoch,
                reason = InvalidationReason.DeleteAccount,
                wholeAccount = true,
            )
        }
        invalidation?.let { revocations.revoke(it) }
        return changed
    }

    /** Clears every role slot and the stored credentials for one account. */
    suspend fun logoutAccount(accountId: Long): Boolean {
        var changed = false
        var invalidation: SessionInvalidation? = null
        mutex.withLock {
            val current = state
            val affectedRoles = current.slots.filterValues { it == accountId }.keys
            if (accountId !in current.accounts && affectedRoles.isEmpty()) return@withLock
            val newSlots = current.slots.mapValues { (_, id) -> if (id == accountId) null else id }
            val newRoleEpochs = current.roleEpochs.toMutableMap()
            affectedRoles.forEach { changedRole ->
                newRoleEpochs[changedRole] = (current.roleEpochs[changedRole] ?: 0L) + 1
            }
            val next = StoreState(
                epoch = current.epoch + 1,
                roleEpochs = newRoleEpochs,
                slots = newSlots,
                accounts = current.accounts - accountId,
            )
            persistence.save(toStored(next))
            state = next
            publish(next)
            changed = true
            invalidation = SessionInvalidation(
                accountId = accountId,
                affectedRoles = affectedRoles,
                epoch = next.epoch,
                reason = InvalidationReason.Logout,
                wholeAccount = true,
            )
        }
        invalidation?.let { revocations.revoke(it) }
        return changed
    }

    suspend fun clear() {
        var epochAfter = 0L
        mutex.withLock {
            val current = state
            val next = StoreState(
                epoch = current.epoch + 1,
                roleEpochs = AccountRole.entries.associateWith { (current.roleEpochs[it] ?: 0L) + 1 },
                slots = AccountRole.entries.associateWith { null },
                accounts = emptyMap(),
            )
            persistence.save(toStored(next))
            state = next
            publish(next)
            epochAfter = next.epoch
        }
        revocations.revokeAll(epochAfter, InvalidationReason.ClearAll)
    }

    /**
     * Refreshes credentials for one account. Concurrent callers for the same account share one
     * in-flight refresh; the result is installed atomically across every role using that account.
     */
    suspend fun refreshCredentials(
        accountId: Long,
        refresh: suspend (AccountCredentials) -> AccountCredentials?,
    ): AccountCredentials? {
        val deferred = CompletableDeferred<AccountCredentials?>()
        val existing = inflightRefresh.putIfAbsent(accountId, deferred)
        if (existing != null) return existing.await()
        try {
            val baseline = state.accounts[accountId]
            val refreshed = if (baseline != null) refresh(baseline) else null
            var installed: AccountCredentials? = null
            if (refreshed != null) {
                mutex.withLock {
                    val current = state
                    if (current.accounts.containsKey(accountId)) {
                        val newAccounts = current.accounts + (accountId to refreshed.copy(accountId = accountId))
                        val newRoleEpochs = current.roleEpochs.toMutableMap()
                        AccountRole.entries
                            .filter { current.slots[it] == accountId }
                            .forEach { changedRole ->
                                newRoleEpochs[changedRole] = (current.roleEpochs[changedRole] ?: 0L) + 1
                            }
                        val next = StoreState(
                            epoch = current.epoch + 1,
                            roleEpochs = newRoleEpochs,
                            slots = current.slots,
                            accounts = newAccounts,
                        )
                        persistence.save(toStored(next))
                        state = next
                        publish(next)
                        installed = next.accounts[accountId]
                    }
                }
            }
            deferred.complete(installed)
            return installed
        } catch (error: Throwable) {
            deferred.completeExceptionally(error)
            throw error
        } finally {
            inflightRefresh.remove(accountId, deferred)
        }
    }

    private fun publish(next: StoreState) {
        _epoch.value = next.epoch
        _sessions.value = snapshotAll(next)
    }

    private fun snapshotAll(source: StoreState): Map<AccountRole, SessionSnapshot> =
        AccountRole.entries.associateWith { snapshotFrom(source, it) }

    private fun snapshotFrom(source: StoreState, role: AccountRole): SessionSnapshot {
        val resolvedRole = if (role == AccountRole.History && source.slots[AccountRole.History] == null) {
            AccountRole.Main
        } else {
            role
        }
        val accountId = source.slots[resolvedRole]?.takeIf { it > 0L }
        val credentials = accountId?.let { source.accounts[it] }
        return SessionSnapshot(
            role = role,
            accountId = credentials?.accountId,
            epoch = source.roleEpochs[resolvedRole] ?: 0L,
            credentials = credentials,
            resolvedFrom = resolvedRole,
        )
    }

    private fun toStored(source: StoreState): StoredSessionData =
        StoredSessionData(
            epoch = source.epoch,
            roleEpochs = source.roleEpochs.mapKeys { it.key.key },
            roles = StoredRoles.from(source.slots),
            accounts = source.accounts.values.map(StoredAccount::from),
        )

    private companion object {
        const val ExplicitAnonymousSlot = 0L
    }
}
