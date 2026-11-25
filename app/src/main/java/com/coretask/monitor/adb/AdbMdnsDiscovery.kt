package com.coretask.monitor.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager

/**
 * Sucht per Android-eingebautem NsdManager (mDNS) automatisch nach den lokalen
 * Wireless-Debugging-Ports (_adb-tls-connect._tcp und _adb-tls-pairing._tcp),
 * sodass der Nutzer die Ports nicht manuell abtippen muss.
 */
class AdbMdnsDiscovery(
    context: Context,
    private val onConnectServiceFound: (host: String, port: Int) -> Unit,
    private val onPairingServiceFound: (host: String, port: Int) -> Unit
) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null

    private var connectListener: NsdManager.DiscoveryListener? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var running = false

    fun start() {
        if (running) return
        running = true
        runCatching {
            multicastLock = wifi?.createMulticastLock("coretask_mdns")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        }
        connectListener = startDiscovery(SERVICE_CONNECT, onConnectServiceFound)
        pairingListener = startDiscovery(SERVICE_PAIRING, onPairingServiceFound)
    }

    fun stop() {
        if (!running) return
        running = false
        connectListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        pairingListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        connectListener = null
        pairingListener = null
        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
    }

    private fun startDiscovery(
        serviceType: String,
        onFound: (String, Int) -> Unit
    ): NsdManager.DiscoveryListener {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                runCatching {
                    @Suppress("DEPRECATION")
                    nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(info: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = info.host?.hostAddress ?: "127.0.0.1"
                            val port = info.port
                            if (port > 0) {
                                onFound(host, port)
                            }
                        }
                    })
                }
            }
        }
        runCatching { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
        return listener
    }

    companion object {
        const val SERVICE_CONNECT = "_adb-tls-connect._tcp."
        const val SERVICE_PAIRING = "_adb-tls-pairing._tcp."
    }
}
