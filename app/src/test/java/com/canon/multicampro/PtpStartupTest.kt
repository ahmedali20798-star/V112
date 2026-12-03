package com.canon.multicampro

import com.canon.multicampro.data.driver.PtpStartup
import org.junit.Test
import org.junit.Assert.*
import java.io.IOException

class PtpStartupTest {
    @Test fun legacyRemoteAccepted() {
        val ops = mutableListOf<Int>()
        assertEquals(PtpStartup.Mode.REMOTE_ACCEPTED, PtpStartup.initialize { op, p ->
            ops.add(op); assertEquals(listOf(1), p.toList()); 0x2001
        })
        assertEquals(listOf(0x9114, 0x9115), ops)
    }
    @Test fun generalErrorPermitsEventProbeOnly() {
        val ops = mutableListOf<Int>()
        val mode = PtpStartup.initialize { op, _ -> ops.add(op); if (op == 0x9114) 0x2002 else 0x2001 }
        assertEquals(PtpStartup.Mode.REMOTE_UNCONFIRMED, mode)
        assertEquals(listOf(0x9114, 0x9115), ops)
    }
    @Test fun accessDeniedStopsImmediately() {
        val ops = mutableListOf<Int>()
        try { PtpStartup.initialize { op, _ -> ops.add(op); 0x200f }; fail("must stop") }
        catch (e: IOException) { assertTrue(e.message.orEmpty().contains("200f")) }
        assertEquals(listOf(0x9114), ops)
    }
    @Test fun eventRejectedStops() {
        try { PtpStartup.initialize { _, _ -> 0x2002 }; fail("must stop") }
        catch (e: IOException) { assertTrue(e.message.orEmpty().contains("SetEventMode")) }
    }
    @Test fun probeRejectsAccessDeniedAndUnsupported() {
        assertTrue(PtpStartup.canProbeEvf(0x2002))
        assertTrue(PtpStartup.canProbeEvf(0x2019))
        assertEquals(false, PtpStartup.canProbeEvf(0x200f))
        assertEquals(false, PtpStartup.canProbeEvf(0x2005))
    }
}
