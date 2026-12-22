package com.dvguzman.tanatl

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress

private const val SERVICE = "_tanatl._tcp"

// Prefer the active LAN. A VPN can be the default network while Wi-Fi is still connected.
@Suppress("DEPRECATION") // A one-time snapshot, including API 26–30. No background network monitoring.
internal fun Context.lanAddress(): InetAddress {
    val manager = getSystemService(ConnectivityManager::class.java)
    val networks = (listOfNotNull(manager.activeNetwork) + manager.allNetworks).distinct()
    for (network in networks) {
        val caps = manager.getNetworkCapabilities(network) ?: continue
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
        manager.getLinkProperties(network)?.linkAddresses?.map { it.address }?.firstOrNull {
            it is Inet4Address && it.isSiteLocalAddress
        }?.let { return it }
    }
    throw RemoteException("Conecta el dispositivo a una red Wi-Fi o Ethernet con una dirección IPv4 privada.")
}

// Discovers only active Tanatl receivers. No subnet sweep and no profile information in mDNS.
internal class LocalDiscovery(context: Context) : Closeable {
    private companion object {
        // Android may keep a just-withdrawn service in its discovery cache for a short time.
        @Volatile var recentName = ""
        @Volatile var ignoreUntil = 0L
    }
    private val nsd = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    @Volatile private var closed = false

    fun advertise(name: String, port: Int, update: (String?) -> Unit) {
        val info = NsdServiceInfo().apply { serviceName = name; serviceType = SERVICE; setPort(port) }
        val callback = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                recentName = info.serviceName
                ignoreUntil = android.os.SystemClock.elapsedRealtime() + 150_000
                if (closed) runCatching { nsd.unregisterService(this) } else update(info.serviceName)
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) = update(null)
            override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
        }
        registration = callback
        runCatching { nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,callback) }.onFailure { update(null) }
    }

    fun discover(changed: (NsdServiceInfo, Boolean) -> Unit, failed: () -> Unit) {
        val callback = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) = failed()
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                if (info.serviceName == recentName && android.os.SystemClock.elapsedRealtime() < ignoreUntil) return
                if (!closed && info.serviceName.startsWith("Tanatl ") && validProfileText(info.serviceName,64))
                    changed(info,true)
            }
            override fun onServiceLost(info: NsdServiceInfo) { if (!closed) changed(info,false) }
        }
        discovery = callback
        runCatching { nsd.discoverServices(SERVICE,NsdManager.PROTOCOL_DNS_SD,callback) }.onFailure { failed() }
    }

    @Suppress("DEPRECATION") // Resolve only the selected service once, including on Fire OS.
    fun resolve(info: NsdServiceInfo, result: (Destination?) -> Unit) {
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(service: NsdServiceInfo, code: Int) = result(null)
            override fun onServiceResolved(service: NsdServiceInfo) {
                if (closed) return
                val addresses = if (Build.VERSION.SDK_INT >= 34) service.hostAddresses else listOfNotNull(service.host)
                val ip = addresses.firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
                result(if (ip == null) null else runCatching { Destination(ip,service.port) }.getOrNull())
            }
        }
        runCatching { nsd.resolveService(info,listener) }.onFailure { result(null) }
    }

    override fun close() {
        if (closed) return
        closed = true
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        registration?.let { runCatching { nsd.unregisterService(it) } }
    }
}
