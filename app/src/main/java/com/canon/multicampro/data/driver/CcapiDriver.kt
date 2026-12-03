package com.canon.multicampro.data.driver

import android.os.SystemClock
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.CameraTelemetry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.isActive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * Canon CCAPI v1.0 - v1.4.0f Driver (EOS R1, R5 II, R6 III, R6 II, R5C Photo, R8, R6, R7).
 */
class CcapiDriver(
    private val host: String,
    private val port: Int,
    private val client: OkHttpClient
) : ICameraDriver {

    override val protocol: CameraProtocol = CameraProtocol.CCAPI
    override val identityKey: String get() = "ccapi://$host:$port"

    private var liveViewRequested = false
    private var apiBase: String = "http://$host:$port/ccapi/ver100"
    private var lastTelemetry = CameraTelemetry(modelName = "Canon CCAPI ($host)")

    override suspend fun connect(): CameraTelemetry {
        val rootUrl = "http://$host:$port/ccapi"
        val req = Request.Builder().url(rootUrl).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("CCAPI probe failed: HTTP ${resp.code}")
            val bodyStr = resp.body?.string().orEmpty()
            apiBase = resolveHighestVersionUrl(bodyStr, rootUrl)
        }

        val infoJson = getJson("$apiBase/deviceinformation")
        val model = infoJson.optString("productname", "Canon EOS")
        val serial = infoJson.optString("serialnumber", host)

        liveViewRequested = true
        postJson("$apiBase/shooting/liveview", JSONObject().apply {
            put("liveviewsize", "medium")
            put("cameradisplay", "on")
        })

        lastTelemetry = lastTelemetry.copy(
            modelName = model,
            serialOrIdentity = serial,
            lastFrameMonoNanos = SystemClock.elapsedRealtimeNanos()
        )
        return lastTelemetry
    }

    override fun streamFramesAndTelemetry(): Flow<Pair<ByteArray?, CameraTelemetry>> = flow {
        var frameCount = 0
        var windowStartNanos = SystemClock.elapsedRealtimeNanos()
        var pollCounter = 0

        while (currentCoroutineContext().isActive) {
            val frameBytes = fetchSingleFlipFrame()
            val now = SystemClock.elapsedRealtimeNanos()
            if (frameBytes != null && frameBytes.isNotEmpty()) {
                frameCount++
                val elapsedSec = (now - windowStartNanos) / 1_000_000_000.0
                val measuredFps = if (elapsedSec >= 1.0) {
                    val fps = (frameCount / elapsedSec).toFloat()
                    frameCount = 0
                    windowStartNanos = now
                    fps
                } else {
                    lastTelemetry.fps
                }
                lastTelemetry = lastTelemetry.copy(
                    fps = measuredFps,
                    lastFrameMonoNanos = now
                )
            }

            if (pollCounter++ % 15 == 0) {
                refreshTelemetryFromEvents()
            }

            emit(frameBytes to lastTelemetry)
            delay(33L)
        }
    }

    private fun fetchSingleFlipFrame(): ByteArray? {
        val req = Request.Builder().url("$apiBase/shooting/liveview/flip").get().build()
        return runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.bytes() else null
            }
        }.getOrNull()
    }

    private fun refreshTelemetryFromEvents() {
        runCatching {
            val json = getJson("$apiBase/event/polling?continue=off")
            val recStatus = json.optJSONObject("movierecording")?.optString("value")
            val tv = json.optJSONObject("tv")?.optString("value") ?: lastTelemetry.shutterSpeed
            val av = json.optJSONObject("av")?.optString("value") ?: lastTelemetry.aperture
            val iso = json.optJSONObject("iso")?.optString("value") ?: lastTelemetry.iso
            val wb = json.optJSONObject("wb")?.optString("value") ?: lastTelemetry.whiteBalance
            lastTelemetry = lastTelemetry.copy(
                shutterSpeed = tv,
                aperture = av,
                iso = iso,
                whiteBalance = wb,
                isRecording = recStatus?.equals("start", ignoreCase = true) ?: lastTelemetry.isRecording
            )
        }
    }

    override suspend fun setRecording(start: Boolean) {
        val action = if (start) "start" else "stop"
        postJson("$apiBase/shooting/control/recbutton", JSONObject().apply {
            put("action", action)
        })
        lastTelemetry = lastTelemetry.copy(isRecording = start)
    }

    override suspend fun triggerShutter() {
        val url = "$apiBase/shooting/control/shutterbutton/manual"
        postJson(url, JSONObject().apply { put("action", "full_press"); put("af", true) })
        delay(80L)
        postJson(url, JSONObject().apply { put("action", "release"); put("af", false) })
    }

    override suspend fun triggerTouchAf(normalizedX: Float, normalizedY: Float) {
        val px = (normalizedX.coerceIn(0f, 1f) * lastTelemetry.liveViewWidth).toInt()
        val py = (normalizedY.coerceIn(0f, 1f) * lastTelemetry.liveViewHeight).toInt()
        postJson("$apiBase/shooting/control/af", JSONObject().apply {
            put("action", "start")
            put("position", JSONObject().apply {
                put("x", px)
                put("y", py)
            })
        })
    }

    override suspend fun setExposure(key: String, value: String) {
        val endpoint = when (key.lowercase()) {
            "iso" -> "iso"
            "tv", "shutter" -> "tv"
            "av", "aperture" -> "av"
            "wb" -> "wb"
            else -> return
        }
        putJson("$apiBase/shooting/settings/$endpoint", JSONObject().apply {
            put("value", value)
        })
    }

    override suspend fun close() {
        if (!liveViewRequested) return
        liveViewRequested = false
        runCatching {
            postJson("$apiBase/shooting/liveview", JSONObject().apply {
                put("liveviewsize", "off")
                put("cameradisplay", "on")
            })
        }
    }

    private fun getJson(url: String): JSONObject {
        val req = Request.Builder().url(url).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GET $url failed: HTTP ${resp.code}")
            return JSONObject(resp.body?.string() ?: "{}")
        }
    }

    private fun postJson(url: String, payload: JSONObject) {
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url(url).post(body).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("POST $url failed: HTTP ${resp.code}")
        }
    }

    private fun putJson(url: String, payload: JSONObject) {
        val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val req = Request.Builder().url(url).put(body).build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("PUT $url failed: HTTP ${resp.code}")
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val VERSION_PRIORITY = listOf("ver140", "ver130", "ver120", "ver110", "ver100")

        fun resolveHighestVersionUrl(rootJson: String, fallbackRoot: String): String {
            val obj = runCatching { JSONObject(rootJson) }.getOrNull() ?: return "$fallbackRoot/ver100"
            for (ver in VERSION_PRIORITY) {
                val arr = obj.optJSONArray(ver) ?: continue
                if (arr.length() > 0) {
                    val firstUrl = arr.optJSONObject(0)?.optString("url").orEmpty()
                    val idx = firstUrl.indexOf("/ccapi/$ver")
                    if (idx >= 0) {
                        return firstUrl.substring(0, idx + "/ccapi/$ver".length)
                    }
                }
            }
            return "$fallbackRoot/ver100"
        }
    }
}
