package com.canon.multicampro.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import com.canon.multicampro.domain.model.CanonDiscoveryWire
import com.canon.multicampro.domain.model.DiscoveredCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException

internal data class DiscoveryResult(val cameras: List<DiscoveredCamera>, val diagnostics: String)

/** User-initiated, bounded discovery; no automatic pairing or camera commands. */
internal class CameraDiscovery(context: Context) {
    private val app = context.applicationContext
    private val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    @Suppress("DEPRECATION")
    private fun wifiNetwork() = cm.allNetworks.filter { net ->
        val caps = cm.getNetworkCapabilities(net)
        caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            cm.getLinkProperties(net)?.linkAddresses?.any { it.address is Inet4Address } == true
    }.let { nets -> nets.firstOrNull { it == cm.activeNetwork } ?: nets.firstOrNull() }

    suspend fun scan(): DiscoveryResult = withContext(Dispatchers.IO) {
        val network = wifiNetwork() ?: return@withContext DiscoveryResult(emptyList(), "No ready Wi-Fi IPv4 network. Join the camera Wi-Fi or the same router first.")
        val lock = wifi.createMulticastLock("CineMultiCamDiscovery").apply { setReferenceCounted(false) }
        try {
            lock.acquire()
            coroutineScope {
                val mdns = async { scanMdns() }
                val ssdp = async { scanSsdp(network) }
                val passive = async { listenSsdp(network) }
                val a = mdns.await(); val b = ssdp.await(); val c = passive.await()
                DiscoveryResult(CanonDiscoveryWire.merge(a.cameras + b.cameras + c.cameras), "${a.diagnostics}; ${b.diagnostics}; ${c.diagnostics}")
            }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    @Suppress("DEPRECATION") // Legacy NSD API works on minSdk 26; resolve one service at a time.
    private suspend fun scanMdns(): DiscoveryResult {
        val events = Channel<NsdServiceInfo>(32)
        val results = mutableListOf<DiscoveredCamera>()
        var issue = ""
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) { events.close() }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { events.close(IllegalStateException("mDNS start $errorCode")) }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) { events.close() }
            override fun onServiceFound(serviceInfo: NsdServiceInfo) { events.trySend(serviceInfo) }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
        }
        var started = false
        try {
            nsd.discoverServices("_ptp._tcp.", NsdManager.PROTOCOL_DNS_SD, listener)
            started = true
            withTimeoutOrNull(9000L) {
                val seen = mutableSetOf<String>()
                for (service in events) {
                    if (!seen.add(service.serviceName)) continue
                    val resolved = withTimeoutOrNull(2500L) { resolve(service) } ?: continue
                    val address = resolved.host as? Inet4Address ?: continue
                    val ip = address.hostAddress ?: continue
                    val port = resolved.port
                    if (port in 1..65535) results.add(DiscoveredCamera(resolved.serviceName, ip, port, "mDNS"))
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { issue = ": ${e.message}" }
        finally {
            if (started) runCatching { nsd.stopServiceDiscovery(listener) }
            events.cancel()
        }
        return DiscoveryResult(results, "mDNS ${results.size}$issue")
    }

    @Suppress("DEPRECATION")
    private suspend fun resolve(service: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
        try {
            nsd.resolveService(service, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) { if (cont.isActive) cont.resume(null) }
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) { if (cont.isActive) cont.resume(serviceInfo) }
            })
        } catch (e: RuntimeException) { if (cont.isActive) cont.resume(null) }
    }

    private fun scanSsdp(network: android.net.Network): DiscoveryResult {
        val results = mutableListOf<DiscoveredCamera>()
        var issue = ""
        try {
            DatagramSocket(null).use { socket ->
                network.bindSocket(socket)
                socket.bind(java.net.InetSocketAddress(0))
                socket.soTimeout = 500
                val group = InetAddress.getByName("239.255.255.250")
                val query = CanonDiscoveryWire.query(CanonDiscoveryWire.EOS_SERVICE)
                val deadline = System.nanoTime() + 5_000_000_000L
                socket.send(DatagramPacket(query, query.size, group, 1900))
                while (System.nanoTime() < deadline && results.size < 32) {
                    val packet = DatagramPacket(ByteArray(8192), 8192)
                    try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                    val ip = packet.address.hostAddress ?: continue
                    CanonDiscoveryWire.parseReply(String(packet.data, 0, packet.length, Charsets.US_ASCII), ip)?.let { camera ->
                        if (results.none { it.host == camera.host }) results.add(camera)
                    }
                }
            }
        } catch (e: Exception) { issue = ": ${e.message}" }
        return DiscoveryResult(results, "SSDP ${results.size}$issue")
    }

    private fun listenSsdp(network: android.net.Network): DiscoveryResult {
        val results = mutableListOf<DiscoveredCamera>()
        var issue = ""
        try {
            val interfaceName = cm.getLinkProperties(network)?.interfaceName ?: error("No Wi-Fi interface")
            val iface = NetworkInterface.getByName(interfaceName) ?: error("Wi-Fi interface disappeared")
            val group = InetSocketAddress(InetAddress.getByName("239.255.255.250"), 1900)
            MulticastSocket(null).use { socket ->
                socket.reuseAddress = true
                network.bindSocket(socket)
                socket.bind(InetSocketAddress(1900))
                socket.joinGroup(group, iface)
                try {
                    socket.soTimeout = 500
                    val deadline = System.nanoTime() + 7_000_000_000L
                    while (System.nanoTime() < deadline && results.size < 32) {
                        val packet = DatagramPacket(ByteArray(8192), 8192)
                        try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                        val ip = packet.address.hostAddress ?: continue
                        CanonDiscoveryWire.parseReply(String(packet.data, 0, packet.length, Charsets.US_ASCII), ip)?.let { camera ->
                            if (results.none { it.host == camera.host }) results.add(camera)
                        }
                    }
                } finally { runCatching { socket.leaveGroup(group, iface) } }
            }
        } catch (e: Exception) { issue = ": ${e.message}" }
        return DiscoveryResult(results, "SSDP listener ${results.size}$issue")
    }
}
