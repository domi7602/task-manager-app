package com.coretask.monitor.adb

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
 * unterstützt Wireless Debugging (TLS 1.3 + SPAKE2-Pairing) und lokales TCP-ADB (127.0.0.1:5555).
 */
class AdbManager(context: Context) {

    private val prefs = context.getSharedPreferences("coretask_adb", Context.MODE_PRIVATE)
    val keyManager = AdbKeyManager(context)

    private var connection: AdbConnection? = null

    private val _state = MutableStateFlow<AdbState>(AdbState.Disconnected)
    val state: StateFlow<AdbState> = _state

    private val _discoveredConnectPort = MutableStateFlow<Int?>(null)
    val discoveredConnectPort: StateFlow<Int?> = _discoveredConnectPort

    private val _discoveredPairingPort = MutableStateFlow<Int?>(null)
    val discoveredPairingPort: StateFlow<Int?> = _discoveredPairingPort

    private val mdns = AdbMdnsDiscovery(
        context = context,
        onConnectServiceFound = { _, port ->
            _discoveredConnectPort.value = port
            prefs.edit().putInt(KEY_LAST_TLS_PORT, port).apply()
        },
        onPairingServiceFound = { _, port ->
            _discoveredPairingPort.value = port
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

    fun startMdns() = mdns.start()
    fun stopMdns() = mdns.stop()

    /**
     * Versucht automatisch eine schnelle lokale Verbindung:
     * 1) Erkannter Wireless-Debugging-Port (TLS 1.3)
     * 2) Zuletzt bekannter TLS-Port
     * 3) Klassisches lokales TCP-ADB (127.0.0.1:5555)
     */
    suspend fun tryAutoConnect(): Boolean = withContext(Dispatchers.IO) {
        if (isConnected) return@withContext true

        val tlsPort = _discoveredConnectPort.value ?: lastTlsPort.takeIf { it > 0 }
        if (tlsPort != null) {
            if (connectTlsInternal("127.0.0.1", tlsPort, silentError = true)) {
                return@withContext true
            }
        }
        return@withContext connectTcpInternal("127.0.0.1", lastTcpPort, silentError = true)
    }

    suspend fun connectTcp(host: String = "127.0.0.1", port: Int = 5555): Boolean =
        withContext(Dispatchers.IO) {
            lastTcpPort = port
            connectTcpInternal(host, port, silentError = false)
        }

    suspend fun connectTls(host: String = "127.0.0.1", port: Int): Boolean =
        withContext(Dispatchers.IO) {
            lastTlsPort = port
            connectTlsInternal(host, port, silentError = false)
        }

    suspend fun pairWireless(host: String = "127.0.0.1", port: Int, code: String): Result<String> =
        withContext(Dispatchers.IO) {
            _state.value = AdbState.Connecting("Kopple mit $host:$port (SPAKE2 / TLS 1.3)…")
            runCatching {
                val guid = AdbWirelessPairing.pair(host, port, code, keyManager)
                _state.value = AdbState.Disconnected
                guid
            }.onFailure { err ->
                _state.value = AdbState.Error("Kopplung fehlgeschlagen: ${err.message}")
            }
        }

    suspend fun exec(command: String, timeoutMs: Int = 8000): String? = withContext(Dispatchers.IO) {
        val conn = connection ?: return@withContext null
        try {
            conn.execShell(command, timeoutMs)
        } catch (e: Exception) {
            // Verbindung abgebrochen -> sauber zurücksetzen
            disconnect()
            null
        }
    }

    fun disconnect() {
        connection?.close()
        connection = null
        if (_state.value is AdbState.Connected || _state.value is AdbState.Connecting) {
            _state.value = AdbState.Disconnected
        }
    }

    private fun connectTcpInternal(host: String, port: Int, silentError: Boolean): Boolean {
        disconnect()
        if (!silentError) _state.value = AdbState.Connecting("Verbinde TCP $host:$port…")
        return try {
            val conn = AdbConnection.connectTcp(host, port, keyManager) {
                _state.value = AdbState.WaitingAuth("Bitte „Debugging zulassen“ am Bildschirm bestätigen…")
            }
            connection = conn
            _state.value = AdbState.Connected("ADB TCP", "$host:$port", conn.banner)
            true
        } catch (e: Exception) {
            if (!silentError) {
                _state.value = AdbState.Error("TCP $host:$port: ${e.message ?: e.javaClass.simpleName}")
            }
            false
        }
    }

    private fun connectTlsInternal(host: String, port: Int, silentError: Boolean): Boolean {
        disconnect()
        if (!silentError) _state.value = AdbState.Connecting("Verbinde Wireless TLS $host:$port…")
        return try {
            val conn = AdbConnection.connectTls(host, port, keyManager) {
                _state.value = AdbState.WaitingAuth("Autorisierung wird geprüft…")
            }
            connection = conn
            _state.value = AdbState.Connected("Wireless ADB (TLS)", "$host:$port", conn.banner)
            true
        } catch (e: Exception) {
            if (!silentError) {
                _state.value = AdbState.Error("TLS $host:$port: ${e.message ?: e.javaClass.simpleName}")
            }
            false
        }
    }

    companion object {
        private const val KEY_LAST_TCP_PORT = "last_tcp_port"
        private const val KEY_LAST_TLS_PORT = "last_tls_port"
    }
}
