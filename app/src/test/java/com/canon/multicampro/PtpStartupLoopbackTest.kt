package com.canon.multicampro

import com.canon.multicampro.data.driver.PtpIpDriver
import com.canon.multicampro.data.driver.PtpIpWire
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

class PtpStartupLoopbackTest {
    @Test fun remoteErrorThenPreview() = exercise(true)
    @Test fun remoteErrorThenNoPreviewDoesNotWriteProperties() = exercise(false)

    private fun exercise(withFrame: Boolean) {
        val executor = Executors.newSingleThreadExecutor()
        try {
            ServerSocket(0, 2, InetAddress.getByName("127.0.0.1")).use { server ->
                server.soTimeout = 3000
                val expected = listOf(0x1002, 0x9114, 0x9115, 0x9116, 0x9153, 0x1003)
                val peer = executor.submit {
                    server.accept().use { command ->
                        command.soTimeout = 3000
                        assertEquals(1, PtpIpWire.read(command).type)
                        val ack = PtpIpWire.ints(7) + ByteArray(16) { it.toByte() } +
                            "Mock EOS\u0000".toByteArray(Charsets.UTF_16LE) + PtpIpWire.ints(0x10000)
                        PtpIpWire.send(command, 2, ack)
                        server.accept().use { event ->
                            assertEquals(3, PtpIpWire.read(event).type)
                            PtpIpWire.send(event, 4, byteArrayOf())
                            for (op in expected) {
                                val packet = PtpIpWire.read(command)
                                assertEquals(6, packet.type)
                                val body = PtpIpWire.buffer(packet.body)
                                body.int
                                assertEquals(op, body.short.toInt() and 0xffff)
                                val tx = body.int
                                if (op == 0x9153 && withFrame) {
                                    val jpeg = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte())
                                    PtpIpWire.send(command, 9, PtpIpWire.ints(tx, jpeg.size, 0))
                                    PtpIpWire.send(command, 12, PtpIpWire.ints(tx) + jpeg)
                                }
                                val code = if (op == 0x9114 || (op == 0x9153 && !withFrame)) 0x2002 else 0x2001
                                PtpIpWire.send(command, 7, byteArrayOf(code.toByte(), (code shr 8).toByte()) + PtpIpWire.ints(tx))
                            }
                        }
                    }
                }
                val driver = PtpIpDriver("127.0.0.1", server.localPort, SocketFactory.getDefault(), ByteArray(16))
                runBlocking {
                    try {
                        if (withFrame) assertEquals("Mock EOS", driver.connect().modelName)
                        else {
                            try { driver.connect(); fail("must fail with no preview") }
                            catch (e: IOException) { assertTrue(e.message.orEmpty().contains("EVF state unavailable")) }
                        }
                    } finally { driver.close() }
                }
                peer.get(5, TimeUnit.SECONDS)
            }
        } finally { executor.shutdownNow() }
    }
}
