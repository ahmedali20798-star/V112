package com.canon.multicampro.data.driver

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Hardened Canon USB-C OTG PTP Driver (VID 0x04A9).
 * Incorporates all battle-tested fixes from CineMonitor v3.0 & MultiCam V19-V21:
 * - Step-by-step response validation (Container Type == 0x0003, Code == 0x2001, matching Transaction ID).
 * - Full Bulk OUT transfer verification & ZLP-safe Bulk IN framing on 512/1024-byte boundaries.
 * - Priority Preemption Mutex so REC ALL / Touch AF never starve behind LiveView polling.
 * - Guaranteed interface release & connection close on partial initialization failure.
 */
class UsbPtpHardenedDriver(
    context: Context,
    private val deviceHintName: String = "USB-C Canon"
) : ICameraDriver {

    override val protocol: CameraProtocol = CameraProtocol.USB_PTP
    override val identityKey: String get() = "usb://${connectedDeviceId ?: deviceHintName}"
    @Volatile private var connectedDeviceId: Int? = null

    private val usbManager = context.applicationContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val busMutex = Mutex()
    private val highPriorityPending = AtomicInteger(0)
    private val txIdGen = AtomicInteger(0)

    private var connection: UsbDeviceConnection? = null
    private var claimedInterface: UsbInterface? = null
    private var bulkIn: UsbEndpoint? = null
    private var bulkOut: UsbEndpoint? = null
    private var sessionOpen = false
    private var transportHealthy = false
    private var handshaking = false
    private var pendingOp = 0
    private var pendingTx = 0
    private var initialFrame: ByteArray? = null
    private var lastEventPollMs = 0L
    private var lastEvfStatus = PTP_RC_OK
    private var previousEvfOutput: Int? = null
    private var previousEvfMode: Int? = null
    private var changedEvfOutput = false
    private var changedEvfMode = false

    private fun trace(message: String) { Log.i(TAG, message) }
    private fun hex(value: Int) = "0x${value.toUInt().toString(16).uppercase()}"
    private fun packetHex(bytes: ByteArray, count: Int = bytes.size) =
        bytes.take(count.coerceIn(0, bytes.size)).joinToString(" ") { "%02X".format(it.toInt() and 0xff) }
    private fun timeoutMs() = if (handshaking) HANDSHAKE_TIMEOUT_MS else USB_TIMEOUT_MS

    @Volatile private var lastTelemetry = CameraTelemetry(modelName = "Canon USB-C OTG")

    override suspend fun connect(): CameraTelemetry {
        val canonDevice = findCanonUsbDevice()
            ?: throw IOException("No Canon USB device (VID 0x04A9) attached")

        if (!usbManager.hasPermission(canonDevice)) {
            throw IOException("USB permission not granted for ${canonDevice.deviceName}")
        }

        trace("USB detected VID=${hex(canonDevice.vendorId)} PID=${hex(canonDevice.productId)} permission=true")
        val (iface, inEp, outEp) = findStillImageEndpoints(canonDevice)
            ?: throw IOException("Canon Still Image PTP interface not found")

        val conn = usbManager.openDevice(canonDevice)
            ?: throw IOException("Failed to open USB connection")

        if (!conn.claimInterface(iface, true)) {
            conn.close()
            throw IOException("Failed to claim USB PTP interface")
        }

        connectedDeviceId = canonDevice.deviceId
        connection = conn
        claimedInterface = iface
        bulkIn = inEp
        bulkOut = outEp

        try {
            handshaking = true
            sessionOpen = false
            transportHealthy = false
            trace("Claimed PTP iface=${iface.id} class=${iface.interfaceClass} sub=${iface.interfaceSubclass} OUT=${hex(outEp.address)} IN=${hex(inEp.address)} maxPacket=${inEp.maxPacketSize}")
            // PTP GetDeviceInfo is valid outside a session; both it and OpenSession use TX=0.
            // No unconditional class reset, halt clear or vendor-interface probing.
            sendCommandPacket(OP_GET_DEVICE_INFO, 0, intArrayOf())
            val info = readPtpContainer(MAX_DEVICE_INFO_BYTES)
            val type = info.getShort(4).toInt() and 0xffff
            if (type == CONTAINER_RESPONSE) {
                val code = checkedResponse(info, 0)
                throw IOException("GetDeviceInfo returned ${hex(code)} without data")
            }
            PtpHandshakeCodec.validateDeviceInfo(info)
            verifySimpleResponse(0)
            trace("GetDeviceInfo OK: ${info.limit() - 12} payload bytes")
            txIdGen.set(0)
            executeCommandChecked(OP_OPEN_SESSION, intArrayOf(1))
            sessionOpen = true
            trace("OpenSession OK; starting Canon remote/event mode")
            executeCommandChecked(OP_CANON_SET_REMOTE_MODE, intArrayOf(1))
            executeCommandChecked(OP_CANON_SET_EVENT_MODE, intArrayOf(1))

            lastTelemetry = CameraTelemetry(modelName = canonDevice.productName ?: "Canon EOS USB", serialOrIdentity = "USB-${canonDevice.deviceId}")
            trace("Canon remote/event mode OK; configuring EVF")
            configureEvf(canonDevice.productId)
            initialFrame = awaitFirstFrame()
            return lastTelemetry
        } catch (t: Throwable) {
            Log.w(TAG, "Handshake failed: ${t.message}")
            withContext(NonCancellable) { close() }
            throw t
        } finally {
            handshaking = false
        }
    }

    override fun streamFramesAndTelemetry(): Flow<Pair<ByteArray?, CameraTelemetry>> = flow {
        var firstFrame = true
        var frameCount = 0
        var sampleStart = SystemClock.elapsedRealtimeNanos()
        while (currentCoroutineContext().isActive) {
            if (highPriorityPending.get() > 0) {
                delay(5L)
                continue
            }

            val jpeg = busMutex.withLock {
                if (!sessionOpen || !transportHealthy) throw IOException("PTP transport requires reconnect")
                val cached = initialFrame
                initialFrame = null
                if (cached != null) cached else {
                    if (SystemClock.elapsedRealtime() - lastEventPollMs >= EVENT_POLL_INTERVAL_MS) {
                        pollEosEvents()
                    }
                    requestEvfFrameLocked()
                }
            }

            if (jpeg != null && jpeg.isNotEmpty()) {
                if (firstFrame) { trace("First EVF JPEG received: ${jpeg.size} bytes"); firstFrame = false }
                val now = SystemClock.elapsedRealtimeNanos()
                frameCount++
                val elapsed = now - sampleStart
                val fps = if (elapsed >= 1_000_000_000L) {
                    (frameCount * 1_000_000_000.0 / elapsed).toFloat().also {
                        frameCount = 0
                        sampleStart = now
                    }
                } else lastTelemetry.fps
                lastTelemetry = lastTelemetry.copy(fps = fps, lastFrameMonoNanos = now)
            }
            emit(jpeg to lastTelemetry)
            delay(28L)
        }
    }

    // Explicit, read-only status request. Never add these transactions to the verified EVF handshake.
    override suspend fun refreshStatus() {
        executeHighPriority {
            pollEosEvents()
            val result = CameraStatusReader.read(::requestStatusData)
            lastTelemetry = lastTelemetry.copy(
                batteryLevel = result.battery ?: lastTelemetry.batteryLevel, storageFreeBytes = result.freeBytes
            )
        }
    }

    private fun requestStatusData(op: Int, params: IntArray): ByteArray? {
        val tx = txIdGen.getAndIncrement()
        sendCommandPacket(op, tx, params)
        val packet = readPtpContainer(MAX_DEVICE_INFO_BYTES)
        val responseOnly = (packet.getShort(4).toInt() and 0xffff) == CONTAINER_RESPONSE
        val data = if (responseOnly) null else checkedDataPayload(packet, op, tx)
        val code = checkedResponse(if (responseOnly) packet else readPtpContainer(), tx)
        return data.takeIf { code == PTP_RC_OK }
    }

    override suspend fun setRecording(start: Boolean) {
        executeHighPriority {
            val mode = if (start) 4 else 0
            setNumericProperty(PROP_RECORD_MODE, mode)
            lastTelemetry = lastTelemetry.copy(isRecording = start)
        }
    }

    override suspend fun triggerShutter() {
        executeHighPriority {
            executeCommandChecked(OP_CANON_REMOTE_RELEASE_ON, intArrayOf(2, 0))
            try {
                delay(60L)
            } finally {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    executeCommandChecked(OP_CANON_REMOTE_RELEASE_OFF, intArrayOf(2))
                }
            }
        }
    }

    override suspend fun triggerTouchAf(normalizedX: Float, normalizedY: Float) {
        // DoAf takes no arguments; positional TouchAfPosition requires camera-specific
        // sensor geometry and capability discovery. Do not send invented coordinates.
        throw UnsupportedOperationException("USB touch-position AF is not verified for this camera; use the camera AF controls")
    }

    override suspend fun setExposure(key: String, value: String) {
        executeHighPriority {
            val (propCode, number) = EosControls.encode(key, value)
            // Kelvin requires the dedicated white-balance mode before writing temperature.
            if (propCode == 0xD10A) setNumericProperty(0xD109, 9)
            setNumericProperty(propCode, number)
        }
    }

    private suspend fun executeHighPriority(block: suspend () -> Unit) {
        highPriorityPending.incrementAndGet()
        try {
            busMutex.withLock {
                if (!sessionOpen || !transportHealthy) throw IOException("PTP transport requires reconnect")
                block()
            }
        } finally {
            highPriorityPending.decrementAndGet()
        }
    }

    // EOS property values are advertised in the vendor event stream.
    private suspend fun configureEvf(productId: Int) {
        val properties = pollEosEvents()
        previousEvfMode = properties[PROP_EVF_MODE]
        previousEvfOutput = properties[PROP_EVF_OUTPUT]
        // R6 II supports these EOS properties; for other models prefer advertised properties.
        val isR6II = productId == 0x330B
        if (previousEvfMode != 1 && (previousEvfMode != null || isR6II)) {
            val code = setEvfPropertyWithRetry(PROP_EVF_MODE, 1)
            if (code == PTP_RC_OK) changedEvfMode = true
            else if (!EvfReadiness.isTransient(code)) throw IOException("EVFMode rejected: ${hex(code)}")
            trace("EVFMode=1 response=${hex(code)}")
        }
        val output = previousEvfOutput
        if ((output == null && isR6II) || (output != null && output and 1.inv() == 0)) {
            val code = setEvfPropertyWithRetry(PROP_EVF_OUTPUT, 2)
            if (code == PTP_RC_OK) changedEvfOutput = true
            else if (!EvfReadiness.isTransient(code)) throw IOException("EVFOutputDevice rejected: ${hex(code)}")
            trace("EVFOutputDevice=2 response=${hex(code)}")
        }
    }

    private suspend fun setEvfPropertyWithRetry(prop: Int, value: Int): Int {
        var code = setNumericPropertyResponse(prop, value)
        repeat(2) {
            if (!EvfReadiness.isTransient(code)) return code
            delay(150L)
            pollEosEvents()
            code = setNumericPropertyResponse(prop, value)
        }
        return code
    }

    private suspend fun awaitFirstFrame(): ByteArray {
        val deadline = SystemClock.elapsedRealtime() + EVF_STARTUP_MS
        var pauseMs = 50L
        do {
            pollEosEvents()
            requestEvfFrameLocked()?.let { return it }
            delay(pauseMs)
            pauseMs = (pauseMs + 50L).coerceAtMost(250L)
        } while (SystemClock.elapsedRealtime() < deadline)
        throw IOException("EVF startup timed out: last response=${hex(lastEvfStatus)}; no JPEG received")
    }

    private fun pollEosEvents(): Map<Int, Int> {
        val tx = txIdGen.getAndIncrement()
        sendCommandPacket(OP_CANON_GET_EVENT, tx, intArrayOf())
        val packet = readPtpContainer()
        lastEventPollMs = SystemClock.elapsedRealtime()
        if ((packet.getShort(4).toInt() and 0xffff) == CONTAINER_RESPONSE) {
            val code = checkedResponse(packet, tx)
            if (code == PTP_RC_OK || EvfReadiness.isTransient(code)) return emptyMap()
            throw IOException("GetEvent rejected: ${hex(code)}")
        }
        val payload = checkedDataPayload(packet, OP_CANON_GET_EVENT, tx)
        val code = checkedResponse(readPtpContainer(), tx)
        if (EvfReadiness.isTransient(code)) return emptyMap()
        if (code != PTP_RC_OK) throw IOException("GetEvent rejected: ${hex(code)}")
        lastTelemetry = EosControls.update(lastTelemetry, EosControls.eventValues(payload))
        return EvfReadiness.eventProperties(payload)
    }

    private fun checkedDataPayload(packet: ByteBuffer, op: Int, tx: Int): ByteArray {
        val type = packet.getShort(4).toInt() and 0xffff
        val actualOp = packet.getShort(6).toInt() and 0xffff
        if (type != CONTAINER_DATA || packet.getInt(8) != tx || actualOp != op) {
            throw IOException("Invalid PTP data: op=${hex(op)} tx=$tx")
        }
        return ByteArray(packet.limit() - 12).also { packet.position(12); packet.get(it) }
    }

    private fun requestEvfFrameLocked(): ByteArray? {
        val tx = txIdGen.getAndIncrement()
        sendCommandPacket(OP_CANON_GET_VIEWFINDER_DATA, tx, intArrayOf(0x00200000, 0, 0))
        val packet = readPtpContainer()
        val responseOnly = (packet.getShort(4).toInt() and 0xffff) == CONTAINER_RESPONSE
        val payload = if (responseOnly) null else checkedDataPayload(packet, OP_CANON_GET_VIEWFINDER_DATA, tx)
        val code = checkedResponse(if (responseOnly) packet else readPtpContainer(), tx)
        lastEvfStatus = code
        // Both response-only and data+response transactions can report not-ready.
        if (EvfReadiness.isTransient(code)) return null
        if (code != PTP_RC_OK) throw IOException("EVF request rejected: ${hex(code)}")
        return payload?.let(EvfJpegParser::extract)
    }

    // Numeric EOS properties use a separate PTP data phase (libgphoto2 ptp.c).
    private fun setNumericProperty(propCode: Int, value: Int) {
        val code = setNumericPropertyResponse(propCode, value)
        if (code != PTP_RC_OK) throw IOException("Property ${hex(propCode)} rejected: ${hex(code)}")
    }

    private fun setNumericPropertyResponse(propCode: Int, value: Int): Int {
        val tx = txIdGen.getAndIncrement()
        sendCommandPacket(OP_CANON_SET_PROP, tx, intArrayOf())
        val packet = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(24).putShort(CONTAINER_DATA.toShort()).putShort(OP_CANON_SET_PROP.toShort())
            .putInt(tx).putInt(12).putInt(propCode).putInt(value).array()
        val conn = connection ?: throw IOException("USB connection closed")
        val ep = bulkOut ?: throw IOException("USB Bulk OUT missing")
        if (conn.bulkTransfer(ep, packet, packet.size, timeoutMs()) != packet.size) {
            throw IOException("Incomplete property data transfer")
        }
        return checkedResponse(readPtpContainer(), tx)
    }

    private fun executeCommandChecked(opCode: Int, params: IntArray) {
        val txId = txIdGen.getAndIncrement()
        sendCommandPacket(opCode, txId, params)
        verifySimpleResponse(txId)
    }

    private fun sendCommandPacket(opCode: Int, txId: Int, params: IntArray) {
        val conn = connection ?: throw IOException("USB connection closed")
        val outEp = bulkOut ?: throw IOException("USB Bulk OUT missing")
        val bytes = PtpHandshakeCodec.command(opCode, txId, params)
        pendingOp = opCode
        pendingTx = txId
        transportHealthy = false
        val started = SystemClock.elapsedRealtime()
        val sent = conn.bulkTransfer(outEp, bytes, bytes.size, timeoutMs())
        val detail = "OUT op=${hex(opCode)} tx=$txId ep=${hex(outEp.address)} sent=$sent/${bytes.size} elapsed=${SystemClock.elapsedRealtime() - started}ms"
        if (handshaking || sent != bytes.size) trace("$detail hex=${packetHex(bytes)}")
        if (sent != bytes.size) throw IOException(detail)
    }

    private fun checkedResponse(resp: ByteBuffer, expectedTxId: Int): Int {
        val code = PtpHandshakeCodec.responseCode(resp, expectedTxId)
        transportHealthy = true
        if (handshaking || code != PTP_RC_OK) trace("RESPONSE op=${hex(pendingOp)} tx=$expectedTxId code=${hex(code)}")
        return code
    }

    private fun verifySimpleResponse(expectedTxId: Int) {
        val code = checkedResponse(readPtpContainer(), expectedTxId)
        if (code == PTP_RC_SESSION_ALREADY_OPEN && pendingOp == OP_OPEN_SESSION) {
            // Do not close another initiator's session or issue an unconditional device reset.
            throw IOException("OpenSession 0x201E: close competing app or power-cycle camera")
        }
        if (code != PTP_RC_OK) {
            throw IOException("PTP op=${hex(pendingOp)} tx=$expectedTxId rejected: ${hex(code)}")
        }
    }

    private fun readPtpContainer(maxBytes: Int = MAX_PTP_FRAME_BYTES): ByteBuffer {
        val conn = connection ?: throw IOException("USB connection closed")
        val inEp = bulkIn ?: throw IOException("USB Bulk IN missing")
        val maxPacket = inEp.maxPacketSize.coerceAtLeast(12)
        val firstPacket = ByteArray(maxPacket)
        val started = SystemClock.elapsedRealtime()
        var firstRead = conn.bulkTransfer(inEp, firstPacket, firstPacket.size, timeoutMs())
        if (firstRead == 0) {
            firstRead = conn.bulkTransfer(inEp, firstPacket, firstPacket.size, timeoutMs())
        }
        val detail = "IN op=${hex(pendingOp)} tx=$pendingTx ep=${hex(inEp.address)} bytes=$firstRead elapsed=${SystemClock.elapsedRealtime() - started}ms"
        if (handshaking || firstRead < 12) trace("$detail header=${packetHex(firstPacket, firstRead.coerceAtLeast(0).coerceAtMost(12))}")
        if (firstRead < 12) throw IOException(detail)

        val totalLen = ByteBuffer.wrap(firstPacket, 0, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (totalLen < 12 || totalLen > maxBytes) {
            throw IOException("Corrupt PTP container length: $totalLen")
        }

        if (firstRead > totalLen) throw IOException("USB packet exceeds PTP container length")
        val fullBuffer = ByteBuffer.allocate(totalLen).order(ByteOrder.LITTLE_ENDIAN)
        fullBuffer.put(firstPacket, 0, firstRead.coerceAtMost(totalLen))

        var remaining = totalLen - firstRead
        val chunk = ByteArray(maxPacket * 16)
        while (remaining > 0) {
            val toRead = remaining.coerceAtMost(chunk.size)
            val n = conn.bulkTransfer(inEp, chunk, toRead, timeoutMs())
            if (n <= 0 || n > toRead) throw IOException("IN op=${hex(pendingOp)} tx=$pendingTx ep=${hex(inEp.address)} bytes=$n remaining=$remaining")
            fullBuffer.put(chunk, 0, n)
            remaining -= n
        }

        fullBuffer.flip()
        if (handshaking) trace("IN complete op=${hex(pendingOp)} tx=$pendingTx bytes=$totalLen elapsed=${SystemClock.elapsedRealtime() - started}ms")
        return fullBuffer
    }

    private fun findCanonUsbDevice(): UsbDevice? {
        val devices = usbManager.deviceList.values.filter { it.vendorId == CANON_VID }
        val requestedId = deviceHintName.removePrefix("usb-").toIntOrNull()
        return if (requestedId != null) devices.firstOrNull { it.deviceId == requestedId }
        else devices.singleOrNull()
    }

    private fun findStillImageEndpoints(device: UsbDevice): Triple<UsbInterface, UsbEndpoint, UsbEndpoint>? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE && iface.interfaceSubclass == 1) {
                var inEp: UsbEndpoint? = null
                var outEp: UsbEndpoint? = null
                for (e in 0 until iface.endpointCount) {
                    val ep = iface.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                        if (ep.direction == UsbConstants.USB_DIR_IN) inEp = ep
                        if (ep.direction == UsbConstants.USB_DIR_OUT) outEp = ep
                    }
                }
                if (inEp != null && outEp != null) {
                    return Triple(iface, inEp, outEp)
                }
            }
        }
        return null
    }

    override suspend fun close() = busMutex.withLock {
        val conn = connection
        // Only send CloseSession for our own session on a synchronized transport.
        // After a failed transfer, a new command could consume a stale response.
        if (sessionOpen && transportHealthy) {
            try {
                if (changedEvfOutput) previousEvfOutput?.let { setNumericProperty(PROP_EVF_OUTPUT, it) }
                if (changedEvfMode) previousEvfMode?.let { setNumericProperty(PROP_EVF_MODE, it) }
            } catch (e: Exception) {
                Log.w(TAG, "EVF restore failed: ${e.message}")
            }
            try {
                if (transportHealthy) {
                    executeCommandChecked(OP_CLOSE_SESSION, intArrayOf())
                    trace("CloseSession OK")
                }
            } catch (e: Exception) {
                Log.w(TAG, "CloseSession failed: ${e.message}")
            }
        }
        sessionOpen = false
        transportHealthy = false
        initialFrame = null
        previousEvfMode = null
        previousEvfOutput = null
        changedEvfMode = false
        changedEvfOutput = false
        lastEvfStatus = PTP_RC_OK
        lastEventPollMs = 0L
        runCatching { claimedInterface?.let { conn?.releaseInterface(it) } }
        runCatching { conn?.close() }
        claimedInterface = null
        connection = null
        bulkIn = null
        bulkOut = null
        connectedDeviceId = null
    }

    companion object {
        const val CANON_VID = 0x04A9
        private const val TAG = "CanonUsbHandshake"
        private const val HANDSHAKE_TIMEOUT_MS = 8000
        private const val MAX_DEVICE_INFO_BYTES = 64 * 1024
        private const val OP_GET_DEVICE_INFO = 0x1001
        private const val OP_CLOSE_SESSION = 0x1003
        private const val PTP_RC_SESSION_ALREADY_OPEN = 0x201E
        private const val USB_TIMEOUT_MS = 2500
        private const val MAX_PTP_FRAME_BYTES = 8 * 1024 * 1024

        private const val CONTAINER_DATA = 0x0002
        private const val CONTAINER_RESPONSE = 0x0003
        private const val PTP_RC_OK = 0x2001

        private const val OP_OPEN_SESSION = 0x1002
        private const val OP_CANON_SET_PROP = 0x9110
        private const val OP_CANON_SET_REMOTE_MODE = 0x9114
        private const val OP_CANON_SET_EVENT_MODE = 0x9115
        private const val OP_CANON_GET_EVENT = 0x9116
        private const val PROP_EVF_OUTPUT = 0xD1B0
        private const val PROP_EVF_MODE = 0xD1B1
        private const val EVF_STARTUP_MS = 8_000L
        private const val EVENT_POLL_INTERVAL_MS = 500L
        private const val OP_CANON_GET_VIEWFINDER_DATA = 0x9153
        private const val OP_CANON_REMOTE_RELEASE_ON = 0x9128
        private const val OP_CANON_REMOTE_RELEASE_OFF = 0x9129

        private const val PROP_RECORD_MODE = 0xD1B8
    }
}

/** Parse a raw JPEG or bounded EOS EVF records; never pass metadata as an image.
 * Protocol reference: libgphoto2 camlibs/ptp2/library.c and ptp.c (2.5.31).
 */
internal object EvfJpegParser {
    fun extract(payload: ByteArray): ByteArray? {
        fun jpeg(start: Int, end: Int): ByteArray? {
            if (end - start < 4 || payload[start] != 0xff.toByte() || payload[start + 1] != 0xd8.toByte()) return null
            var pos = end - 2
            while (pos > start + 1) {
                if (payload[pos] == 0xff.toByte() && payload[pos + 1] == 0xd9.toByte()) {
                    return payload.copyOfRange(start, pos + 2)
                }
                pos--
            }
            return null
        }
        jpeg(0, payload.size)?.let { return it }
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 0
        while (payload.size - offset >= 8) {
            val size = buf.getInt(offset)
            val type = buf.getInt(offset + 4)
            if (size < 8 || size > payload.size - offset) return null
            if (type == 1 || type == 11) jpeg(offset + 8, offset + size)?.let { return it }
            offset += size
        }
        return null
    }
}

/** Pure JVM PTP container validation, shared with regression tests. */
internal object PtpHandshakeCodec {
    fun command(op: Int, tx: Int, params: IntArray): ByteArray {
        require(params.size <= 5)
        val size = 12 + params.size * 4
        return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(size).putShort(1).putShort(op.toShort()).putInt(tx)
            .apply { params.forEach { putInt(it) } }.array()
    }

    fun responseCode(buffer: ByteBuffer, tx: Int): Int {
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (b.limit() < 12 || b.getInt(0) != b.limit() || b.getShort(4).toInt() != 3 || b.getInt(8) != tx) {
            throw IOException("Invalid PTP response (expected tx=$tx)")
        }
        return b.getShort(6).toInt() and 0xffff
    }

    fun validateDeviceInfo(buffer: ByteBuffer) {
        val b = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        // Fixed DeviceInfo prefix: standard version (2), vendor ID (4), extension version (2).
        if (b.limit() < 20 || b.getInt(0) != b.limit() || b.getShort(4).toInt() != 2 ||
            (b.getShort(6).toInt() and 0xffff) != 0x1001 || b.getInt(8) != 0) {
            throw IOException("GetDeviceInfo invalid data container (expected op=0x1001 tx=0)")
        }
    }
}

/** Minimal EOS event record decoding for EVF properties only. */
internal object EvfReadiness {
    fun isTransient(code: Int): Boolean = code == 0xA102 || code == 0x2019

    fun eventProperties(payload: ByteArray): Map<Int, Int> {
        val values = mutableMapOf<Int, Int>()
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 0
        while (payload.size - offset >= 8) {
            val size = buf.getInt(offset)
            val type = buf.getInt(offset + 4)
            if (size < 8 || size > payload.size - offset) break
            if (type == 0xC189 && size >= 14) {
                val property = buf.getInt(offset + 8)
                if (property == 0xD1B1) values[property] = buf.getShort(offset + 12).toInt() and 0xffff
                if (property == 0xD1B0 && size >= 16) values[property] = buf.getInt(offset + 12)
            }
            offset += size
        }
        return values
    }
}
