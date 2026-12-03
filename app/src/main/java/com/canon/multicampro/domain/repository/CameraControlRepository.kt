package com.canon.multicampro.domain.repository

import com.canon.multicampro.domain.model.CameraEndpointConfig
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.TakeLogEntry
import com.canon.multicampro.domain.model.ThermalStateLevel
import kotlinx.coroutines.flow.StateFlow

interface CameraControlRepository {
    val slots: StateFlow<List<CameraSlotState>>
    val takeLogs: StateFlow<List<TakeLogEntry>>
    val thermalState: StateFlow<ThermalStateLevel>

    suspend fun connectSlot(config: CameraEndpointConfig, force: Boolean = false)
    suspend fun disconnectSlot(slotIndex: Int)
    fun toggleMasterSyncSelection(slotIndex: Int)
    suspend fun triggerMasterRecord(start: Boolean)
    suspend fun triggerSlotRecord(slotIndex: Int, start: Boolean)
    suspend fun triggerMasterShutter()
    suspend fun triggerTouchAf(slotIndex: Int, normalizedX: Float, normalizedY: Float)
    suspend fun setExposureParameter(slotIndex: Int, key: String, value: String)
    suspend fun refreshCameraStatus(slotIndex: Int)
    fun acknowledgeRecAlarm(slotIndex: Int)
    fun toggleGoodTake(takeNumber: Int)
    fun exportTakeLogsCsv(): String
    fun shutdown()
}
