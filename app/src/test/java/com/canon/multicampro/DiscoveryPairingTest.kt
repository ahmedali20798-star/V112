package com.canon.multicampro

import com.canon.multicampro.data.driver.PtpIpWire
import com.canon.multicampro.data.driver.PtpPairingAck
import com.canon.multicampro.data.driver.PtpPairingHandshake
import com.canon.multicampro.domain.model.CanonDiscoveryWire
import com.canon.multicampro.domain.model.DiscoveredCamera
import org.junit.Test
import org.junit.Assert.*
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DiscoveryPairingTest {
    @Test fun ssdpSearchAndReply() {
        val target = CanonDiscoveryWire.EOS_SERVICE
        assertTrue(String(CanonDiscoveryWire.query(target)).endsWith("ST: $target\r\n\r\n"))
        val found = CanonDiscoveryWire.parseReply("HTTP/1.1 200 OK\r\nST: $target\r\n\r\n", "172.16.0.228")
        assertEquals("172.16.0.228", found?.host)
        assertEquals(15740, found?.port)
        val announced = CanonDiscoveryWire.parseReply("NOTIFY * HTTP/1.1\r\nNT: $target\r\nNTS: ssdp:alive\r\n\r\n", "172.16.0.228")
        assertEquals(found, announced)
    }
    @Test fun rejectUnrelatedAdvertisements() {
        val target = CanonDiscoveryWire.SMARTPHONE_SERVICE
        assertNull(CanonDiscoveryWire.parseReply("HTTP/1.1 200 OK\r\nST: $target\r\n", "192.168.1.3"))
        assertNull(CanonDiscoveryWire.parseReply("NOTIFY * HTTP/1.1\r\nST: ${CanonDiscoveryWire.EOS_SERVICE}", "192.168.1.3"))
        assertNull(CanonDiscoveryWire.parseReply("HTTP/1.1 200 OK\r\nST: ${CanonDiscoveryWire.EOS_SERVICE}", "300.1.2.3"))
    }
    @Test fun mergeDiscoveryResults() {
        val a = DiscoveredCamera("Canon EOS", "192.168.1.3", 15740, "SSDP")
        val b = a.copy(name = "EOS R6", source = "mDNS")
        assertEquals(listOf(b), CanonDiscoveryWire.merge(listOf(a, b, b.copy(port = 0))))
    }
    private fun ackBody() = PtpIpWire.ints(7) + ByteArray(16) { (it + 1).toByte() } +
        "EOS R6 II\u0000".toByteArray(Charsets.UTF_16LE) + PtpIpWire.ints(0x10000)
    @Test fun parseAck() {
        val result = PtpPairingAck.parse(2, ackBody())
        assertEquals(7, result.connectionId)
        assertEquals("EOS R6 II", result.cameraName)
        assertEquals("0102030405060708090a0b0c0d0e0f10", result.guid)
    }
    @Test fun rejectedAndMalformedAck() {
        try { PtpPairingAck.parse(5, PtpIpWire.ints(2)); fail("expected rejection") }
        catch (e: IOException) { assertTrue(e.message.orEmpty().contains("reason=2")) }
        try { PtpPairingAck.parse(2, ByteArray(4)); fail("expected malformed ACK") }
        catch (e: IOException) { assertTrue(e.message.orEmpty().contains("invalid")) }
    }
    @Test fun twoChannelLoopbackHandshake() {
        val executor = Executors.newSingleThreadExecutor()
        val guid = ByteArray(16) { it.toByte() }
        try {
            ServerSocket(0, 2, InetAddress.getLoopbackAddress()).use { server ->
                server.soTimeout = 3000
                val peer = executor.submit {
                    server.accept().use { command ->
                        command.soTimeout = 3000
                        val init = PtpIpWire.read(command)
                        assertEquals(1, init.type)
                        assertArrayEquals(guid, init.body.copyOfRange(0, 16))
                        PtpIpWire.send(command, 2, ackBody())
                        server.accept().use { event ->
                            event.soTimeout = 3000
                            val eventInit = PtpIpWire.read(event)
                            assertEquals(3, eventInit.type)
                            assertEquals(7, PtpIpWire.buffer(eventInit.body).int)
                            PtpIpWire.send(event, 4, byteArrayOf())
                        }
                    }
                }
                Socket(InetAddress.getLoopbackAddress(), server.localPort).use { command ->
                    command.soTimeout = 3000
                    val pairing = PtpPairingHandshake.command(command, guid)
                    Socket(InetAddress.getLoopbackAddress(), server.localPort).use { event ->
                        event.soTimeout = 3000
                        PtpPairingHandshake.event(event, pairing.connectionId)
                    }
                }
                peer.get(4, TimeUnit.SECONDS)
            }
        } finally { executor.shutdownNow() }
    }
}
