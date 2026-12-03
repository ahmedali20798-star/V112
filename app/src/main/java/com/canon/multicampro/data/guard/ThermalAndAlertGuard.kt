package com.canon.multicampro.data.guard

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.canon.multicampro.domain.model.ThermalStateLevel

/**
 * Monitors Android thermal throttling and triggers haptic alerts when a camera drops REC unexpectedly.
 */
class ThermalAndAlertGuard(context: Context) {

    private val appContext = context.applicationContext
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    private var wakeLock: PowerManager.WakeLock? = null

    fun acquireStudioWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "CanonMultiCamPro::StudioSessionWakeLock"
        ).apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
    }

    fun releaseStudioWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    fun queryThermalLevel(): ThermalStateLevel {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return ThermalStateLevel.NOMINAL
        return when (powerManager.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE,
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalStateLevel.NOMINAL
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalStateLevel.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalStateLevel.SEVERE
            else -> ThermalStateLevel.CRITICAL
        }
    }

    @Suppress("DEPRECATION")
    fun triggerRecDropHapticAlarm() {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            val pattern = longArrayOf(0L, 250L, 120L, 250L, 120L, 400L)
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        }
    }
}
