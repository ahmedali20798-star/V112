package com.canon.multicampro.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.canon.multicampro.data.repository.CanonCameraRepositoryImpl
import com.canon.multicampro.domain.model.CameraEndpointConfig
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraSlotState
import com.canon.multicampro.domain.model.TakeLogEntry
import com.canon.multicampro.domain.model.ThermalStateLevel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class MultiCamViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = CanonCameraRepositoryImpl(application)

    val slots: StateFlow<List<CameraSlotState>> = repository.slots
    val takeLogs: StateFlow<List<TakeLogEntry>> = repository.takeLogs
    val thermalState: StateFlow<ThermalStateLevel> = repository.thermalState

    private val _isMasterRecording = MutableStateFlow(false)
    private var masterCommandInProgress = false
    private val _commandMessage = MutableStateFlow<String?>(null)
    val commandMessage: StateFlow<String?> = _commandMessage.asStateFlow()
    val isMasterRecording: StateFlow<Boolean> = _isMasterRecording.asStateFlow()

    private val _exportedCsvPreview = MutableStateFlow<String?>(null)
    val exportedCsvPreview: StateFlow<String?> = _exportedCsvPreview.asStateFlow()

    fun connectCamera(
        slotIndex: Int,
        label: String,
        host: String,
        port: Int,
        protocol: CameraProtocol,
        username: String,
        password: String
    ) {
        viewModelScope.launch {
            repository.connectSlot(
                CameraEndpointConfig(
                    slotIndex = slotIndex,
                    label = label.ifBlank { "CAM ${'A' + slotIndex}" },
                    host = host.trim(),
                    port = port,
                    protocol = protocol,
                    username = username.trim().ifEmpty { "admin" },
                    password = password
                ),
                force = true
            )
        }
    }

    fun disconnectCamera(slotIndex: Int) {
        viewModelScope.launch {
            repository.disconnectSlot(slotIndex)
        }
    }

    fun toggleMasterSelection(slotIndex: Int) {
        repository.toggleMasterSyncSelection(slotIndex)
    }

    fun toggleMasterRecord() {
        if (masterCommandInProgress) return
        val next = !_isMasterRecording.value
        masterCommandInProgress = true
        viewModelScope.launch {
            try {
                repository.triggerMasterRecord(next)
                _isMasterRecording.value = next
                _commandMessage.value = null
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                _isMasterRecording.value = slots.value.any { it.telemetry.isRecording }
                _commandMessage.value = e.message ?: "Recording command failed"
            } finally {
                masterCommandInProgress = false
            }
        }
    }

    fun triggerMasterShutter() {
        viewModelScope.launch {
            try { repository.triggerMasterShutter() } catch (ce: CancellationException) { throw ce } catch (e: Exception) { _commandMessage.value = e.message }
        }
    }

    fun triggerTouchAf(slotIndex: Int, x: Float, y: Float) {
        viewModelScope.launch {
            try { repository.triggerTouchAf(slotIndex, x, y) } catch (ce: CancellationException) { throw ce } catch (e: Exception) { _commandMessage.value = e.message }
        }
    }

    private val busySlots = mutableSetOf<Int>()
    private val _pendingSlots = MutableStateFlow<Set<Int>>(emptySet())
    val pendingSlots: StateFlow<Set<Int>> = _pendingSlots.asStateFlow()
    private fun individualCommand(slotIndex: Int, action: suspend () -> Unit) {
        if (!busySlots.add(slotIndex)) return
        _pendingSlots.value = busySlots.toSet()
        viewModelScope.launch {
            try { action(); _commandMessage.value = null }
            catch (ce: CancellationException) { throw ce }
            catch (e: Exception) { _commandMessage.value = e.message ?: "Camera command failed" }
            finally { busySlots.remove(slotIndex); _pendingSlots.value = busySlots.toSet() }
        }
    }
    fun setIndividualRecord(slotIndex: Int, start: Boolean) = individualCommand(slotIndex) {
        repository.triggerSlotRecord(slotIndex, start)
    }
    fun setIndividualExposure(slotIndex: Int, key: String, value: String) = individualCommand(slotIndex) {
        repository.setExposureParameter(slotIndex, key, value)
    }
    fun refreshCameraStatus(slotIndex: Int) = individualCommand(slotIndex) {
        repository.refreshCameraStatus(slotIndex)
    }

    fun acknowledgeRecAlarm(slotIndex: Int) {
        repository.acknowledgeRecAlarm(slotIndex)
    }

    fun toggleGoodTake(takeNumber: Int) {
        repository.toggleGoodTake(takeNumber)
    }

    fun generateCsvExport() {
        _exportedCsvPreview.value = repository.exportTakeLogsCsv()
    }

    fun dismissCommandMessage() { _commandMessage.value = null }

    fun dismissCsvExport() {
        _exportedCsvPreview.value = null
    }

    override fun onCleared() {
        repository.shutdown()
        super.onCleared()
    }
}
