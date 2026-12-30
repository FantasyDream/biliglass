package dev.biliglass.data.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Process-scoped active DLNA session so closing the picker does not interrupt casting. */
object DlnaSessionHost {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow<DlnaSessionState?>(null)
    val state: StateFlow<DlnaSessionState?> = _state.asStateFlow()
    @Volatile private var currentSession: DlnaSession? = null
    private var collectJob: Job? = null
    private val switchMutex = Mutex()

    fun session(): DlnaSession? = currentSession

    suspend fun start(
        device: DlnaDevice,
        resource: CastResource,
        controlApi: DlnaControlApi,
        repository: DlnaRepository,
    ): DlnaSession = switchMutex.withLock {
        collectJob?.cancel()
        collectJob = null
        val previous = currentSession
        currentSession = null
        _state.value = null
        if (previous != null) {
            runCatching { previous.disconnect() }
            previous.close()
        }
        val created = DlnaSession(
            initialDevice = device,
            initialResource = resource,
            controlApi = controlApi,
            scope = scope,
            deviceResolver = { udn -> repository.rediscover(udn) },
            pollingIntervalMillis = 1_000L,
        )
        currentSession = created
        _state.value = created.state.value
        collectJob = scope.launch {
            created.state.collect { state ->
                if (currentSession === created) _state.value = state
            }
        }
        created
    }

    suspend fun disconnect(): DlnaHandover? {
        val session = currentSession ?: return null
        return session.disconnect()
    }

    fun close() {
        currentSession?.close()
        currentSession = null
        collectJob?.cancel()
        collectJob = null
        _state.value = null
    }
}
