package com.canon.multicampro.domain.model

enum class CameraProtocol(val displayName: String) {
    CCAPI("Wi-Fi CCAPI"),
    XC_CINEMA("Canon XC (R5C/C200)"),
    PTP_IP("Wi-Fi PTP/IP"),
    USB_PTP("USB-C OTG PTP"),
    AUTO("Auto Detect")
}

enum class ConnectionPhase {
    DISCONNECTED,
    CONNECTING,
    LIVE,
    RECONNECTING,
    ERROR
}

enum class ThermalStateLevel(val maxTargetFps: Int, val label: String) {
    NOMINAL(30, "NOMINAL"),
    MODERATE(24, "WARM"),
    SEVERE(15, "THROTTLED"),
    CRITICAL(8, "THERMAL GUARD")
}

data class CameraEndpointConfig(
    val slotIndex: Int,
    val label: String,
    val host: String,
    val port: Int = 8080,
    val protocol: CameraProtocol = CameraProtocol.AUTO,
    val username: String = "admin",
    val password: String = ""
)

data class CameraTelemetry(
    val modelName: String = "Canon EOS",
    val serialOrIdentity: String = "",
    val shutterSpeed: String = "—",
    val aperture: String = "—",
    val iso: String = "—",
    val whiteBalance: String = "—",
    val batteryLevel: String = "—",
    val isRecording: Boolean = false,
    val liveViewWidth: Int = 1920,
    val liveViewHeight: Int = 1080,
    val fps: Float = 0f,
    val lastFrameMonoNanos: Long = 0L,
    val storageFreeBytes: Long? = null
)

data class CameraSlotState(
    val slotIndex: Int,
    val label: String,
    val host: String = "",
    val activeProtocol: CameraProtocol = CameraProtocol.AUTO,
    val phase: ConnectionPhase = ConnectionPhase.DISCONNECTED,
    val reconnectAttempt: Int = 0,
    val isSelectedForMasterSync: Boolean = true,
    val telemetry: CameraTelemetry = CameraTelemetry(),
    val lastFrameJpeg: ByteArray? = null,
    val statusMessage: String = "STANDBY",
    val unexpectedRecStopAlarm: Boolean = false
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CameraSlotState) return false
        return slotIndex == other.slotIndex &&
            label == other.label &&
            host == other.host &&
            activeProtocol == other.activeProtocol &&
            phase == other.phase &&
            reconnectAttempt == other.reconnectAttempt &&
            isSelectedForMasterSync == other.isSelectedForMasterSync &&
            telemetry == other.telemetry &&
            statusMessage == other.statusMessage &&
            unexpectedRecStopAlarm == other.unexpectedRecStopAlarm &&
            lastFrameJpeg.contentEquals(other.lastFrameJpeg)
    }

    override fun hashCode(): Int {
        var result = slotIndex
        result = 31 * result + label.hashCode()
        result = 31 * result + host.hashCode()
        result = 31 * result + activeProtocol.hashCode()
        result = 31 * result + phase.hashCode()
        result = 31 * result + reconnectAttempt
        result = 31 * result + isSelectedForMasterSync.hashCode()
        result = 31 * result + telemetry.hashCode()
        result = 31 * result + (lastFrameJpeg?.contentHashCode() ?: 0)
        result = 31 * result + statusMessage.hashCode()
        result = 31 * result + unexpectedRecStopAlarm.hashCode()
        return result
    }
}

data class TakeLogEntry(
    val takeNumber: Int,
    val timestampIso: String,
    val timecodeStart: String,
    val durationSec: Long,
    val activeCameras: String,
    val isGoodTake: Boolean = false,
    val notes: String = ""
)
