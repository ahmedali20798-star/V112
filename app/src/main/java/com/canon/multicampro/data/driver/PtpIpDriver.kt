package com.canon.multicampro.data.driver

import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraTelemetry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** Experimental Canon EOS PTP/IP transport, with a bounded smartphone-mode startup probe. No CCAPI activation required.
 * Protocol framing reference: libgphoto2 camlibs/ptp2/ptpip.c.
 * Recording and autofocus intentionally disabled until hardware verification. Exposure uses explicit Canon property codes.
 */
class PtpIpDriver(
    private val host: String,
    private val port: Int,
    private val socketFactory: SocketFactory,
    private val guid: ByteArray
) : ICameraDriver {
    override val protocol = CameraProtocol.PTP_IP
    private var cameraGuid: String? = null
    override val identityKey get() = cameraGuid?.let { "ptpip-guid:$it" } ?: "ptpip://$host:$port"
    internal var onConnectionStage: (String) -> Unit = {}
    private val busMutex = Mutex()
    private var command: Socket? = null
    private var event: Socket? = null
    private var tx = 0
    private var open = false
    private var healthy = false
    private var firstFrame: ByteArray? = null
    private var oldMode: Int? = null
    private var oldOutput: Int? = null
    private var changedMode = false
    private var changedOutput = false
    private var startupTrace = ""
    @Volatile private var telemetry = CameraTelemetry(modelName = "Canon PTP/IP", shutterSpeed = "—", aperture = "—", iso = "—", whiteBalance = "—", batteryLevel = "—")

    private fun socket(): Socket {
        val parts = host.trim().split('.').map { it.toIntOrNull() ?: -1 }
        require(parts.size == 4 && parts.all { it in 0..255 }) { "PTP/IP requires the camera IPv4 address" }
        require(port in 1..65535)
        val address = InetAddress.getByAddress(parts.map { it.toByte() }.toByteArray())
        val s = socketFactory.createSocket()
        try {
            s.connect(InetSocketAddress(address, port), 8000)
            s.tcpNoDelay = true
            s.soTimeout = 30000
            return s
        } catch (e: Exception) {
            s.close()
            throw IOException("PTP/IP TCP $host:$port: ${e.message}", e)
        }
    }

    override suspend fun connect(): CameraTelemetry {
        try {
            onConnectionStage("PTP/IP: TCP $host:$port")
            val c = socket().also { command = it }
            onConnectionStage("PTP/IP: confirm pairing on camera (up to 30s)")
            val pairing = PtpPairingHandshake.command(c, guid)
            val connectionId = pairing.connectionId
            val cameraName = pairing.cameraName
            cameraGuid = pairing.guid
            onConnectionStage("PTP/IP: pairing acknowledged; opening event channel")
            val e = socket().also { event = it }
            PtpPairingHandshake.event(e, connectionId)
            c.soTimeout = 5000
            e.soTimeout = 0
            Thread({ drainEvents(e) }, "CanonPtpIpEvents").apply { isDaemon = true; start() }
            onConnectionStage("PTP/IP: opening camera session")
            tx = 0
            checked(0x1002, intArrayOf(1))
            open = true
            onConnectionStage("PTP/IP: session accepted; initializing remote mode")
            val init = PtpStartup.initialize { op, params ->
                val code = transact(op, params).code
                startupTrace += " ${op.toString(16)}=${code.toString(16)}"
                onConnectionStage("PTP/IP:$startupTrace")
                code
            }
            val props = pollEvents()
            oldMode = props[0xD1B1]
            oldOutput = props[0xD1B0]
            if (init == PtpStartup.Mode.REMOTE_UNCONFIRMED) {
                // Smartphone sessions can reject PC remote mode. Test whether preview is
                // already available before writing any settings; this is not a pairing bypass.
                onConnectionStage("PTP/IP: remote mode rejected; probing existing EVF")
                val probe = transact(0x9153, intArrayOf(0x00200000, 0, 0))
                startupTrace += " probe9153=${probe.code.toString(16)}"
                if (probe.code == 0x2001) firstFrame = probe.data?.let(EvfJpegParser::extract)
                if (firstFrame == null) {
                    if (!PtpStartup.canProbeEvf(probe.code)) throw IOException("EVF probe rejected 0x${probe.code.toString(16)}")
                    // Only write reversible, known EVF properties in this experimental path.
                    if (oldMode == null || oldOutput == null) throw IOException("EVF state unavailable; cannot safely initialize preview")
                    if (oldMode != 1) { property(0xD1B1, 1); changedMode = true }
                    if (oldOutput!! and 1.inv() == 0) { property(0xD1B0, 2); changedOutput = true }
                }
            } else {
                // Preserve the pre-existing EOS Utility path.
                if (oldMode != 1) { property(0xD1B1, 1); changedMode = true }
                if (oldOutput == null || oldOutput!! and 1.inv() == 0) { property(0xD1B0, 2); changedOutput = true }
            }
            onConnectionStage("PTP/IP: session open; waiting for first EVF JPEG")
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12)
            while (System.nanoTime() < deadline && firstFrame == null) {
                pollEvents()
                firstFrame = frame()
                if (firstFrame == null) delay(150)
            }
            if (firstFrame == null) throw IOException("PTP/IP EVF: no JPEG after startup; confirm camera pairing and shooting mode")
            telemetry = telemetry.copy(modelName = cameraName, serialOrIdentity = identityKey)
            return telemetry
        } catch (e: Exception) {
            close()
            if (e is kotlinx.coroutines.CancellationException) throw e
            if (startupTrace.isNotEmpty()) throw IOException("PTP/IP startup:$startupTrace; ${e.message}", e)
            throw e
        }
    }

    private fun drainEvents(s: Socket) {
        try {
            while (!s.isClosed) {
                val packet = PtpIpWire.read(s)
                if (packet.type == 13) PtpIpWire.send(s, 14, byteArrayOf())
            }
        } catch (_: IOException) {
            if (!s.isClosed) runCatching { command?.close() }
        }
    }

    private fun transact(op: Int, params: IntArray = intArrayOf(), data: ByteArray? = null): PtpIpWire.Result {
        val c = command ?: throw IOException("PTP/IP command channel closed")
        healthy = false
        val result = PtpIpWire.transact(c, op, tx++, params, data)
        healthy = true
        return result
    }
    private fun checked(op: Int, params: IntArray = intArrayOf(), data: ByteArray? = null): ByteArray? {
        val r = transact(op, params, data)
        if (r.code != 0x2001) throw IOException("PTP/IP op=0x${op.toString(16)} rejected: 0x${r.code.toString(16)}")
        return r.data
    }
    private suspend fun property(id: Int, value: Int) {
        repeat(3) {
            val r = transact(0x9110, data = PtpIpWire.ints(12, id, value))
            if (r.code == 0x2001) return
            if (!EvfReadiness.isTransient(r.code)) throw IOException("PTP/IP property 0x${id.toString(16)} rejected: 0x${r.code.toString(16)}")
            delay(150)
            pollEvents()
        }
        throw IOException("PTP/IP property 0x${id.toString(16)} not ready")
    }
    private fun pollEvents(): Map<Int, Int> {
        val r = transact(0x9116)
        if (EvfReadiness.isTransient(r.code)) return emptyMap()
        if (r.code != 0x2001) throw IOException("PTP/IP GetEvent rejected: 0x${r.code.toString(16)}")
        val payload = r.data ?: return emptyMap()
        telemetry = EosControls.update(telemetry, EosControls.eventValues(payload))
        return EvfReadiness.eventProperties(payload)
    }
    private fun frame(): ByteArray? {
        val r = transact(0x9153, intArrayOf(0x00200000, 0, 0))
        if (EvfReadiness.isTransient(r.code)) return null
        if (r.code != 0x2001) throw IOException("PTP/IP EVF rejected: 0x${r.code.toString(16)}")
        return r.data?.let(EvfJpegParser::extract)
    }
    override fun streamFramesAndTelemetry(): Flow<Pair<ByteArray?, CameraTelemetry>> = flow {
        var count = 0
        var start = System.nanoTime()
        var lastEvents = start
        while (currentCoroutineContext().isActive) {
            val jpeg = busMutex.withLock {
                val image = firstFrame?.also { firstFrame = null } ?: frame()
                val time = System.nanoTime()
                if (time - lastEvents >= 1_000_000_000L) { pollEvents(); lastEvents = time }
                image
            }
            val now = System.nanoTime()
            if (jpeg != null) {
                count++
                val elapsed = now - start
                if (elapsed >= 1_000_000_000L) {
                    telemetry = telemetry.copy(fps = (count * 1e9 / elapsed).toFloat())
                    start = now; count = 0
                }
                telemetry = telemetry.copy(lastFrameMonoNanos = android.os.SystemClock.elapsedRealtimeNanos())
            }
            emit(jpeg to telemetry)
            delay(if (jpeg == null) 100L else 25L)
        }
    }
    override suspend fun refreshStatus() = busMutex.withLock {
        if (!open || !healthy) throw IOException("PTP/IP not connected")
        pollEvents()
        val result = CameraStatusReader.read { op, params ->
            transact(op, params).let { it.data.takeIf { _ -> it.code == 0x2001 } }
        }
        telemetry = telemetry.copy(batteryLevel = result.battery ?: telemetry.batteryLevel, storageFreeBytes = result.freeBytes)
    }
    private fun unsupported(): Nothing = throw UnsupportedOperationException("PTP/IP preview only; use camera controls")
    override suspend fun setRecording(start: Boolean): Unit = unsupported()
    override suspend fun triggerShutter(): Unit = unsupported()
    override suspend fun triggerTouchAf(normalizedX: Float, normalizedY: Float): Unit = unsupported()
    override suspend fun setExposure(key: String, value: String) = busMutex.withLock {
        if (!open || !healthy) throw IOException("PTP/IP not connected")
        val (prop, number) = EosControls.encode(key, value)
        if (prop == 0xD10A) property(0xD109, 9)
        property(prop, number)
    }
    override suspend fun close() = busMutex.withLock {
        if (open && healthy) {
            runCatching {
                if (changedOutput) oldOutput?.let { checked(0x9110, data = PtpIpWire.ints(12, 0xD1B0, it)) }
                if (changedMode) oldMode?.let { checked(0x9110, data = PtpIpWire.ints(12, 0xD1B1, it)) }
                checked(0x1003)
            }
        }
        open = false; healthy = false
        runCatching { event?.close() }; runCatching { command?.close() }
        event = null; command = null; firstFrame = null
    }
}

