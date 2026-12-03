package com.canon.multicampro.data.session

import android.os.SystemClock
import android.util.Log
import com.canon.multicampro.data.driver.ICameraDriver
import com.canon.multicampro.data.policy.ReconnectPolicy
import com.canon.multicampro.domain.model.CameraEndpointConfig
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.ConnectionPhase
import com.canon.multicampro.domain.model.WifiConnectionPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serialized Per-Slot Camera Session Actor (V21 + v4.0.0 Hardened).
 * Guarantees:
 * - Idempotent connect() unless force == true (prevents discovery from resetting live sessions).
 * - Always closes superseded/previous drivers inside NonCancellable blocks (zero socket/USB leaks).
 * - Monotonic-clock Watchdog + ReconnectPolicy supervision + Unexpected REC-Drop alarm detection.
 */
class CameraSessionActor(
    val slotIndex: Int,
    private val scope: CoroutineScope,
    private val driverFactory: (CameraEndpointConfig, CameraProtocol) -> ICameraDriver,
    private val policy: ReconnectPolicy = ReconnectPolicy(),
    private val onIdentityClaimed: (slotIndex: Int, identityKey: String) -> Boolean,
    private val onUnexpectedRecStop: (slotIndex: Int) -> Unit,
    private val maxTargetFps: () -> Int = { 30 }
) {
    private val _state = MutableStateFlow(
        CameraSlotState(slotIndex = slotIndex, label = "CAM ${'A' + slotIndex}")
    )
    val state: StateFlow<CameraSlotState> = _state.asStateFlow()

    private val lifecycleMutex = Mutex()
    @Volatile private var activeDriver: ICameraDriver? = null
    private var activeJob: Job? = null
    private var currentConfig: CameraEndpointConfig? = null

    suspend fun connect(config: CameraEndpointConfig, force: Boolean = false) = lifecycleMutex.withLock {
        val current = _state.value
        val sameTarget = currentConfig == config
        if (!force && sameTarget && (current.phase == ConnectionPhase.CONNECTING ||
                current.phase == ConnectionPhase.LIVE ||
                current.phase == ConnectionPhase.RECONNECTING)
        ) {
            return@withLock
        }

        activeJob?.cancelAndJoin()
        currentConfig = config
        _state.update { it.copy(label = config.label, host = config.host, phase = ConnectionPhase.CONNECTING,
            lastFrameJpeg = null, telemetry = com.canon.multicampro.domain.model.CameraTelemetry(),
            statusMessage = "CONNECTING...", unexpectedRecStopAlarm = false) }
        activeJob = scope.launch {
            try {
                runSupervisedSession(config)
            } finally {
                closeCurrentDriverSafely()
            }
        }
    }

    private suspend fun runSupervisedSession(config: CameraEndpointConfig) {
        var attempt = 0
        var wasLive = false
        var outageStartMs = SystemClock.elapsedRealtime()
        var preferredProtocol: CameraProtocol? = null
        var lastFailure = "No response"

        while (currentCoroutineContext().isActive) {
            attempt++
            val phase = if (wasLive) ConnectionPhase.RECONNECTING else ConnectionPhase.CONNECTING
            _state.update {
                it.copy(
                    label = config.label,
                    host = config.host,
                    phase = phase,
                    reconnectAttempt = attempt,
                    statusMessage = if (attempt > 1 || wasLive) "RETRY $attempt: $lastFailure" else "CONNECTING..."
                )
            }

            val candidates = WifiConnectionPlan.candidates(config.protocol, preferredProtocol, config.host)
            val failures = mutableListOf<String>()
            var connectedDriver: ICameraDriver? = null

            for (proto in candidates) {
                val port = WifiConnectionPlan.portFor(config, proto)
                val target = if (proto == CameraProtocol.USB_PTP) "USB" else "${proto.name}:$port"
                _state.update { it.copy(statusMessage = "TRY $target ($attempt)") }
                var candidate: ICameraDriver? = null
                try {
                    val driver = driverFactory(config.copy(port = port), proto)
                    candidate = driver
                    if (driver is com.canon.multicampro.data.driver.PtpIpDriver) {
                        driver.onConnectionStage = { stage ->
                            _state.update { it.copy(statusMessage = stage) }
                            Log.i("CanonConnect", "slot=$slotIndex $stage")
                        }
                    }
                    val initialTelemetry = driver.connect()
                    if (!onIdentityClaimed(slotIndex, driver.identityKey)) {
                        withContext(NonCancellable) { runCatching { candidate?.close() } }
                        _state.update {
                            it.copy(
                                phase = ConnectionPhase.DISCONNECTED,
                                statusMessage = "ALREADY ASSIGNED TO ANOTHER SLOT"
                            )
                        }
                        return
                    }
                    connectedDriver = driver
                    preferredProtocol = proto
                    activeDriver = driver
                    _state.update {
                        it.copy(
                            activeProtocol = proto,
                            phase = ConnectionPhase.CONNECTING,
                            reconnectAttempt = attempt,
                            telemetry = initialTelemetry,
                            statusMessage = "SESSION OPEN — WAITING FOR FRAME"
                        )
                    }
                    break
                } catch (ce: CancellationException) {
                    withContext(NonCancellable) { runCatching { candidate?.close() } }
                    throw ce
                } catch (e: Exception) {
                    val detail = e.message ?: e.javaClass.simpleName
                    val summary = when {
                        proto == CameraProtocol.PTP_IP -> detail.take(180)
                        detail.contains("timeout", ignoreCase = true) || detail.contains("timed out", ignoreCase = true) || detail.contains("after 4000ms") || detail.contains("after 8000ms") -> "timeout"
                        detail.contains("refused", ignoreCase = true) -> "refused"
                        detail.contains("pairing", ignoreCase = true) -> detail.take(180)
                        else -> detail.take(100)
                    }
                    failures += "$target $summary"
                    lastFailure = failures.joinToString("\n")
                    Log.w("CanonConnect", "slot=$slotIndex target=$target: $detail")
                    _state.update { it.copy(statusMessage = lastFailure) }
                    withContext(NonCancellable) { runCatching { candidate?.close() } }
                }
            }

            if (connectedDriver != null) {
                try {
                    streamUntilStallOrError(connectedDriver)
                } catch (ce: CancellationException) {
                    closeCurrentDriverSafely()
                    throw ce
                } catch (e: Exception) {
                    lastFailure = e.message ?: e.javaClass.simpleName
                    Log.w("CanonUsbHandshake", "slot=$slotIndex stream: $lastFailure")
                }
                if (_state.value.phase == ConnectionPhase.LIVE) {
                    wasLive = true
                    outageStartMs = SystemClock.elapsedRealtime()
                    attempt = 0
                }
                closeCurrentDriverSafely()
            }

            val elapsedOutage = SystemClock.elapsedRealtime() - outageStartMs
            val isUsb = candidates == listOf(CameraProtocol.USB_PTP)
            if (!policy.canContinueReconnecting(attempt + 1, elapsedOutage, wasLive, isUsb)) {
                _state.update {
                    it.copy(
                        phase = ConnectionPhase.ERROR,
                        statusMessage = "CONNECTION FAILED: $lastFailure"
                    )
                }
                return
            }

            delay(policy.nextBackoffDelayMs(attempt + 1))
        }
    }

    private suspend fun streamUntilStallOrError(driver: ICameraDriver) = coroutineScope {
        val lastGoodFrameMs = java.util.concurrent.atomic.AtomicLong(SystemClock.elapsedRealtime())
        var previousRecState = _state.value.telemetry.isRecording
        var lastPublishMs = 0L

        val watchdog = launch {
            while (isActive) {
                delay(250L)
                val stalledMs = SystemClock.elapsedRealtime() - lastGoodFrameMs.get()
                if (policy.shouldTriggerReconnect(stalledMs)) {
                    throw IllegalStateException("Frame watchdog: ${stalledMs}ms without a frame")
                }
            }
        }
        try {
            driver.streamFramesAndTelemetry().collect { (frame, telemetry) ->
                val nowMs = SystemClock.elapsedRealtime()
                if (frame != null && frame.isNotEmpty()) {
                    lastGoodFrameMs.set(nowMs)
                }

                val stalledMs = nowMs - lastGoodFrameMs.get()
                if (policy.shouldTriggerReconnect(stalledMs)) {
                    throw IllegalStateException("Monotonic Frame Watchdog triggered after ${stalledMs}ms")
                }

                val droppedRec = previousRecState && !telemetry.isRecording && _state.value.telemetry.isRecording
                previousRecState = telemetry.isRecording
                if (droppedRec) {
                    onUnexpectedRecStop(slotIndex)
                }

                val publishFrame = frame?.isNotEmpty() == true && nowMs - lastPublishMs >= 1000L / maxTargetFps().coerceAtLeast(1)
                if (publishFrame) lastPublishMs = nowMs
                _state.update { current ->
                    current.copy(
                        telemetry = telemetry,
                        phase = if (publishFrame) ConnectionPhase.LIVE else current.phase,
                        reconnectAttempt = if (publishFrame) 0 else current.reconnectAttempt,
                        lastFrameJpeg = if (publishFrame) frame else current.lastFrameJpeg,
                        unexpectedRecStopAlarm = current.unexpectedRecStopAlarm || droppedRec,
                        statusMessage = if (current.phase != ConnectionPhase.LIVE && !publishFrame) {
                            "SESSION OPEN — WAITING FOR FRAME"
                        } else if (policy.isStreamStale(stalledMs)) {
                            "FRAME STALL (${stalledMs}ms)"
                        } else {
                            "LIVE • ${driver.protocol.displayName}"
                        }
                    )
                }
            }
        } finally {
            watchdog.cancelAndJoin()
        }
    }

    suspend fun setRecording(start: Boolean) = withContext(Dispatchers.IO) {
        val driver = activeDriver ?: throw IllegalStateException("Camera is not connected")
        driver.setRecording(start)
        if (activeDriver !== driver) throw IllegalStateException("Camera session changed during command")
        _state.update {
            it.copy(
                telemetry = it.telemetry.copy(isRecording = start),
                unexpectedRecStopAlarm = if (start) false else it.unexpectedRecStopAlarm
            )
        }
    }

    suspend fun triggerShutter() = withContext(Dispatchers.IO) {
        activeDriver?.triggerShutter() ?: throw IllegalStateException("Camera is not connected")
    }

    suspend fun triggerTouchAf(x: Float, y: Float) = withContext(Dispatchers.IO) {
        activeDriver?.triggerTouchAf(x, y) ?: throw IllegalStateException("Camera is not connected")
    }

    suspend fun setExposure(key: String, value: String) = withContext(Dispatchers.IO) {
        activeDriver?.setExposure(key, value) ?: throw IllegalStateException("Camera is not connected")
    }

    suspend fun refreshStatus() = withContext(Dispatchers.IO) {
        val driver = activeDriver ?: error("Camera is not connected")
        driver.refreshStatus()
    }

    fun toggleMasterSyncSelection() {
        _state.update { it.copy(isSelectedForMasterSync = !it.isSelectedForMasterSync) }
    }

    fun acknowledgeRecAlarm() {
        _state.update { it.copy(unexpectedRecStopAlarm = false) }
    }

    suspend fun disconnect() = lifecycleMutex.withLock {
        currentConfig = null
        activeJob?.cancelAndJoin()
        activeJob = null
        closeCurrentDriverSafely()
        _state.value = CameraSlotState(slotIndex = slotIndex, label = "CAM ${'A' + slotIndex}")
    }

    private suspend fun closeCurrentDriverSafely() {
        val driver = activeDriver
        activeDriver = null
        if (driver != null) {
            withContext(NonCancellable) {
                runCatching { driver.close() }
            }
        }
    }

    companion object {
        fun resolveProtocolCandidates(
            configured: CameraProtocol,
            stickyProtocol: CameraProtocol?
        ): List<CameraProtocol> {
            return WifiConnectionPlan.candidates(configured, stickyProtocol)
        }
    }
}
