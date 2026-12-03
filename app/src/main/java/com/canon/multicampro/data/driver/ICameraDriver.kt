package com.canon.multicampro.data.driver

import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraTelemetry
import kotlinx.coroutines.flow.Flow

interface ICameraDriver {
    val protocol: CameraProtocol
    val identityKey: String

    suspend fun connect(): CameraTelemetry
    fun streamFramesAndTelemetry(): Flow<Pair<ByteArray?, CameraTelemetry>>
    suspend fun setRecording(start: Boolean)
    suspend fun triggerShutter()
    suspend fun triggerTouchAf(normalizedX: Float, normalizedY: Float)
    suspend fun setExposure(key: String, value: String)
    suspend fun refreshStatus(): Unit = throw UnsupportedOperationException("Camera status not supported for this protocol")
    suspend fun close()
}
