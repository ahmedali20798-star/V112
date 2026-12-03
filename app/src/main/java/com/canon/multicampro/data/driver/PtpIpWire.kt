package com.canon.multicampro.data.driver

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal object PtpIpWire {
    private const val MAX = 8 * 1024 * 1024
    data class Packet(val type: Int, val body: ByteArray)
    data class Result(val code: Int, val data: ByteArray?)
    fun buffer(bytes: ByteArray): ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private fun alloc(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    fun ints(vararg values: Int): ByteArray = alloc(values.size * 4).apply { values.forEach { putInt(it) } }.array()
    fun send(s: Socket, type: Int, body: ByteArray) {
        s.getOutputStream().apply { write(ints(8 + body.size, type)); write(body); flush() }
    }
    fun read(s: Socket): Packet {
        val input = DataInputStream(s.getInputStream())
        val head = ByteArray(8).also(input::readFully)
        val b = buffer(head)
        val length = b.int
        if (length !in 8..MAX) throw IOException("PTP/IP invalid packet size $length")
        return Packet(b.int, ByteArray(length - 8).also(input::readFully))
    }
    fun transact(s: Socket, op: Int, tx: Int, params: IntArray, data: ByteArray?): Result {
        require(params.size <= 5)
        val req = alloc(10 + params.size * 4).putInt(if (data == null) 1 else 2).putShort(op.toShort()).putInt(tx)
        params.forEach { req.putInt(it) }
        send(s, 6, req.array())
        if (data != null) {
            send(s, 9, alloc(12).putInt(tx).putLong(data.size.toLong()).array())
            send(s, 12, ints(tx) + data)
        }
        var length: Long? = null
        var ended = false
        val payload = ByteArrayOutputStream()
        repeat(4096) {
            val packet = read(s)
            val b = buffer(packet.body)
            when (packet.type) {
                13 -> send(s, 14, byteArrayOf())
                7 -> {
                    if (b.remaining() < 6) throw IOException("PTP/IP short response")
                    val code = b.short.toInt() and 0xffff
                    if (b.int != tx) throw IOException("PTP/IP response transaction mismatch")
                    if (code == 0x2001 && length != null && (!ended || payload.size().toLong() != length)) throw IOException("PTP/IP incomplete data")
                    return Result(code, if (length == null) null else payload.toByteArray())
                }
                9 -> {
                    if (length != null || b.remaining() != 12 || b.int != tx) throw IOException("PTP/IP invalid start data")
                    length = b.long
                    if (length !in 0L..MAX.toLong()) throw IOException("PTP/IP invalid data length")
                }
                10, 12 -> {
                    if (length == null || ended || b.remaining() < 4 || b.int != tx) throw IOException("PTP/IP invalid data packet")
                    if (payload.size().toLong() + b.remaining() > length!!) throw IOException("PTP/IP data overflow")
                    payload.write(packet.body, 4, b.remaining())
                    ended = packet.type == 12
                }
                else -> throw IOException("PTP/IP unexpected packet ${packet.type}")
            }
        }
        throw IOException("PTP/IP packet limit exceeded")
    }
}
