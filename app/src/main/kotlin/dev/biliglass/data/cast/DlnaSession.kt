package dev.biliglass.data.cast

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DlnaSessionPhase {
    Idle,
    Connecting,
    Connected,
    Playing,
    Paused,
    Stopped,
    Reconnecting,
    Disconnected,
    Failed,
}

data class DlnaSessionState(
    val phase: DlnaSessionPhase = DlnaSessionPhase.Idle,
    val deviceUdn: String? = null,
    val deviceName: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val transportState: String? = null,
    val attempt: Int = 0,
    val retryDelayMs: Long = 0L,
    val message: String? = null,
    val canResume: Boolean = false,
)

/**
 * One DLNA AVTransport session. Network failure while playing enters [DlnaSessionPhase.Reconnecting],
 * rediscovers the same UDN, re-publishes the resource and restores the last known position.
 */
class DlnaSession(
    initialDevice: DlnaDevice,
    initialResource: CastResource,
    private val controlApi: DlnaControlApi,
    private val scope: CoroutineScope,
    private val deviceResolver: (suspend (String) -> DlnaDevice?)? = null,
    private val resourceProvider: (suspend () -> CastResource?)? = null,
    private val reconnectPolicy: DlnaReconnectPolicy = DlnaReconnectPolicy(),
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val pollingIntervalMillis: Long = 1_000L,
) {
    private var device: DlnaDevice = initialDevice
    private var resource: CastResource = initialResource
    private val mutex = Mutex()
    private val _state = MutableStateFlow(
        DlnaSessionState(
            deviceUdn = initialDevice.udn,
            deviceName = initialDevice.friendlyName,
            durationMs = initialResource.durationMs ?: 0L,
        ),
    )
    val state: StateFlow<DlnaSessionState> = _state.asStateFlow()

    private var generation = 0L
    private var pollJob: Job? = null
    private var reconnectJob: Job? = null
    private var wasPlayingBeforeDrop = false
    private var wasPausedBeforeDrop = false

    suspend fun connect(): DlnaCommandResult = mutex.withLock { connectLocked() }

    suspend fun play(): DlnaCommandResult = mutex.withLock {
        val reconnectPhase = _state.value.phase == DlnaSessionPhase.Disconnected && _state.value.canResume
        val resumePosition = if (reconnectPhase) _state.value.positionMs.coerceAtLeast(0L) else 0L
        when (_state.value.phase) {
            DlnaSessionPhase.Idle,
            DlnaSessionPhase.Disconnected,
            DlnaSessionPhase.Stopped,
            -> {
                val connected = connectLocked(rediscover = reconnectPhase)
                if (connected !is DlnaCommandResult.Success) return@withLock connected
            }
            DlnaSessionPhase.Failed -> return@withLock DlnaCommandResult.Failure(
                DlnaError.Closed(_state.value.message ?: "投屏会话不可用"),
            )
            DlnaSessionPhase.Reconnecting -> return@withLock DlnaCommandResult.Failure(
                DlnaError.Closed("正在重新连接接收端"),
                recoverable = true,
            )
            else -> Unit
        }
        val service = avServiceLocked()
            ?: return@withLock incompatibleResult("接收端缺少 AVTransport 控制服务")
        if (!device.supportsAvTransportAction("Play")) {
            return@withLock incompatibleResult("接收端不支持 Play 控制")
        }
        val myGeneration = generation
        when (val result = controlApi.play(service)) {
            is DlnaSoapResult.Failure -> handleFailureLocked(result.error, myGeneration)
            is DlnaSoapResult.Success -> {
                val canSeek = device.supportsAvTransportAction("Seek")
                var restoredPosition = 0L
                var notice: String? = null
                if (resumePosition > 0L) {
                    if (canSeek) {
                        when (val seekResult = controlApi.seek(service, resumePosition)) {
                            is DlnaSoapResult.Failure -> return@withLock handleFailureLocked(seekResult.error, myGeneration)
                            is DlnaSoapResult.Success -> restoredPosition = resumePosition
                        }
                    } else {
                        notice = "接收端不支持 Seek，已从起点继续播放"
                    }
                }
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(
                        phase = DlnaSessionPhase.Playing,
                        positionMs = if (resumePosition > 0L) restoredPosition else current.positionMs,
                        transportState = "PLAYING",
                        attempt = 0,
                        retryDelayMs = 0L,
                        message = notice,
                        canResume = false,
                    )
                }
                if (myGeneration == generation) wasPlayingBeforeDrop = true
                if (myGeneration == generation) wasPausedBeforeDrop = false
                startPollingLocked(myGeneration)
                DlnaCommandResult.Success
            }
        }
    }

    suspend fun pause(): DlnaCommandResult = mutex.withLock {
        if (_state.value.phase == DlnaSessionPhase.Paused) return@withLock DlnaCommandResult.Success
        val service = avServiceLocked()
            ?: return@withLock incompatibleResult("接收端缺少 AVTransport 控制服务")
        if (!device.supportsAvTransportAction("Pause")) {
            return@withLock incompatibleResult("接收端不支持 Pause 控制")
        }
        val myGeneration = generation
        when (val result = controlApi.pause(service)) {
            is DlnaSoapResult.Failure -> handleFailureLocked(result.error, myGeneration)
            is DlnaSoapResult.Success -> {
                stopPollingLocked()
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(
                        phase = DlnaSessionPhase.Paused,
                        transportState = "PAUSED_PLAYBACK",
                        message = null,
                        canResume = false,
                    )
                }
                if (myGeneration == generation) wasPlayingBeforeDrop = false
                if (myGeneration == generation) wasPausedBeforeDrop = true
                DlnaCommandResult.Success
            }
        }
    }

    suspend fun stop(): DlnaCommandResult = mutex.withLock {
        val service = avServiceLocked()
            ?: return@withLock incompatibleResult("接收端缺少 AVTransport 控制服务")
        if (!device.supportsAvTransportAction("Stop")) {
            return@withLock incompatibleResult("接收端不支持 Stop 控制")
        }
        val myGeneration = generation
        when (val result = controlApi.stop(service)) {
            is DlnaSoapResult.Failure -> handleFailureLocked(result.error, myGeneration)
            is DlnaSoapResult.Success -> {
                stopPollingLocked()
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(
                        phase = DlnaSessionPhase.Stopped,
                        positionMs = 0L,
                        durationMs = 0L,
                        transportState = "STOPPED",
                        message = null,
                        canResume = false,
                    )
                }
                if (myGeneration == generation) {
                    wasPlayingBeforeDrop = false
                    wasPausedBeforeDrop = false
                }
                DlnaCommandResult.Success
            }
        }
    }

    suspend fun seek(positionMs: Long): DlnaCommandResult = mutex.withLock {
        val service = avServiceLocked()
            ?: return@withLock incompatibleResult("接收端缺少 AVTransport 控制服务")
        if (!device.supportsAvTransportAction("Seek")) {
            return@withLock incompatibleResult("接收端不支持 Seek 控制")
        }
        val duration = _state.value.durationMs
        val target = positionMs.coerceAtLeast(0L).let { if (duration > 0L) it.coerceAtMost(duration) else it }
        val myGeneration = generation
        when (val result = controlApi.seek(service, target)) {
            is DlnaSoapResult.Failure -> handleFailureLocked(result.error, myGeneration)
            is DlnaSoapResult.Success -> {
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(positionMs = target)
                }
                DlnaCommandResult.Success
            }
        }
    }

    /** Switches the receiver to another resource without dropping the active session. */
    suspend fun switchResource(nextResource: CastResource): DlnaCommandResult = mutex.withLock {
        val compatibility = CastCompatibilityPolicy.evaluate(nextResource, device, clockMillis())
        if (!compatibility.compatible) {
            return@withLock incompatibleResult(compatibility.reason ?: "当前资源不兼容 DLNA 投屏")
        }
        val service = avServiceLocked()
            ?: return@withLock incompatibleResult("接收端缺少 AVTransport 控制服务")
        val myGeneration = generation
        val metadata = DlnaSoapEnvelope.didlMetadata(nextResource)
        when (val result = controlApi.setAvTransportUri(service, nextResource.uri, metadata)) {
            is DlnaSoapResult.Failure -> handleFailureLocked(result.error, myGeneration)
            is DlnaSoapResult.Success -> {
                resource = nextResource
                if (myGeneration == generation) {
                    wasPlayingBeforeDrop = false
                    wasPausedBeforeDrop = false
                }
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(
                        phase = DlnaSessionPhase.Connected,
                        positionMs = 0L,
                        durationMs = nextResource.durationMs ?: 0L,
                        transportState = "STOPPED",
                        attempt = 0,
                        retryDelayMs = 0L,
                        message = null,
                        canResume = false,
                    )
                }
                DlnaCommandResult.Success
            }
        }
    }

    suspend fun setVolume(percent: Int): DlnaCommandResult = mutex.withLock {
        val service = device.renderingControlService
            ?: return@withLock incompatibleResult("接收端不支持音量控制")
        when (val result = controlApi.setVolume(service, percent.coerceIn(0, 100))) {
            is DlnaSoapResult.Success -> DlnaCommandResult.Success
            is DlnaSoapResult.Failure -> DlnaCommandResult.Failure(result.error, recoverable = false)
        }
    }

    suspend fun syncPosition(): DlnaCommandResult = mutex.withLock {
        refreshPositionLocked(triggerReconnect = true)
    }

    /** Pulls the remote position, pauses/stops the receiver to avoid double audio, and hands back. */
    suspend fun disconnect(): DlnaHandover = mutex.withLock {
        val snapshot = _state.value
        val myGeneration = ++generation
        reconnectJob?.cancel()
        reconnectJob = null
        stopPollingLocked()
        var position = snapshot.positionMs
        var duration = snapshot.durationMs
        var wasPlaying = snapshot.phase == DlnaSessionPhase.Playing ||
            ((snapshot.phase == DlnaSessionPhase.Reconnecting ||
                snapshot.phase == DlnaSessionPhase.Disconnected ||
                snapshot.phase == DlnaSessionPhase.Failed) && wasPlayingBeforeDrop)
        var remoteStopped = false
        var reason: String? = null
        val service = avServiceLocked()
        val canQueryRemote = snapshot.phase in setOf(
            DlnaSessionPhase.Connecting,
            DlnaSessionPhase.Connected,
            DlnaSessionPhase.Playing,
            DlnaSessionPhase.Paused,
            DlnaSessionPhase.Reconnecting,
            DlnaSessionPhase.Failed,
        )
        if (service != null && canQueryRemote) {
            when (val info = controlApi.getTransportInfo(service)) {
                is DlnaSoapResult.Success -> {
                    val transport = DlnaSoapParser.parseTransportInfo(info.body)
                    if (transport != null) {
                        if (transport.isPlaying) {
                            wasPlaying = true
                        } else if (transport.isPaused || transport.isStopped) {
                            wasPlaying = false
                            remoteStopped = true
                        }
                    }
                }
                is DlnaSoapResult.Failure -> reason = info.error.message
            }
            when (val pos = controlApi.getPositionInfo(service)) {
                is DlnaSoapResult.Success -> {
                    val parsed = DlnaSoapParser.parsePositionInfo(pos.body)
                    if (parsed != null) {
                        position = parsed.positionMs.coerceAtLeast(0L)
                        if (parsed.durationMs > 0L) duration = parsed.durationMs
                    }
                }
                is DlnaSoapResult.Failure -> if (reason == null) reason = pos.error.message
            }
            if (snapshot.phase == DlnaSessionPhase.Reconnecting && reason == null) {
                reason = "重连期间由本地接管"
            }
            if (!remoteStopped) {
                val canPause = device.supportsAvTransportAction("Pause")
                val canStop = device.supportsAvTransportAction("Stop")
                val paused = canPause && controlApi.pause(service) is DlnaSoapResult.Success
                if (paused) {
                    remoteStopped = true
                } else {
                    val stopped = canStop && controlApi.stop(service) is DlnaSoapResult.Success
                    remoteStopped = stopped
                    if (!stopped && reason == null) {
                        reason = if (!canPause && !canStop) {
                            "接收端未声明暂停/停止控制，无法确认远端已停止"
                        } else {
                            "无法确认接收端已停止播放"
                        }
                    }
                }
            }
        } else if (snapshot.phase == DlnaSessionPhase.Stopped) {
            remoteStopped = true
        }
        // Do not resume local playback unless the remote is confirmed stopped, otherwise both
        // the phone and the TV could play audio simultaneously.
        if (!remoteStopped) wasPlaying = false
        wasPlayingBeforeDrop = false
        wasPausedBeforeDrop = false
        _state.update {
            if (myGeneration != generation) it else it.copy(
                phase = DlnaSessionPhase.Disconnected,
                positionMs = position,
                durationMs = duration,
                transportState = if (remoteStopped) "PAUSED_PLAYBACK" else snapshot.transportState,
                attempt = 0,
                retryDelayMs = 0L,
                message = reason,
                canResume = false,
            )
        }
        DlnaHandover(
            deviceUdn = device.udn,
            positionMs = position,
            durationMs = duration,
            wasPlaying = wasPlaying,
            remoteStopped = remoteStopped,
            reason = reason,
        )
    }

    fun close() {
        generation++
        reconnectJob?.cancel()
        reconnectJob = null
        stopPollingLocked()
        wasPlayingBeforeDrop = false
        wasPausedBeforeDrop = false
        _state.update {
            it.copy(
                phase = DlnaSessionPhase.Disconnected,
                transportState = "STOPPED",
                attempt = 0,
                retryDelayMs = 0L,
                canResume = false,
                message = "投屏会话已关闭",
            )
        }
    }

    private suspend fun connectLocked(rediscover: Boolean = false): DlnaCommandResult {
        val targetDevice = if (rediscover) {
            val resolver = deviceResolver
            if (resolver == null) {
                device
            } else {
                val candidate = runCatching { resolver.invoke(device.udn) }.getOrNull()
                if (candidate != null && candidate.udn == device.udn) candidate else device
            }
        } else {
            device
        }
        val targetResource = if (rediscover) {
            runCatching { resourceProvider?.invoke() }.getOrNull() ?: resource
        } else {
            resource
        }
        val compatibility = CastCompatibilityPolicy.evaluate(targetResource, targetDevice, clockMillis())
        if (!compatibility.compatible) {
            val reason = compatibility.reason ?: "当前资源不兼容 DLNA 投屏"
            return incompatibleLocked(reason)
        }
        val service = serviceFor(targetDevice)
            ?: return incompatibleLocked("接收端缺少 AVTransport 控制服务")
        device = targetDevice
        resource = targetResource
        val myGeneration = ++generation
        wasPlayingBeforeDrop = false
        wasPausedBeforeDrop = false
        reconnectJob?.cancel()
        reconnectJob = null
        stopPollingLocked()
        _state.update { current ->
            current.copy(
                phase = DlnaSessionPhase.Connecting,
                deviceUdn = targetDevice.udn,
                deviceName = targetDevice.friendlyName,
                attempt = 0,
                retryDelayMs = 0L,
                message = null,
                canResume = false,
                durationMs = targetResource.durationMs ?: current.durationMs,
            )
        }
        val metadata = DlnaSoapEnvelope.didlMetadata(targetResource)
        return when (val result = controlApi.setAvTransportUri(service, targetResource.uri, metadata)) {
            is DlnaSoapResult.Failure -> handleFailureLocked(result.error, myGeneration)
            is DlnaSoapResult.Success -> {
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(
                        phase = DlnaSessionPhase.Connected,
                        transportState = "STOPPED",
                        message = null,
                    )
                }
                DlnaCommandResult.Success
            }
        }
    }

    private suspend fun refreshPositionLocked(triggerReconnect: Boolean): DlnaCommandResult {
        val service = avServiceLocked()
            ?: return incompatibleResult("接收端缺少 AVTransport 控制服务")
        val myGeneration = generation
        return when (val result = controlApi.getPositionInfo(service)) {
            is DlnaSoapResult.Failure -> if (triggerReconnect) {
                handleFailureLocked(result.error, myGeneration)
            } else {
                DlnaCommandResult.Failure(result.error, isRecoverable(result.error))
            }
            is DlnaSoapResult.Success -> {
                val parsed = DlnaSoapParser.parsePositionInfo(result.body)
                    ?: return DlnaCommandResult.Failure(DlnaError.InvalidResponse(), recoverable = false)
                _state.update { current ->
                    if (myGeneration != generation) current else current.copy(
                        positionMs = parsed.positionMs.coerceAtLeast(0L),
                        durationMs = parsed.durationMs.takeIf { it > 0L } ?: current.durationMs,
                    )
                }
                DlnaCommandResult.Success
            }
        }
    }

    private fun handleFailureLocked(error: DlnaError, expectedGeneration: Long): DlnaCommandResult.Failure {
        if (expectedGeneration != generation) {
            return DlnaCommandResult.Failure(error, recoverable = false)
        }
        when (_state.value.phase) {
            DlnaSessionPhase.Playing -> wasPlayingBeforeDrop = true
            DlnaSessionPhase.Paused -> wasPausedBeforeDrop = true
            else -> Unit
        }
        val recoverable = isRecoverable(error)
        if (!recoverable) {
            _state.update { current ->
                current.copy(
                    phase = DlnaSessionPhase.Failed,
                    attempt = 0,
                    retryDelayMs = 0L,
                    message = error.message,
                    canResume = false,
                )
            }
            return DlnaCommandResult.Failure(error, recoverable = false)
        }
        val current = _state.value
        if (current.phase == DlnaSessionPhase.Disconnected || current.phase == DlnaSessionPhase.Idle) {
            return DlnaCommandResult.Failure(error, recoverable = false)
        }
        if (reconnectPolicy.maxAttempts <= 0) {
            _state.update {
                it.copy(
                    phase = DlnaSessionPhase.Disconnected,
                    message = "连接已断开：${error.message}",
                    canResume = true,
                )
            }
            return DlnaCommandResult.Failure(error, recoverable = true)
        }
        val attempt = if (current.phase == DlnaSessionPhase.Reconnecting) {
            (current.attempt + 1).coerceAtLeast(1)
        } else {
            1
        }
        val retryDelay = reconnectPolicy.delayMillis(attempt)
        stopPollingLocked()
        _state.update {
            it.copy(
                phase = DlnaSessionPhase.Reconnecting,
                attempt = attempt,
                retryDelayMs = retryDelay,
                message = error.message,
                canResume = true,
            )
        }
        val myGeneration = generation
        reconnectJob?.cancel()
        reconnectJob = scope.launch { reconnectLoop(myGeneration, attempt) }
        return DlnaCommandResult.Failure(error, recoverable = true)
    }

    private suspend fun reconnectLoop(expectedGeneration: Long, startAttempt: Int) {
        var lastError = _state.value.message
        for (attempt in startAttempt..reconnectPolicy.maxAttempts) {
            if (expectedGeneration != generation || _state.value.phase != DlnaSessionPhase.Reconnecting) return
            val waitMs = if (attempt == startAttempt) {
                _state.value.retryDelayMs.coerceAtLeast(0L)
            } else {
                reconnectPolicy.delayMillis(attempt)
            }
            if (attempt > startAttempt) {
                _state.update { current ->
                    if (expectedGeneration != generation) current else current.copy(
                        phase = DlnaSessionPhase.Reconnecting,
                        attempt = attempt,
                        retryDelayMs = waitMs,
                        message = lastError,
                    )
                }
            }
            delay(waitMs)
            if (expectedGeneration != generation || _state.value.phase != DlnaSessionPhase.Reconnecting) return

            val resolver = deviceResolver
            val resolved: DlnaDevice = if (resolver != null) {
                val candidate = runCatching { resolver.invoke(device.udn) }.getOrNull()
                if (candidate == null || candidate.udn != device.udn) {
                    lastError = "未能重新发现同一接收端 (${device.udn})"
                    continue
                }
                candidate
            } else {
                device
            }
            val nextResource = runCatching { resourceProvider?.invoke() }.getOrNull() ?: resource
            if (expectedGeneration != generation) return
            val compatibility = CastCompatibilityPolicy.evaluate(nextResource, resolved, clockMillis())
            if (!compatibility.compatible) {
                failReconnect(expectedGeneration, compatibility.reason ?: "投屏资源已不兼容", canResume = true)
                return
            }
            val service = serviceFor(resolved)
            if (service == null) {
                lastError = "接收端缺少 AVTransport 控制服务"
                continue
            }
            val resumePosition = _state.value.positionMs.coerceAtLeast(0L)
            val setResult = controlApi.setAvTransportUri(service, nextResource.uri, DlnaSoapEnvelope.didlMetadata(nextResource))
            if (expectedGeneration != generation) return
            if (setResult is DlnaSoapResult.Failure) {
                if (!isRecoverable(setResult.error)) {
                    failReconnect(expectedGeneration, setResult.error.message, canResume = false)
                    return
                }
                lastError = setResult.error.message
                continue
            }
            val shouldResumePlayback = wasPlayingBeforeDrop
            val shouldRemainPaused = !shouldResumePlayback && wasPausedBeforeDrop
            val canSeek = resolved.supportsAvTransportAction("Seek")
            var seekOk = resumePosition <= 0L
            var notice: String? = null
            if (shouldResumePlayback) {
                val playResult = controlApi.play(service)
                if (expectedGeneration != generation) return
                if (playResult is DlnaSoapResult.Failure) {
                    if (!isRecoverable(playResult.error)) {
                        failReconnect(expectedGeneration, playResult.error.message, canResume = false)
                        return
                    }
                    lastError = playResult.error.message
                    continue
                }
                if (resumePosition > 0L && canSeek) {
                    val seekResult = controlApi.seek(service, resumePosition)
                    if (expectedGeneration != generation) return
                    if (seekResult is DlnaSoapResult.Failure) {
                        if (!isRecoverable(seekResult.error)) {
                            failReconnect(expectedGeneration, seekResult.error.message, canResume = false)
                            return
                        }
                        lastError = seekResult.error.message
                        runCatching { controlApi.stop(service) }
                        continue
                    }
                    seekOk = true
                }
            } else if (resumePosition > 0L && canSeek) {
                val seekResult = controlApi.seek(service, resumePosition)
                if (expectedGeneration != generation) return
                seekOk = seekResult is DlnaSoapResult.Success
                if (!seekOk) notice = "恢复投屏会话后无法定位到上次位置"
            }
            if (resumePosition > 0L && !canSeek) {
                notice = if (shouldResumePlayback) {
                    "接收端不支持 Seek，已从起点继续播放"
                } else {
                    "接收端不支持 Seek，恢复后将从起点开始"
                }
            }
            val restoredPosition = if (seekOk) resumePosition else 0L
            device = resolved
            resource = nextResource
            wasPlayingBeforeDrop = shouldResumePlayback
            wasPausedBeforeDrop = shouldRemainPaused
            _state.update { current ->
                if (expectedGeneration != generation) current else current.copy(
                    phase = when {
                        shouldResumePlayback -> DlnaSessionPhase.Playing
                        shouldRemainPaused -> DlnaSessionPhase.Paused
                        else -> DlnaSessionPhase.Connected
                    },
                    deviceUdn = resolved.udn,
                    deviceName = resolved.friendlyName,
                    positionMs = restoredPosition,
                    durationMs = nextResource.durationMs ?: current.durationMs,
                    transportState = when {
                        shouldResumePlayback -> "PLAYING"
                        shouldRemainPaused -> "PAUSED_PLAYBACK"
                        else -> "STOPPED"
                    },
                    attempt = attempt,
                    retryDelayMs = 0L,
                    message = notice,
                    canResume = false,
                )
            }
            if (shouldResumePlayback) startPollingLocked(expectedGeneration) else stopPollingLocked()
            return
        }
        failReconnect(expectedGeneration, lastError ?: "接收端连接已断开", canResume = true)
    }

    private fun failReconnect(expectedGeneration: Long, message: String, canResume: Boolean) {
        if (expectedGeneration != generation) return
        stopPollingLocked()
        _state.update { current ->
            if (expectedGeneration != generation) current else current.copy(
                phase = DlnaSessionPhase.Disconnected,
                attempt = 0,
                retryDelayMs = 0L,
                message = message,
                canResume = canResume,
            )
        }
    }

    private fun startPollingLocked(myGeneration: Long) {
        stopPollingLocked()
        if (pollingIntervalMillis <= 0L) return
        pollJob = scope.launch {
            while (isActive && myGeneration == generation && _state.value.phase == DlnaSessionPhase.Playing) {
                delay(pollingIntervalMillis)
                if (myGeneration != generation || _state.value.phase != DlnaSessionPhase.Playing) break
                mutex.withLock {
                    if (myGeneration == generation && _state.value.phase == DlnaSessionPhase.Playing) {
                        refreshPositionLocked(triggerReconnect = true)
                    }
                }
            }
        }
    }

    private fun stopPollingLocked() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun incompatibleLocked(reason: String): DlnaCommandResult.Incompatible {
        _state.update {
            it.copy(
                phase = DlnaSessionPhase.Failed,
                attempt = 0,
                retryDelayMs = 0L,
                message = reason,
                canResume = false,
            )
        }
        return DlnaCommandResult.Incompatible(reason)
    }

    private fun incompatibleResult(reason: String): DlnaCommandResult.Incompatible =
        DlnaCommandResult.Incompatible(reason)

    private fun avServiceLocked(): DlnaService? = serviceFor(device)

    private fun serviceFor(target: DlnaDevice): DlnaService? =
        target.avTransportService ?: target.controlUrl.takeIf { it.isNotBlank() }?.let { url ->
            DlnaService(
                serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
                serviceId = "AVTransport",
                controlUrl = url,
            )
        }

    private fun isRecoverable(error: DlnaError): Boolean = when (error) {
        is DlnaError.Timeout, is DlnaError.Network, is DlnaError.Closed -> true
        is DlnaError.Http -> error.status == 408 || error.status == 429 || error.status in 500..599
        is DlnaError.SoapFault,
        is DlnaError.Incompatible,
        is DlnaError.InvalidResponse,
        -> false
    }
}
