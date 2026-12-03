package com.canon.multicampro.data.policy

import kotlin.math.min
import kotlin.random.Random

/**
 * Time-based supervision & exponential backoff with jitter (V21 + v4.0.0 Hardened).
 * Replaces fragile fixed-error counters ("40 errors = permanent disconnect") with deterministic
 * elapsed-time windows so temporary RF interference on set recovers automatically.
 */
data class ReconnectPolicy(
    val streamStaleTimeoutMs: Long = 1_500L,
    val reconnectTriggerMs: Long = 4_000L,
    val maxReconnectWindowMs: Long = 120_000L,
    val baseBackoffMs: Long = 500L,
    val maxBackoffMs: Long = 8_000L,
    val maxUsbAttempts: Int = 2,
    val maxInitialConnectAttempts: Int = 5
) {
    fun isStreamStale(elapsedSinceLastFrameMs: Long): Boolean =
        elapsedSinceLastFrameMs >= streamStaleTimeoutMs

    fun shouldTriggerReconnect(elapsedSinceLastFrameMs: Long): Boolean =
        elapsedSinceLastFrameMs >= reconnectTriggerMs

    fun canContinueReconnecting(
        attemptNumber: Int,
        elapsedOutageMs: Long,
        wasPreviouslyLive: Boolean,
        isUsb: Boolean
    ): Boolean {
        if (isUsb) return attemptNumber <= maxUsbAttempts
        if (!wasPreviouslyLive) return attemptNumber <= maxInitialConnectAttempts
        return elapsedOutageMs <= maxReconnectWindowMs
    }

    fun nextBackoffDelayMs(attemptNumber: Int, jitterFraction: Double = Random.nextDouble(0.0, 0.25)): Long {
        val exp = 1L shl min(attemptNumber.coerceAtLeast(1) - 1, 6)
        val raw = min(baseBackoffMs * exp, maxBackoffMs)
        val jitter = (raw * jitterFraction.coerceIn(0.0, 0.5)).toLong()
        return raw + jitter
    }
}
