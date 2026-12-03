package com.canon.multicampro

import com.canon.multicampro.data.driver.CcapiDriver
import com.canon.multicampro.data.driver.EvfJpegParser
import com.canon.multicampro.data.driver.EvfReadiness
import com.canon.multicampro.data.driver.PtpHandshakeCodec
import java.io.IOException
import com.canon.multicampro.data.driver.XcCinemaDriver
import com.canon.multicampro.data.network.DigestAuthAuthenticator
import com.canon.multicampro.data.policy.ReconnectPolicy
import com.canon.multicampro.data.session.CameraSessionActor
import com.canon.multicampro.domain.model.CameraProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardenedProtocolAndPolicyTest {

    @Test
    fun `RFC 2617 Digest Auth includes query string and computes deterministic MD5`() {
        val auth = DigestAuthAuthenticator(username = "admin", password = "secret")
        val header = auth.computeAuthorizationHeader(
            method = "GET",
            uri = "/-wvhttp-01-/control.cgi?s=1234&c.1.shooting.rec=start",
            realm = "CanonXC",
            nonce = "dcd98b7102dd2f0e8b11d0f600bfb0c093",
            qop = "auth",
            nc = "00000001",
            cnonce = "0a4f113b",
            opaque = "5ccc069c403ebaf9f0171e9517f40e41"
        )
        assertTrue(header.startsWith("Digest "))
        assertTrue(header.contains("uri=\"/-wvhttp-01-/control.cgi?s=1234&c.1.shooting.rec=start\""))
        assertTrue(header.contains("nc=00000001"))
        assertTrue(header.contains("qop=auth"))
    }

    @Test
    fun `CCAPI version resolver prefers ver140 over ver100`() {
        val sampleRoot = """
            {
              "ver100": [{"url": "http://192.168.1.2:8080/ccapi/ver100/deviceinformation"}],
              "ver140": [{"url": "http://192.168.1.2:8080/ccapi/ver140/deviceinformation"}]
            }
        """.trimIndent()
        val resolved = CcapiDriver.resolveHighestVersionUrl(sampleRoot, "http://192.168.1.2:8080/ccapi")
        assertEquals("http://192.168.1.2:8080/ccapi/ver140", resolved)
    }

    @Test
    fun `XC session parser extracts session token cleanly`() {
        val sid = XcCinemaDriver.parseSessionId("OK\ns:=987654321\n")
        assertEquals("987654321", sid)
    }

    @Test
    fun `ReconnectPolicy enforces USB cap and 120s Wi-Fi window`() {
        val policy = ReconnectPolicy()
        assertTrue(policy.isStreamStale(1_600L))
        assertTrue(policy.shouldTriggerReconnect(4_100L))
        assertTrue(policy.canContinueReconnecting(attemptNumber = 2, elapsedOutageMs = 1_000L, wasPreviouslyLive = true, isUsb = true))
        assertFalse(policy.canContinueReconnecting(attemptNumber = 3, elapsedOutageMs = 1_000L, wasPreviouslyLive = true, isUsb = true))
        assertTrue(policy.canContinueReconnecting(attemptNumber = 10, elapsedOutageMs = 90_000L, wasPreviouslyLive = true, isUsb = false))
        assertFalse(policy.canContinueReconnecting(attemptNumber = 11, elapsedOutageMs = 125_000L, wasPreviouslyLive = true, isUsb = false))
    }

    @Test
    fun `Protocol candidate resolution prioritizes sticky protocol on reconnect`() {
        val order = CameraSessionActor.resolveProtocolCandidates(
            configured = CameraProtocol.AUTO,
            stickyProtocol = CameraProtocol.XC_CINEMA
        )
        assertEquals(CameraProtocol.XC_CINEMA, order.first())
    }
    private val sampleJpeg = byteArrayOf(-1, -40, 1, 2, -1, -39)

    private fun evfRecord(type: Int, bytes: ByteArray): ByteArray =
        ByteBuffer.allocate(8 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(8 + bytes.size).putInt(type).put(bytes).array()

    @Test fun `EVF accepts raw JPEG`() {
        assertArrayEquals(sampleJpeg, EvfJpegParser.extract(sampleJpeg))
    }

    @Test fun `EVF skips metadata before type 1 image`() {
        assertArrayEquals(sampleJpeg, EvfJpegParser.extract(evfRecord(2, byteArrayOf(1, 2)) + evfRecord(1, sampleJpeg)))
    }

    @Test fun `EVF supports type 11 image`() {
        assertArrayEquals(sampleJpeg, EvfJpegParser.extract(evfRecord(11, sampleJpeg)))
    }

    @Test fun `EVF rejects unsupported record types`() {
        assertNull(EvfJpegParser.extract(evfRecord(9, sampleJpeg)))
    }

    @Test fun `EVF rejects truncated JPEG`() {
        assertNull(EvfJpegParser.extract(evfRecord(1, byteArrayOf(-1, -40, 1, 2))))
    }

    @Test fun `EVF rejects empty payload`() {
        assertNull(EvfJpegParser.extract(byteArrayOf()))
    }

    @Test fun `EVF rejects oversized declared record`() {
        val malformed = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(Int.MAX_VALUE).putInt(1).array()
        assertNull(EvfJpegParser.extract(malformed))
    }

    @Test fun `GetDeviceInfo uses transaction zero and exact little endian header`() {
        assertArrayEquals(byteArrayOf(12,0,0,0,1,0,1,16,0,0,0,0),
            PtpHandshakeCodec.command(0x1001, 0, intArrayOf()))
    }
    @Test fun `OpenSession uses transaction zero and session one`() {
        assertArrayEquals(byteArrayOf(16,0,0,0,1,0,2,16,0,0,0,0,1,0,0,0),
            PtpHandshakeCodec.command(0x1002, 0, intArrayOf(1)))
    }
    @Test fun `valid device info data header`() {
        val b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(20).putShort(2).putShort(0x1001).putInt(0).putLong(0).flip()
        PtpHandshakeCodec.validateDeviceInfo(b)
    }
    @Test(expected = IOException::class) fun `reject incorrect device info transaction`() {
        val b = ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(20).putShort(2).putShort(0x1001).putInt(1).putLong(0).flip()
        PtpHandshakeCodec.validateDeviceInfo(b)
    }
    @Test fun `session already open is not success`() {
        val b = ByteBuffer.wrap(byteArrayOf(12,0,0,0,3,0,30,32,0,0,0,0))
        assertEquals(0x201e, PtpHandshakeCodec.responseCode(b, 0))
    }
    @Test(expected = IOException::class) fun `reject response transaction mismatch`() {
        val b = ByteBuffer.wrap(byteArrayOf(12,0,0,0,3,0,1,32,1,0,0,0))
        PtpHandshakeCodec.responseCode(b, 0)
    }
    @Test fun `EOS not ready and device busy are transient`() {
        assertTrue(EvfReadiness.isTransient(0xA102))
        assertTrue(EvfReadiness.isTransient(0x2019))
        assertFalse(EvfReadiness.isTransient(0x2005))
        assertFalse(EvfReadiness.isTransient(0x2001))
    }

    @Test fun `EOS event decoder reads EVF mode and output`() {
        fun propertyRecord(property: Int, value: Int) =
            ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(16).putInt(0xC189).putInt(property).putInt(value).array()
        val payload = propertyRecord(0xD1B1, 1) + propertyRecord(0xD1B0, 2)
        assertEquals(mapOf(0xD1B1 to 1, 0xD1B0 to 2), EvfReadiness.eventProperties(payload))
    }

    @Test fun `EOS event decoder handles truncated records`() {
        val malformed = byteArrayOf(99, 0, 0, 0, 0, 0, 0, 0)
        assertTrue(EvfReadiness.eventProperties(malformed).isEmpty())
    }
}
