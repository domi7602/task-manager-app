package com.coretask.monitor.adb

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

sealed class AdbState {
    data object Disconnected : AdbState()
    data class Connecting(val detail: String) : AdbState()
    data class WaitingAuth(val detail: String) : AdbState()
    data class Connected(val mode: String, val endpoint: String, val banner: String) : AdbState()
    data class Error(val message: String) : AdbState()
}

/**
 * Zentraler Verbindungs-Manager für den eingebauten ADB-Client:
 * unterstützt Wireless Debugging (TLS 1.3 + SPAKE2-Pairing), lokales TCP-ADB (127.0.0.1:5555),
 * thread-sicheren Verbindungsaufbau und stillen Auto-Reconnect.
 */
class AdbManager(private val appContext: Context) {

    private val prefs = appContext.getSharedPreferences("coretask_adb", Context.MODE_PRIVATE)
    val keyManager = AdbKeyManager(appContext)

    private val connectMutex = Mutex()
    private val stateLock = Any()
    private val connectionGen = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile
    private var connection: AdbConnection? = null
    @Volatile
    private var activeEndpoint: ActiveEndpoint? = null
    @Volatile
    var isAppForeground: Boolean = false

    private data class ActiveEndpoint(val useTls: Boolean, val host: String, val port: Int)

    private val _state = MutableStateFlow<AdbState>(AdbState.Disconnected)
    val state: StateFlow<AdbState> = _state

    private val _discoveredConnectPort = MutableStateFlow<Int?>(null)
    val discoveredConnectPort: StateFlow<Int?> = _discoveredConnectPort

    private val _discoveredPairingPort = MutableStateFlow<Int?>(null)
    val discoveredPairingPort: StateFlow<Int?> = _discoveredPairingPort

    private val mdns = AdbMdnsDiscovery(
        context = appContext,
        onConnectServiceFound = { _, port ->
            _discoveredConnectPort.value = port
            prefs.edit().putInt(KEY_LAST_TLS_PORT, port).apply()
        },
        onPairingServiceFound = { _, port ->
            _discoveredPairingPort.value = port
            if (AdbPairingNotification.isPairingActive) {
                AdbPairingNotification.showPairingPrompt(appContext, port)
            }
        },
        onConnectServiceLost = {
            _discoveredConnectPort.value = null
        },
        onPairingServiceLost = {
            _discoveredPairingPort.value = null
        }
    )

    val isConnected: Boolean
        get() = connection?.isConnected == true

    var lastTcpPort: Int
        get() = prefs.getInt(KEY_LAST_TCP_PORT, 5555)
        set(value) = prefs.edit().putInt(KEY_LAST_TCP_PORT, value).apply()

    var lastTlsPort: Int
        get() = prefs.getInt(KEY_LAST_TLS_PORT, 0)
        set(value) = prefs.edit().putInt(KEY_LAST_TLS_PORT, value).apply()

    private var lastModeTls: Boolean
        get() = prefs.getBoolean(KEY_LAST_MODE_TLS, true)
        set(value) = prefs.edit().putBoolean(KEY_LAST_MODE_TLS, value).apply()

    fun startMdns() = mdns.start()
    fun stopMdns() = mdns.stop()

    /**
     * Versucht automatisch eine schnelle lokale Verbindung:
     * 1) Erkannter Wireless-Debugging-Port (TLS 1.3)
     * 2) Zuletzt bekannter TLS-Port
     * 3) Klassisches lokales TCP-ADB (127.0.0.1:5555)
     */
    suspend fun tryAutoConnect(): Boolean = withContext(Dispatchers.IO) {
        connectMutex.withLock {
            if (isConnected) return@withContext true
            keyManager.ensureInitialized()

            val tlsPort = _discoveredConnectPort.value ?: lastTlsPort.takeIf { it > 0 }
            if (lastModeTls && tlsPort != null) {
                if (connectTlsLocked("127.0.0.1", tlsPort, silentError = true)) {
                    return@withContext true
                }
            }
            if (connectTcpLocked("127.0.0.1", lastTcpPort, silentError = true)) {
                return@withContext true
            }
            if (!lastModeTls && tlsPort != null) {
                if (connectTlsLocked("127.0.0.1", tlsPort, silentError = true)) {
                    return@withContext true
                }
            }
            false
        }
    }

    suspend fun connectTcp(host: String = "127.0.0.1", port: Int = 5555): Boolean =
        withContext(Dispatchers.IO) {
            if (port !in 1..65535) {
                _state.value = AdbState.Error("Ungültiger TCP-Port: $port")
                return@withContext false
            }
            connectMutex.withLock {
                keyManager.ensureInitialized()
                lastTcpPort = port
                connectTcpLocked(host, port, silentError = false)
            }
        }

    suspend fun connectTls(host: String = "127.0.0.1", port: Int): Boolean =
        withContext(Dispatchers.IO) {
            if (port !in 1..65535) {
                _state.value = AdbState.Error("Ungültiger TLS-Port: $port")
                return@withContext false
            }
            connectMutex.withLock {
                keyManager.ensureInitialized()
                lastTlsPort = port
                connectTlsLocked(host, port, silentError = false)
            }
        }

    suspend fun pairWireless(host: String = "127.0.0.1", port: Int, code: String): Result<String> =
        withContext(Dispatchers.IO) {
            connectMutex.withLock {
                keyManager.ensureInitialized()
                _state.value = AdbState.Connecting("Kopple mit $host:$port (SPAKE2 / TLS 1.3)…")
                runCatching {
                    val guid = AdbWirelessPairing.pair(host, port, code, keyManager)
                    _state.value = AdbState.Disconnected
                    guid
                }.onFailure { err ->
                    _state.value = AdbState.Error("Kopplung fehlgeschlagen: ${err.message}")
                }
            }
        }

    suspend fun exec(command: String, timeoutMs: Int = 8000): String? = withContext(Dispatchers.IO) {
        val conn = connection ?: return@withContext null
        try {
            conn.execShell(command, timeoutMs)
        } catch (_: Exception) {
            // Einmaliger stiller Auto-Reconnect auf den letzten aktiven Endpoint
            val reconnected = attemptSilentReconnect(failedConn = conn)
            if (reconnected) {
                val retryConn = connection
                if (retryConn != null) {
                    try {
                        return@withContext retryConn.execShell(command, timeoutMs)
                    } catch (_: Exception) {
                        disconnectIfCurrent(retryConn)
                        return@withContext null
                    }
                }
            }
            disconnectIfCurrent(conn)
            null
        }
    }

    fun disconnect() {
        connectionGen.incrementAndGet()
        val old = synchronized(stateLock) {
            val prev = connection
            connection = null
            activeEndpoint = null
            prev
        }
        old?.close()
        if (_state.value is AdbState.Connected || _state.value is AdbState.Connecting || _state.value is AdbState.WaitingAuth) {
            _state.value = AdbState.Disconnected
        }
    }

    private fun disconnectIfCurrent(expected: AdbConnection) {
        val closed = synchronized(stateLock) {
            if (connection !== expected) return
            connectionGen.incrementAndGet()
            connection = null
            activeEndpoint = null
            expected
        }
        closed.close()
        if (_state.value is AdbState.Connected || _state.value is AdbState.Connecting || _state.value is AdbState.WaitingAuth) {
            _state.value = AdbState.Disconnected
        }
    }

    private suspend fun attemptSilentReconnect(failedConn: AdbConnection): Boolean = connectMutex.withLock {
        if (connection !== failedConn) {
            return@withLock isConnected
        }
        val ep = activeEndpoint ?: return@withLock false
        keyManager.ensureInitialized()
        val tlsPort = _discoveredConnectPort.value ?: ep.port
        return@withLock if (ep.useTls) {
            connectTlsLocked(ep.host, tlsPort, silentError = true)
        } else {
            connectTcpLocked(ep.host, ep.port, silentError = true)
        }
    }

    private fun closeCurrentLocked() {
        val old = synchronized(stateLock) {
            val prev = connection
            connection = null
            prev
        }
        old?.close()
    }

    private fun connectTcpLocked(host: String, port: Int, silentError: Boolean): Boolean {
        val myGen = connectionGen.incrementAndGet()
        closeCurrentLocked()
        if (!silentError) _state.value = AdbState.Connecting("Verbinde TCP $host:$port…")
        return try {
            val conn = AdbConnection.connectTcp(host, port, keyManager) {
                if (connectionGen.get() == myGen) {
                    _state.value = AdbState.WaitingAuth("Bitte „Debugging zulassen“ am Bildschirm bestätigen…")
                }
            }
            val accepted = synchronized(stateLock) {
                if (connectionGen.get() != myGen) {
                    false
                } else {
                    connection = conn
                    activeEndpoint = ActiveEndpoint(useTls = false, host = host, port = port)
                    true
                }
            }
            if (!accepted) {
                conn.close()
                return false
            }
            lastModeTls = false
            _state.value = AdbState.Connected("ADB TCP", "$host:$port", conn.banner)
            true
        } catch (e: Exception) {
            if (!silentError && connectionGen.get() == myGen) {
                _state.value = AdbState.Error("TCP $host:$port: ${e.message ?: e.javaClass.simpleName}")
            }
            false
        }
    }

    private fun connectTlsLocked(host: String, port: Int, silentError: Boolean): Boolean {
        val myGen = connectionGen.incrementAndGet()
        closeCurrentLocked()
        if (!silentError) _state.value = AdbState.Connecting("Verbinde Wireless TLS $host:$port…")
        return try {
            val conn = AdbConnection.connectTls(host, port, keyManager) {
                if (connectionGen.get() == myGen) {
                    _state.value = AdbState.WaitingAuth("Autorisierung wird geprüft…")
                }
            }
            val accepted = synchronized(stateLock) {
                if (connectionGen.get() != myGen) {
                    false
                } else {
                    connection = conn
                    activeEndpoint = ActiveEndpoint(useTls = true, host = host, port = port)
                    true
                }
            }
            if (!accepted) {
                conn.close()
                return false
            }
            lastModeTls = true
            _state.value = AdbState.Connected("Wireless ADB (TLS)", "$host:$port", conn.banner)
            true
        } catch (e: Exception) {
            if (!silentError && connectionGen.get() == myGen) {
                _state.value = AdbState.Error("TLS $host:$port: ${e.message ?: e.javaClass.simpleName}")
            }
            false
        }
    }

    companion object {
        private const val KEY_LAST_TCP_PORT = "last_tcp_port"
        private const val KEY_LAST_TLS_PORT = "last_tls_port"
        private const val KEY_LAST_MODE_TLS = "last_mode_tls"
    }
}
