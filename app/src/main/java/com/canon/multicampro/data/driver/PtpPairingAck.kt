package com.canon.multicampro.data.driver

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class PtpPairingAck(val connectionId: Int, val guid: String?, val cameraName: String) {
    companion object {
        fun parse(type: Int, body: ByteArray): PtpPairingAck {
            if (type == 5) {
                val reason = if (body.size >= 4) ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).int.toString() else "unknown"
                throw IOException("PTP/IP pairing rejected: reason=$reason; select EOS Utility / Add a device")
            }
            if (type != 2 || body.size < 26 || (body.size - 24) % 2 != 0) throw IOException("PTP/IP invalid pairing ACK: type=$type bytes=${body.size}")
            val id = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN).int
            val guidBytes = body.copyOfRange(4, 20)
            val guid = guidBytes.takeUnless { bytes -> bytes.all { it == 0.toByte() } }?.joinToString("") { "%02x".format(it.toInt() and 255) }
            val raw = String(body, 20, body.size - 24, Charsets.UTF_16LE)
            if (!raw.endsWith('\u0000')) throw IOException("PTP/IP invalid camera name in pairing ACK")
            return PtpPairingAck(id, guid, raw.substringBefore('\u0000').ifBlank { "Canon EOS" })
        }
    }
}

internal object PtpPairingHandshake {
    // Preserve the v4 client name and persistent GUID so existing pairings remain valid.
    fun command(socket: java.net.Socket, guid: ByteArray): PtpPairingAck {
        require(guid.size == 16)
        PtpIpWire.send(socket, 1, guid + "CanonMultiCamPro\u0000".toByteArray(Charsets.UTF_16LE) + PtpIpWire.ints(0x10000))
        val ack = try { PtpIpWire.read(socket) } catch (e: java.net.SocketTimeoutException) {
            throw IOException("PTP/IP pairing ACK timeout; confirm on camera in EOS Utility mode", e)
        }
        return PtpPairingAck.parse(ack.type, ack.body)
    }

    fun event(socket: java.net.Socket, connectionId: Int) {
        PtpIpWire.send(socket, 3, PtpIpWire.ints(connectionId))
        val ack = PtpIpWire.read(socket)
        if (ack.type != 4 || ack.body.isNotEmpty()) throw IOException("PTP/IP event channel rejected: type=${ack.type}")
    }
}
