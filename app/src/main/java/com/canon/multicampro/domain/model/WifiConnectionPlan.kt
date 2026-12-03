package com.canon.multicampro.domain.model

object WifiConnectionPlan {
    fun defaultPort(protocol: CameraProtocol): Int = when (protocol) {
        CameraProtocol.CCAPI -> 8080
        CameraProtocol.PTP_IP -> 15740
        CameraProtocol.XC_CINEMA -> 80
        CameraProtocol.USB_PTP, CameraProtocol.AUTO -> 0
    }

    fun candidates(configured: CameraProtocol, sticky: CameraProtocol?, host: String = ""): List<CameraProtocol> {
        if (configured != CameraProtocol.AUTO) return listOf(configured)
        if (host.equals("usb", ignoreCase = true) || host.startsWith("usb-", ignoreCase = true)) {
            return listOf(CameraProtocol.USB_PTP)
        }
        val order = listOf(CameraProtocol.CCAPI, CameraProtocol.PTP_IP, CameraProtocol.XC_CINEMA)
        return if (sticky != null && sticky in order) listOf(sticky) + order.filterNot { it == sticky } else order
    }

    fun portFor(config: CameraEndpointConfig, candidate: CameraProtocol): Int =
        if (candidate == CameraProtocol.USB_PTP) 0
        else if (config.protocol == CameraProtocol.AUTO || config.port == 0) defaultPort(candidate)
        else config.port
}
