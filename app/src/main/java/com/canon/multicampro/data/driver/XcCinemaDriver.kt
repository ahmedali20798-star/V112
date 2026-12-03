package com.canon.multicampro.data.driver

import android.os.SystemClock
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraTelemetry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * Canon XC Control Protocol Driver (/-wvhttp-01-/) for EOS R5 C Cinema Mode & EOS C200/C300/C70.
 */
class XcCinemaDriver(
    private val host: String,
    private val port: Int,
    private val client: OkHttpClient
) : ICameraDriver {

    override val protocol: CameraProtocol = CameraProtocol.XC_CINEMA
    override val identityKey: String get() = "xc://$host:$port"

    private val baseUrl = "http://$host:$port/-wvhttp-01-"
    private var sessionId: String? = null
    private var sessionOpened = false
    private var lastTelemetry = CameraTelemetry(modelName = "Canon Cinema XC ($host)")

    override suspend fun connect(): CameraTelemetry {
        val openReq = Request.Builder().url("$baseUrl/open.cgi").get().build()
        client.newCall(openReq).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("XC open.cgi failed: HTTP ${resp.code}")
            val body = resp.body?.string().orEmpty()
            sessionOpened = true
            sessionId = parseSessionId(body)
        }

        val infoReq = Request.Builder().url("$baseUrl/info.cgi").get().build()
        runCatching {
            client.newCall(infoReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    val infoText = resp.body?.string().orEmpty()
                    val model = extractKeyValue(infoText, "c.model") ?: "Canon EOS R5 C"
                    lastTelemetry = lastTelemetry.copy(
                        modelName = model,
                        serialOrIdentity = "XC-$host",
                        lastFrameMonoNanos = SystemClock.elapsedRealtimeNanos()
                    )
                }
            }
        }
        return lastTelemetry
    }

    override fun streamFramesAndTelemetry(): Flow<Pair<ByteArray?, CameraTelemetry>> = flow {
        while (currentCoroutineContext().isActive) {
            val sidParam = sessionId?.let { "?s=$it" }.orEmpty()
            val imgReq = Request.Builder().url("$baseUrl/image.cgi$sidParam").get().build()
            val frame = runCatching {
                client.newCall(imgReq).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.bytes() else null
                }
            }.getOrNull()

            if (frame != null && frame.isNotEmpty()) {
                lastTelemetry = lastTelemetry.copy(
                    fps = 29.97f,
                    lastFrameMonoNanos = SystemClock.elapsedRealtimeNanos()
                )
            }
            emit(frame to lastTelemetry)
            delay(33L)
        }
    }

    override suspend fun setRecording(start: Boolean) {
        val cmd = if (start) "start" else "stop"
        sendControl("c.1.shooting.rec=$cmd")
        lastTelemetry = lastTelemetry.copy(isRecording = start)
    }

    override suspend fun triggerShutter() {
        sendControl("c.1.shooting.shutter=release")
    }

    override suspend fun triggerTouchAf(normalizedX: Float, normalizedY: Float) {
        val x = (normalizedX.coerceIn(0f, 1f) * 1000).toInt()
        val y = (normalizedY.coerceIn(0f, 1f) * 1000).toInt()
        sendControl("c.1.af.point=$x,$y")
    }

    override suspend fun setExposure(key: String, value: String) {
        val param = when (key.lowercase()) {
            "iso" -> "c.1.exp.iso=$value"
            "tv", "shutter" -> "c.1.exp.shutter=$value"
            "av", "aperture" -> "c.1.exp.iris=$value"
            "wb" -> "c.1.wb.kelvin=$value"
            else -> return
        }
        sendControl(param)
    }

    private fun sendControl(queryParam: String) {
        val sidPrefix = sessionId?.let { "s=$it&" }.orEmpty()
        val req = Request.Builder().url("$baseUrl/control.cgi?$sidPrefix$queryParam").get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("XC control.cgi failed: HTTP ${resp.code}")
        }
    }

    override suspend fun close() {
        if (!sessionOpened) return
        sessionOpened = false
        val sidParam = sessionId?.let { "?s=$it" }.orEmpty()
        runCatching {
            val req = Request.Builder().url("$baseUrl/close.cgi$sidParam").get().build()
            client.newCall(req).execute().close()
        }
        sessionId = null
    }

    companion object {
        fun parseSessionId(responseBody: String): String? {
            return responseBody.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("s:=") || it.startsWith("s=") }
                ?.substringAfter("=")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
        }

        fun extractKeyValue(responseBody: String, key: String): String? {
            return responseBody.lineSequence()
                .map { it.trim() }
                .firstOrNull { it.startsWith("$key:=") || it.startsWith("$key=") }
                ?.substringAfter("=")
                ?.trim()
        }
    }
}
