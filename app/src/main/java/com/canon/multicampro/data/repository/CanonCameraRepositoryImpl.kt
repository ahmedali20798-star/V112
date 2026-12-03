package com.canon.multicampro.data.repository

import android.content.Context
import com.canon.multicampro.data.driver.PtpIpDriver
import com.canon.multicampro.data.driver.CcapiDriver
import com.canon.multicampro.data.driver.ICameraDriver
import com.canon.multicampro.data.driver.UsbPtpHardenedDriver
import com.canon.multicampro.data.driver.XcCinemaDriver
import com.canon.multicampro.data.guard.ThermalAndAlertGuard
import com.canon.multicampro.data.network.NetworkBinder
import com.canon.multicampro.data.session.CameraSessionActor
import com.canon.multicampro.domain.model.CameraEndpointConfig
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.ConnectionPhase
import com.canon.multicampro.domain.model.TakeLogEntry
import com.canon.multicampro.domain.model.ThermalStateLevel
import com.canon.multicampro.domain.repository.CameraControlRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class CanonCameraRepositoryImpl(
    context: Context
) : CameraControlRepository {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val networkBinder = NetworkBinder(appContext)
    private val guard = ThermalAndAlertGuard(appContext).apply { acquireStudioWakeLock() }

    private val claimedIdentities = ConcurrentHashMap<String, Int>()
    private val takeCounter = AtomicInteger(0)
    private var currentTakeStartMillis: Long? = null

    private val actors: List<CameraSessionActor> = (0 until 4).map { idx ->
        CameraSessionActor(
            slotIndex = idx,
            scope = scope,
            driverFactory = ::createDriver,
            onIdentityClaimed = { slot, identity -> claimIdentity(slot, identity) },
            onUnexpectedRecStop = { guard.triggerRecDropHapticAlarm() },
            maxTargetFps = { _thermalState.value.maxTargetFps }
        )
    }

    private val _slots = MutableStateFlow(actors.map { it.state.value })
    override val slots: StateFlow<List<CameraSlotState>> = _slots.asStateFlow()

    private val _takeLogs = MutableStateFlow<List<TakeLogEntry>>(emptyList())
    override val takeLogs: StateFlow<List<TakeLogEntry>> = _takeLogs.asStateFlow()

    private val _thermalState = MutableStateFlow(ThermalStateLevel.NOMINAL)
    override val thermalState: StateFlow<ThermalStateLevel> = _thermalState.asStateFlow()

    init {
        scope.launch {
            combine(actors.map { it.state }) { states -> states.toList() }
                .collect { _slots.value = it }
        }
        scope.launch {
            while (isActive) {
                _thermalState.value = guard.queryThermalLevel()
                delay(5_000L)
            }
        }
    }

    private val ptpIpGuid: ByteArray by lazy {
        val prefs = appContext.getSharedPreferences("ptpip_identity", Context.MODE_PRIVATE)
        val id = prefs.getString("guid", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("guid", it).commit()
        }
        val uuid = java.util.UUID.fromString(id)
        java.nio.ByteBuffer.allocate(16).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).array()
    }

    private fun createDriver(config: CameraEndpointConfig, protocol: CameraProtocol): ICameraDriver {
        if (protocol == CameraProtocol.USB_PTP) return UsbPtpHardenedDriver(appContext, config.host)
        if (protocol == CameraProtocol.PTP_IP) {
            return PtpIpDriver(config.host, config.port, networkBinder.createBoundSocketFactory(config.host), ptpIpGuid)
        }
        val client = networkBinder.buildBoundOkHttpClient(
            host = config.host,
            username = config.username,
            password = config.password
        )
        return when (protocol) {
            CameraProtocol.CCAPI -> CcapiDriver(config.host, config.port, client)
            CameraProtocol.XC_CINEMA -> XcCinemaDriver(config.host, config.port, client)
            CameraProtocol.USB_PTP -> UsbPtpHardenedDriver(appContext, config.host)
            else -> CcapiDriver(config.host, config.port, client)
        }
    }

    private fun claimIdentity(slotIndex: Int, identityKey: String): Boolean {
        claimedIdentities.entries.removeIf { it.value == slotIndex && it.key != identityKey }
        val existing = claimedIdentities.putIfAbsent(identityKey, slotIndex)
        return existing == null || existing == slotIndex
    }

    override suspend fun connectSlot(config: CameraEndpointConfig, force: Boolean) {
        val idx = config.slotIndex.coerceIn(0, 3)
        actors[idx].connect(config, force)
    }

    override suspend fun disconnectSlot(slotIndex: Int) {
        val idx = slotIndex.coerceIn(0, 3)
        claimedIdentities.entries.removeIf { it.value == idx }
        actors[idx].disconnect()
    }

    override fun toggleMasterSyncSelection(slotIndex: Int) {
        actors[slotIndex.coerceIn(0, 3)].toggleMasterSyncSelection()
    }

    override suspend fun triggerMasterRecord(start: Boolean) {
        val targets = actors.filter {
            val s = it.state.value
            s.phase == ConnectionPhase.LIVE && s.isSelectedForMasterSync
        }
        if (targets.isEmpty()) throw IllegalStateException("No live cameras selected")
        val successful = coroutineScope {
            targets.map { actor ->
                async {
                    try {
                        actor.setRecording(start)
                        actor
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        if (successful.isEmpty()) throw IllegalStateException("Recording command failed on all cameras")
        if (start && successful.isNotEmpty()) {
            currentTakeStartMillis = System.currentTimeMillis()
        } else if (!start && currentTakeStartMillis != null) {
            val startMs = currentTakeStartMillis ?: System.currentTimeMillis()
            currentTakeStartMillis = null
            val durationSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(1L)
            val takeNum = takeCounter.incrementAndGet()
            val camLabels = successful.joinToString("+") { it.state.value.label }
            val isoTime = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(startMs).atOffset(ZoneOffset.UTC))
            _takeLogs.update { logs ->
                listOf(
                    TakeLogEntry(
                        takeNumber = takeNum,
                        timestampIso = isoTime,
                        timecodeStart = formatTimecode(startMs),
                        durationSec = durationSec,
                        activeCameras = camLabels
                    )
                ) + logs
            }
        }
        if (successful.size != targets.size) {
            throw IllegalStateException("Recording command succeeded on ${successful.size}/${targets.size} cameras")
        }
    }

    override suspend fun triggerSlotRecord(slotIndex: Int, start: Boolean) {
        actors[slotIndex.coerceIn(0, 3)].setRecording(start)
    }

    override suspend fun triggerMasterShutter() {
        val targets = actors.filter {
            val s = it.state.value
            s.phase == ConnectionPhase.LIVE && s.isSelectedForMasterSync
        }
        if (targets.isEmpty()) throw IllegalStateException("No live cameras selected")
        val completed = coroutineScope {
            targets.map { actor ->
                async {
                    try { actor.triggerShutter(); true }
                    catch (ce: CancellationException) { throw ce }
                    catch (_: Exception) { false }
                }
            }.awaitAll().count { it }
        }
        if (completed != targets.size) throw IllegalStateException("Shutter command succeeded on $completed/${targets.size} cameras")
    }

    override suspend fun triggerTouchAf(slotIndex: Int, normalizedX: Float, normalizedY: Float) {
        actors[slotIndex.coerceIn(0, 3)].triggerTouchAf(normalizedX, normalizedY)
    }

    override suspend fun setExposureParameter(slotIndex: Int, key: String, value: String) {
        actors[slotIndex.coerceIn(0, 3)].setExposure(key, value)
    }

    override suspend fun refreshCameraStatus(slotIndex: Int) {
        actors[slotIndex.coerceIn(0, 3)].refreshStatus()
    }

    override fun acknowledgeRecAlarm(slotIndex: Int) {
        actors[slotIndex.coerceIn(0, 3)].acknowledgeRecAlarm()
    }

    override fun toggleGoodTake(takeNumber: Int) {
        _takeLogs.update { list ->
            list.map { if (it.takeNumber == takeNumber) it.copy(isGoodTake = !it.isGoodTake) else it }
        }
    }

    override fun exportTakeLogsCsv(): String {
        val sb = StringBuilder("Marker Name,Description,In,Out,Duration,Marker Type\n")
        for (entry in _takeLogs.value.reversed()) {
            val tag = if (entry.isGoodTake) "[GOOD] " else ""
            sb.append("Take ${entry.takeNumber},")
                .append("\"$tag${entry.activeCameras} (${entry.timestampIso})\",")
                .append("${entry.timecodeStart},")
                .append("${entry.timecodeStart},")
                .append("00:00:${entry.durationSec.toString().padStart(2, '0')}:00,")
                .append(if (entry.isGoodTake) "Green\n" else "Comment\n")
        }
        return sb.toString()
    }

    override fun shutdown() {
        guard.releaseStudioWakeLock()
        networkBinder.shutdown()
        scope.cancel()
    }

    private fun formatTimecode(epochMs: Long): String {
        val totalSec = (epochMs / 1000L) % 86400L
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return "%02d:%02d:%02d:00".format(h, m, s)
    }
}
