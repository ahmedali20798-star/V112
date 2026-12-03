package com.canon.multicampro

import com.canon.multicampro.domain.model.CameraEndpointConfig
import com.canon.multicampro.domain.model.CameraProtocol
import com.canon.multicampro.domain.model.WifiConnectionPlan
import org.junit.Assert.assertEquals
import org.junit.Test

class WifiConnectionPlanTest {
    private val config = CameraEndpointConfig(0, "CAM A", "172.16.0.228")
    @Test fun autoUsesDistinctDefaultPorts() {
        val candidates = WifiConnectionPlan.candidates(CameraProtocol.AUTO, null, config.host)
        assertEquals(listOf(CameraProtocol.CCAPI, CameraProtocol.PTP_IP, CameraProtocol.XC_CINEMA), candidates)
        assertEquals(listOf(8080, 15740, 80), candidates.map { WifiConnectionPlan.portFor(config, it) })
    }
    @Test fun explicitPortIsPreserved() {
        val manual = config.copy(protocol = CameraProtocol.PTP_IP, port = 15741)
        assertEquals(listOf(CameraProtocol.PTP_IP), WifiConnectionPlan.candidates(manual.protocol, null, manual.host))
        assertEquals(15741, WifiConnectionPlan.portFor(manual, CameraProtocol.PTP_IP))
    }
    @Test fun usbAutoDoesNotProbeNetwork() {
        assertEquals(listOf(CameraProtocol.USB_PTP), WifiConnectionPlan.candidates(CameraProtocol.AUTO, null, "usb-17"))
        assertEquals(0, WifiConnectionPlan.portFor(config, CameraProtocol.USB_PTP))
    }
    @Test fun reconnectPrioritizesWorkingProtocol() {
        assertEquals(CameraProtocol.PTP_IP, WifiConnectionPlan.candidates(CameraProtocol.AUTO, CameraProtocol.PTP_IP, config.host).first())
    }
}
