package com.canon.multicampro.domain.model

/** An advertisement is a candidate, not proof of camera identity or compatibility. */
data class DiscoveredCamera(val name: String, val host: String, val port: Int, val source: String)

internal object CanonDiscoveryWire {
    const val EOS_SERVICE = "urn:schemas-canon-com:service:ICPO-WFTEOSSystemService:1"
    const val SMARTPHONE_SERVICE = "urn:schemas-canon-com:service:ICPO-SmartPhoneEOSSystemService:1"
    fun query(service: String): ByteArray = (
        "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $service\r\n\r\n"
    ).toByteArray(Charsets.US_ASCII)

    fun parseReply(message: String, sourceIp: String): DiscoveredCamera? {
        if (!isIpv4(sourceIp)) return null
        val lines = message.lineSequence().toList()
        val first = lines.firstOrNull().orEmpty()
        val response = first.startsWith("HTTP/1.1 200 ", ignoreCase = true)
        val notification = first.equals("NOTIFY * HTTP/1.1", ignoreCase = true)
        if (!response && !notification) return null
        val headers = lines.drop(1).mapNotNull {
            val colon = it.indexOf(':')
            if (colon <= 0) null else it.substring(0, colon).trim().lowercase(java.util.Locale.ROOT) to it.substring(colon + 1).trim()
        }.toMap()
        if (notification && !headers["nts"].orEmpty().equals("ssdp:alive", ignoreCase = true)) return null
        val service = headers[if (notification) "nt" else "st"] ?: return null
        // Smartphone service alone does not establish EOS Utility compatibility.
        if (!service.equals(EOS_SERVICE, ignoreCase = true)) return null
        return DiscoveredCamera("Canon EOS ($sourceIp)", sourceIp, 15740, "SSDP")
    }

    fun isIpv4(host: String): Boolean {
        val parts = host.split('.')
        return parts.size == 4 && parts.all { it.isNotEmpty() && it.all(Char::isDigit) && (it.toIntOrNull() ?: -1) in 0..255 }
    }

    fun merge(candidates: List<DiscoveredCamera>): List<DiscoveredCamera> = candidates
        .filter { isIpv4(it.host) && it.port in 1..65535 }
        .groupBy { it.host to it.port }.values.map { group -> group.firstOrNull { it.source == "mDNS" } ?: group.first() }
        .sortedWith(compareBy({ it.name }, { it.host }))
}
