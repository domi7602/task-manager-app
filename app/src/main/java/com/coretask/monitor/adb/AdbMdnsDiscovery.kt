package com.coretask.monitor.adb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.annotation.RequiresApi
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sucht per Android-eingebautem NsdManager (mDNS) automatisch nach den lokalen
 * Wireless-Debugging-Ports (_adb-tls-connect._tcp und _adb-tls-pairing._tcp).
 *
 * Verbesserungen:
 * - API 34+: modernes registerServiceInfoCallback statt deprecated resolveService
 * - API 26–33: serialisierte Resolve-Queue verhindert FAILURE_ALREADY_ACTIVE
 * - Lokal-IP-Prüfung verhindert fremde Geräte im selben WLAN
 * - onServiceLost räumt veraltete Ports sauber auf
 */
class AdbMdnsDiscovery(
    context: Context,
    private val onConnectServiceFound: (host: String, port: Int) -> Unit,
    private val onPairingServiceFound: (host: String, port: Int) -> Unit,
    private val onConnectServiceLost: () -> Unit = {},
    private val onPairingServiceLost: () -> Unit = {}
) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private var multicastLock: WifiManager.MulticastLock? = null

    private var connectListener: NsdManager.DiscoveryListener? = null
    private var pairingListener: NsdManager.DiscoveryListener? = null
    private var running = false

    private val callbackExecutor = Executors.newSingleThreadExecutor()
    private val activeInfoCallbacks = ConcurrentHashMap<String, Any>()
    private val resolvedConnectNames = ConcurrentHashMap.newKeySet<String>()
    private val resolvedPairingNames = ConcurrentHashMap.newKeySet<String>()

    // Serialisierte Queue für Legacy-resolveService (API < 34)
    private val resolveQueue = ArrayDeque<Pair<NsdServiceInfo, Boolean>>()
    private val resolving = AtomicBoolean(false)

    @Synchronized
    fun start() {
        if (running) return
        running = true
        runCatching {
            multicastLock = wifi?.createMulticastLock("coretask_mdns")?.apply {
                setReferenceCounted(true)
                acquire()
            }
        }
        connectListener = startDiscovery(SERVICE_CONNECT, isConnect = true)
        pairingListener = startDiscovery(SERVICE_PAIRING, isConnect = false)
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        connectListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        pairingListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        connectListener = null
        pairingListener = null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            activeInfoCallbacks.values.forEach { cb ->
                runCatching { nsd.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback) }
            }
        }
        activeInfoCallbacks.clear()
        resolvedConnectNames.clear()
        resolvedPairingNames.clear()
        synchronized(resolveQueue) {
            resolveQueue.clear()
            resolving.set(false)
        }

        runCatching { multicastLock?.takeIf { it.isHeld }?.release() }
        multicastLock = null
    }

    private fun startDiscovery(
        serviceType: String,
        isConnect: Boolean
    ): NsdManager.DiscoveryListener {
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName ?: return
                if (isConnect && resolvedConnectNames.remove(name) && resolvedConnectNames.isEmpty()) {
                    onConnectServiceLost()
                } else if (!isConnect && resolvedPairingNames.remove(name) && resolvedPairingNames.isEmpty()) {
                    onPairingServiceLost()
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    activeInfoCallbacks.remove("$serviceType|$name")?.let { cb ->
                        runCatching { nsd.unregisterServiceInfoCallback(cb as NsdManager.ServiceInfoCallback) }
                    }
                }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!running) return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    registerModernCallback(serviceType, serviceInfo, isConnect)
                } else {
                    enqueueLegacyResolve(serviceInfo, isConnect)
                }
            }
        }
        runCatching { nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener) }
        return listener
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerModernCallback(serviceType: String, serviceInfo: NsdServiceInfo, isConnect: Boolean) {
        val key = "$serviceType|${serviceInfo.serviceName}"
        if (activeInfoCallbacks.containsKey(key)) return
        val cb = object : NsdManager.ServiceInfoCallback {
            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                activeInfoCallbacks.remove(key)
            }

            override fun onServiceUpdated(info: NsdServiceInfo) {
                val addresses = info.hostAddresses
                val port = info.port
                if (port > 0 && isLocalDeviceAddress(addresses)) {
                    val host = addresses.firstOrNull()?.hostAddress ?: "127.0.0.1"
                    if (isConnect) {
                        resolvedConnectNames.add(info.serviceName)
                        onConnectServiceFound(host, port)
                    } else {
                        resolvedPairingNames.add(info.serviceName)
                        onPairingServiceFound(host, port)
                    }
                }
            }

            override fun onServiceLost() {
                val name = serviceInfo.serviceName
                if (isConnect && resolvedConnectNames.remove(name) && resolvedConnectNames.isEmpty()) {
                    onConnectServiceLost()
                } else if (!isConnect && resolvedPairingNames.remove(name) && resolvedPairingNames.isEmpty()) {
                    onPairingServiceLost()
                }
            }

            override fun onServiceInfoCallbackUnregistered() {
                activeInfoCallbacks.remove(key)
            }
        }
        activeInfoCallbacks[key] = cb
        runCatching {
            nsd.registerServiceInfoCallback(serviceInfo, callbackExecutor, cb)
        }.onFailure {
            activeInfoCallbacks.remove(key)
        }
    }

    private fun enqueueLegacyResolve(serviceInfo: NsdServiceInfo, isConnect: Boolean) {
        synchronized(resolveQueue) {
            resolveQueue.addLast(serviceInfo to isConnect)
        }
        drainLegacyQueue()
    }

    private fun drainLegacyQueue() {
        if (!running) return
        if (!resolving.compareAndSet(false, true)) return
        val next = synchronized(resolveQueue) { resolveQueue.removeFirstOrNull() }
        if (next == null) {
            resolving.set(false)
            return
        }
        val (serviceInfo, isConnect) = next
        runCatching {
            @Suppress("DEPRECATION")
            nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    resolving.set(false)
                    drainLegacyQueue()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    @Suppress("DEPRECATION")
                    val hostAddr = info.host
                    val port = info.port
                    if (port > 0 && isLocalDeviceAddress(listOfNotNull(hostAddr))) {
                        val host = hostAddr?.hostAddress ?: "127.0.0.1"
                        if (isConnect) {
                            resolvedConnectNames.add(info.serviceName)
                            onConnectServiceFound(host, port)
                        } else {
                            resolvedPairingNames.add(info.serviceName)
                            onPairingServiceFound(host, port)
                        }
                    }
                    resolving.set(false)
                    drainLegacyQueue()
                }
            })
        }.onFailure {
            resolving.set(false)
            drainLegacyQueue()
        }
    }

    /**
     * Prüft, ob mindestens eine aufgelöste mDNS-Adresse zu diesem Gerät gehört
     * (Loopback oder aktive lokale Netzwerk-Schnittstelle).
     */
    private fun isLocalDeviceAddress(addresses: List<InetAddress>): Boolean {
        if (addresses.isEmpty()) return true
        val localIps = collectLocalIps()
        if (localIps.isEmpty()) return true
        return addresses.any { addr ->
            addr.isLoopbackAddress ||
                (addr.hostAddress?.substringBefore('%') in localIps)
        }
    }

    private fun collectLocalIps(): Set<String> = runCatching {
        val set = mutableSetOf<String>()
        val ifaces = NetworkInterface.getNetworkInterfaces() ?: return emptySet()
        for (ni in ifaces) {
            if (!ni.isUp) continue
            for (addr in ni.inetAddresses) {
                addr.hostAddress?.substringBefore('%')?.let { set.add(it) }
            }
        }
        set
    }.getOrDefault(emptySet())

    companion object {
        const val SERVICE_CONNECT = "_adb-tls-connect._tcp."
        const val SERVICE_PAIRING = "_adb-tls-pairing._tcp."
    }
}
