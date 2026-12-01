package com.coretask.monitor.adb

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocket

/**
 * Eigenständige Implementierung des 24-Byte-ADB-Wire-Protokolls
 * (CNXN, AUTH, OPEN, WRTE, OKAY, CLSE) — funktioniert sowohl über reines TCP
 * (127.0.0.1:5555) als auch über TLS 1.3 (_adb-tls-connect._tcp).
 */
class AdbConnection(
    private val socket: Socket,
    private val keyManager: AdbKeyManager,
    val banner: String
) {
    private val input = BufferedInputStream(socket.getInputStream())
    private val output: OutputStream = socket.getOutputStream()
    private val streamIdGen = AtomicInteger(1)
    private val lock = Any()

    val isConnected: Boolean
        get() = !socket.isClosed && socket.isConnected

    /**
     * Führt einen Shell-Befehl synchron auf der bestehenden ADB-Verbindung aus.
     */
    fun execShell(command: String, timeoutMs: Int = 8000): String = synchronized(lock) {
        if (!isConnected) throw IOException("ADB-Verbindung ist geschlossen")
        socket.soTimeout = timeoutMs

        val localId = streamIdGen.getAndIncrement()
        val dest = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
        writePacket(output, CMD_OPEN, localId, 0, dest)

        var remoteId = 0
        val result = ByteArrayOutputStream(4096)

        while (true) {
            val pkt = readPacket(input)
            when (pkt.command) {
                CMD_OKAY -> {
                    if (pkt.arg1 == localId) {
                        remoteId = pkt.arg0
                    }
                }
                CMD_WRTE -> {
                    if (pkt.arg1 == localId) {
                        if (remoteId == 0) remoteId = pkt.arg0
                        if (pkt.payload.isNotEmpty()) {
                            result.write(pkt.payload)
                        }
                        writePacket(output, CMD_OKAY, localId, remoteId, ByteArray(0))
                    }
                }
                CMD_CLSE -> {
                    if (pkt.arg1 == localId) {
                        if (remoteId != 0) {
                            runCatching { writePacket(output, CMD_CLSE, localId, remoteId, ByteArray(0)) }
                        }
                        break
                    }
                }
                else -> {
                    // Unbekannte/asynchrone Pakete anderer Streams ignorieren
                }
            }
        }
        result.toString("UTF-8")
    }

    fun close() {
        runCatching { socket.close() }
    }

    data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray
    )

    companion object {
        const val CMD_CNXN = 0x4E584E43 // "CNXN"
        const val CMD_AUTH = 0x48545541 // "AUTH"
        const val CMD_OPEN = 0x4E45504F // "OPEN"
        const val CMD_OKAY = 0x59414B4F // "OKAY"
        const val CMD_CLSE = 0x45534C43 // "CLSE"
        const val CMD_WRTE = 0x45545257 // "WRTE"
        const val CMD_STLS = 0x534C5453 // "STLS"

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSAPUBLICKEY = 3

        private const val ADB_VERSION = 0x01000001
        private const val ADB_MAXDATA = 1024 * 1024

        /**
         * Verbindet über klassisches TCP-ADB (z. B. 127.0.0.1:5555) inkl. RSA-AUTH-Handshake.
         */
        fun connectTcp(
            host: String,
            port: Int,
            keyManager: AdbKeyManager,
            onWaitingAuth: (() -> Unit)? = null
        ): AdbConnection {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), 4000)
            return performHandshake(sock, keyManager, useTlsUpgrade = false, onWaitingAuth = onWaitingAuth)
        }

        /**
         * Verbindet über Android Wireless Debugging (_adb-tls-connect._tcp) via TLS 1.3.
         * Hinweis: Androids adbd erwartet auf dem Connect-Port zuerst das unverschlüsselte
         * CNXN-Paket und antwortet mit STLS — danach wird derselbe Socket auf TLS 1.3 hochgestuft!
         */
        fun connectTls(
            host: String,
            port: Int,
            keyManager: AdbKeyManager,
            onWaitingAuth: (() -> Unit)? = null
        ): AdbConnection {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(host, port), 5000)
            return performHandshake(sock, keyManager, useTlsUpgrade = true, onWaitingAuth = onWaitingAuth)
        }

        private fun performHandshake(
            plainSocket: Socket,
            keyManager: AdbKeyManager,
            useTlsUpgrade: Boolean,
            onWaitingAuth: (() -> Unit)?
        ): AdbConnection {
            var activeSocket: Socket = plainSocket
            try {
                activeSocket.soTimeout = 12000
                var input = BufferedInputStream(activeSocket.getInputStream())
                var output = activeSocket.getOutputStream()

                val connectPayload = "host::features=shell_v2,cmd,stat_v2\u0000".toByteArray(Charsets.UTF_8)
                writePacket(output, CMD_CNXN, ADB_VERSION, ADB_MAXDATA, connectPayload)

                var sentSignature = false
                var sentPubKey = false

                while (true) {
                    val pkt = readPacket(input)
                    when (pkt.command) {
                        CMD_STLS -> {
                            // ADB-over-TLS-Upgrade: STLS bestätigen und Socket in TLSv1.3 einwickeln
                            writePacket(output, CMD_STLS, 0x01000000, 0, ByteArray(0))
                            val sslCtx = keyManager.createSslContext()
                            val sslSock = sslCtx.socketFactory.createSocket(
                                activeSocket,
                                activeSocket.inetAddress.hostAddress,
                                activeSocket.port,
                                true
                            ) as SSLSocket
                            sslSock.enabledProtocols = arrayOf("TLSv1.3")
                            sslSock.soTimeout = 10000
                            sslSock.startHandshake()
                            activeSocket = sslSock
                            input = BufferedInputStream(activeSocket.getInputStream())
                            output = activeSocket.getOutputStream()
                            // Nach dem TLS-Handshake schickt adbd direkt CNXN
                        }
                        CMD_AUTH -> {
                            if (pkt.arg0 == AUTH_TOKEN) {
                                if (!sentSignature) {
                                    sentSignature = true
                                    val sig = keyManager.signToken(pkt.payload)
                                    writePacket(output, CMD_AUTH, AUTH_SIGNATURE, 0, sig)
                                } else if (!sentPubKey) {
                                    sentPubKey = true
                                    onWaitingAuth?.invoke()
                                    // Längerer Timeout, damit der Nutzer den Android-Dialog antippen kann
                                    activeSocket.soTimeout = 45000
                                    val pubPayload = keyManager.getAdbPublicKeyPayload()
                                    writePacket(output, CMD_AUTH, AUTH_RSAPUBLICKEY, 0, pubPayload)
                                } else {
                                    throw IOException("ADB-Authentifizierung vom Gerät abgelehnt")
                                }
                            }
                        }
                        CMD_CNXN -> {
                            val banner = String(pkt.payload, Charsets.UTF_8).trimEnd('\u0000')
                            return AdbConnection(activeSocket, keyManager, banner)
                        }
                        else -> {
                            if (useTlsUpgrade) {
                                throw IOException("Unerwartetes ADB-Handshake-Paket: 0x${pkt.command.toString(16)}")
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                runCatching { activeSocket.close() }
                throw t
            }
        }

        fun writePacket(out: OutputStream, command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
            var sum = 0
            for (b in payload) sum += (b.toInt() and 0xFF)
            val hdr = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            hdr.putInt(command)
            hdr.putInt(arg0)
            hdr.putInt(arg1)
            hdr.putInt(payload.size)
            hdr.putInt(sum)
            hdr.putInt(command xor -1)
            out.write(hdr.array())
            if (payload.isNotEmpty()) {
                out.write(payload)
            }
            out.flush()
        }

        fun readPacket(input: InputStream): AdbPacket {
            val hdrBytes = readFully(input, 24)
            val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.LITTLE_ENDIAN)
            val command = hdr.int
            val arg0 = hdr.int
            val arg1 = hdr.int
            val length = hdr.int
            /* val crc = */ hdr.int
            val magic = hdr.int
            if (magic != (command xor -1)) {
                throw IOException("Ungültiger ADB-Paket-Header (magic mismatch)")
            }
            if (length < 0 || length > 16 * 1024 * 1024) {
                throw IOException("Ungültige ADB-Paketgröße: $length")
            }
            val payload = if (length > 0) readFully(input, length) else ByteArray(0)
            return AdbPacket(command, arg0, arg1, payload)
        }

        private fun readFully(input: InputStream, count: Int): ByteArray {
            val buf = ByteArray(count)
            var offset = 0
            while (offset < count) {
                val n = input.read(buf, offset, count - offset)
                if (n < 0) throw EOFException("ADB-Stream unerwartet beendet")
                offset += n
            }
            return buf
        }
    }
}
