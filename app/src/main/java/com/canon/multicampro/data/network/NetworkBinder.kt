package com.canon.multicampro.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.SocketFactory

/** Keep local Wi-Fi available and resolve a fresh network for every new socket.
 * Never bind the whole process or silently fall back to cellular.
 */
class NetworkBinder(context: Context) {
    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var requested = false
    private var closed = false
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {}

    // Lazy: USB-only usage must not initiate a Wi-Fi request.
    @Synchronized
    private fun ensureWifiRequest() {
        if (closed) throw IOException("Wi-Fi binder closed")
        if (requested) return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            connectivityManager.requestNetwork(request, networkCallback)
            requested = true
        } catch (e: RuntimeException) {
            throw IOException("Wi-Fi request failed: ${e.message}", e)
        }
    }

    @Suppress("DEPRECATION") // Fresh snapshot only at socket creation, not per video frame.
    private fun selectNetwork(target: InetAddress?): Network {
        ensureWifiRequest()
        val active = connectivityManager.activeNetwork
        val candidates = connectivityManager.allNetworks.mapNotNull { net ->
            val caps = connectivityManager.getNetworkCapabilities(net) ?: return@mapNotNull null
            if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@mapNotNull null
            val links = connectivityManager.getLinkProperties(net) ?: return@mapNotNull null
            if (links.linkAddresses.isEmpty()) return@mapNotNull null
            val prefix = if (target == null) 0 else links.routes
                .filter { it.destination.contains(target) }
                .maxOfOrNull { it.destination.prefixLength } ?: return@mapNotNull null
            Triple(net, prefix, net == active)
        }
        return candidates.maxWithOrNull(compareBy<Triple<Network, Int, Boolean>> { it.second }
            .thenBy { if (it.third) 1 else 0 })?.first
            ?: throw IOException("No ready Wi-Fi route${target?.hostAddress?.let { " to $it" }.orEmpty()}; keep Wi-Fi connected")
    }

    private fun numericIpv4(host: String): InetAddress? {
        val parts = host.trim().split('.')
        if (parts.size != 4) return null
        val values = parts.map { it.toIntOrNull() ?: return null }
        if (values.any { it !in 0..255 }) return null
        return InetAddress.getByAddress(values.map { it.toByte() }.toByteArray())
    }

    private fun resolveOnWifi(host: String): List<InetAddress> =
        numericIpv4(host)?.let { listOf(it) } ?: selectNetwork(null).getAllByName(host).toList()

    private fun openBoundSocket(target: InetAddress?): Socket {
        // Re-check Android's current network after a disappearing network or incomplete DHCP.
        // Only retries socket binding, never a camera command or recording action.
        var last: IOException? = null
        repeat(4) { attempt ->
            val socket = Socket()
            try {
                val net = selectNetwork(target)
                net.bindSocket(socket)
                return socket
            } catch (e: IOException) {
                runCatching { socket.close() }
                last = e
                if (attempt < 3) {
                    try { Thread.sleep(350L) }
                    catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw IOException("Wi-Fi binding interrupted", interrupted)
                    }
                }
            } catch (e: RuntimeException) {
                runCatching { socket.close() }
                throw IOException("Wi-Fi binding failed: ${e.message}", e)
            }
        }
        throw IOException("Wi-Fi unavailable or changed: ${last?.message}; reconnect phone Wi-Fi", last)
    }

    fun createBoundSocketFactory(host: String): SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = openBoundSocket(numericIpv4(host))

        private fun connect(address: InetAddress, port: Int, local: InetAddress? = null, localPort: Int = 0): Socket {
            val socket = openBoundSocket(address)
            try {
                if (local != null || localPort != 0) socket.bind(InetSocketAddress(local, localPort))
                socket.connect(InetSocketAddress(address, port), 4000)
                return socket
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }
        override fun createSocket(host: String, port: Int): Socket = connect(resolveOnWifi(host).first(), port)
        override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int): Socket =
            connect(resolveOnWifi(host).first(), port, localHost, localPort)
        override fun createSocket(host: InetAddress, port: Int): Socket = connect(host, port)
        override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
            connect(address, port, localAddress, localPort)
    }

    fun buildBoundOkHttpClient(
        host: String,
        username: String = "admin",
        password: String = "",
        readTimeoutSec: Long = 10L
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .readTimeout(readTimeoutSec, TimeUnit.SECONDS)
            .retryOnConnectionFailure(false)
            .proxy(Proxy.NO_PROXY)
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    return resolveOnWifi(hostname)
                }
            })
            .socketFactory(createBoundSocketFactory(host))
        if (password.isNotEmpty()) builder.authenticator(DigestAuthAuthenticator(username, password))
        return builder.build()
    }

    @Synchronized
    fun shutdown() {
        closed = true
        if (requested) {
            runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            requested = false
        }
    }
}
