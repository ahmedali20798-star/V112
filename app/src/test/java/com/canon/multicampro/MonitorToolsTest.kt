package com.canon.multicampro.ui

import com.canon.multicampro.data.driver.CameraStatusReader
import com.canon.multicampro.data.driver.EosControls
import com.canon.multicampro.domain.model.CameraTelemetry
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MonitorToolsTest {
    @Test fun identityCubeAndMalformedLut() {
        val lut = CubeLut.parse("LUT_3D_SIZE 2\n0 0 0\n1 0 0\n0 1 0\n1 1 0\n0 0 1\n1 0 1\n0 1 1\n1 1 1")
        assertEquals(0xff1f59be.toInt(), lut.color(31, 89, 190))
        assertTrue(runCatching { CubeLut.parse("LUT_3D_SIZE 33\n0 0 0") }.isFailure)
    }
    @Test fun zebraAndFalseColor() {
        val high = 0xfffafafa.toInt(); val low = 0xfff0f0f0.toInt()
        assertEquals(-1, MonitorMath.transform(high, 0, 0, MonitorOptions(zebra = 95)))
        assertEquals(low, MonitorMath.transform(low, 0, 0, MonitorOptions(zebra = 95)))
        assertNotEquals(MonitorMath.falseColor(0), MonitorMath.falseColor(255))
    }
    @Test fun guidesAndPerSlotOptions() {
        val (w, h) = MonitorMath.guideSize(1920f, 1080f, 9f / 16)
        assertEquals(607.5f, w, .01f); assertEquals(1080f, h, .01f)
        val options = MutableList(4) { MonitorOptions() }
        options[2] = options[2].copy(falseColor = true, guide = FrameGuide.VERTICAL)
        assertFalse(options[0].falseColor); assertTrue(options[2].falseColor)
    }
    @Test fun realStatusDataAndUnknownValues() {
        val result = CameraStatusReader.read { op, _ -> when(op) {
            0x1015 -> byteArrayOf(82)
            0x1004 -> ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0x10001).array()
            0x1005 -> ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN).putShort(4).putShort(2).putShort(0).putLong(128000000000L).putLong(64000000000L).putInt(100).array()
            else -> null
        } }
        assertEquals("82%", result.battery); assertEquals(64000000000L, result.freeBytes ?: -1L)
        assertNull(CameraStatusReader.battery(byteArrayOf(-1)))
        assertNull(CameraStatusReader.storageIds(byteArrayOf(1, 0, 0, 0)))
        assertNull(CameraStatusReader.read { _, _ -> null }.freeBytes)
    }
    @Test fun eosStatusAndNaturalExposure() {
        fun event(id: Int, value: Int) = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(16).putInt(0xc189).putInt(id).putInt(value).array()
        val payload = event(0xd103, 0x60) + event(0xd102, 0x65) + event(0xd101, 0x20) +
            event(0xd109, 9) + event(0xd10a, 5600) + event(0xd111, 4)
        val t = EosControls.update(CameraTelemetry(), EosControls.eventValues(payload))
        assertEquals("800", t.iso)
        assertEquals("1/50", t.shutterSpeed)
        assertEquals("f/2.8", t.aperture)
        assertEquals("5600K", t.whiteBalance)
        assertEquals("~75%", t.batteryLevel)
        assertEquals(0xd103 to 0x60, EosControls.encode("iso", "800"))
        assertEquals(0xd102 to 0x65, EosControls.encode("tv", "1/50"))
        assertEquals(0xd101 to 0x20, EosControls.encode("av", "f/2.8"))
        assertEquals(0xd10a to 5600, EosControls.encode("wb", "5600K"))
        assertTrue(runCatching { EosControls.encode("iso", "777") }.isFailure)
        assertTrue(EosControls.eventValues(payload.copyOf(7)).isEmpty())
        assertNull(EosControls.battery(99))
    }
    @Test fun eosStorageFallback() {
        val status = CameraStatusReader.read { op, _ -> when (op) {
            0x9101 -> ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0x10001).array()
            0x9102 -> ByteBuffer.allocate(26).order(ByteOrder.LITTLE_ENDIAN)
                .putShort(4).putShort(2).putShort(0).putLong(128000000000L).putLong(64000000000L).putInt(100).array()
            else -> null
        } }
        assertEquals(64000000000L, status.freeBytes ?: -1L)
        assertNull(status.battery)
    }
}
