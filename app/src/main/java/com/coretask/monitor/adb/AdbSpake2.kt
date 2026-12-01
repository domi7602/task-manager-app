package com.coretask.monitor.adb

import android.net.ssl.SSLSockets
import android.os.Build
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/**
 * Komplette Eigenimplementierung des Android Wireless-Debugging-Pairings:
 *   TLS 1.3 + exportKeyingMaterial("adb-label\0", 64)
 *   -> BoringSSL-kompatibles SPAKE2 auf Ed25519
 *   -> HKDF-SHA256 -> AES-128-GCM PeerInfo-Austausch.
 *
 * Läuft ohne Shizuku, ohne NDK/BoringSSL-Binary und ohne Drittanbieter-Krypto!
 */
object AdbWirelessPairing {

    private const val HEADER_VERSION: Byte = 1
    private const val TYPE_SPAKE2_MSG: Byte = 0
    private const val TYPE_PEER_INFO: Byte = 1
    private const val PEER_INFO_SIZE = 8192
    private const val PEER_TYPE_RSA_PUB_KEY: Byte = 0

    private val CLIENT_NAME = "adb pair client".toByteArray(Charsets.UTF_8)
    private val SERVER_NAME = "adb pair server".toByteArray(Charsets.UTF_8)
    private val HKDF_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)

    /**
     * Koppelt CoreTask direkt über das Android-Wireless-Debugging-Protokoll (ohne PC).
     * Gibt den Gerätenamen/GUID zurück, den der Android-Pairing-Server gesendet hat.
     */
    fun pair(host: String, port: Int, pairingCode: String, keyManager: AdbKeyManager): String {
        val codeClean = pairingCode.trim()
        if (codeClean.length != 6 || !codeClean.all { it.isDigit() }) {
            throw IllegalArgumentException("Der Kopplungscode muss genau 6 Ziffern haben.")
        }

        val rawSocket = Socket()
        try {
            rawSocket.tcpNoDelay = true
            rawSocket.connect(InetSocketAddress(host, port), 6000)

            val sslCtx = keyManager.createSslContext()
            val sslSocket = sslCtx.socketFactory.createSocket(rawSocket, host, port, true) as SSLSocket
            sslSocket.enabledProtocols = arrayOf("TLSv1.3")
            sslSocket.soTimeout = 10000

            return sslSocket.use { sock ->
                sock.startHandshake()

                val exportedKey = exportTlsKeyingMaterial(sock)
                val password = codeClean.toByteArray(Charsets.UTF_8) + exportedKey

                val input = BufferedInputStream(sock.getInputStream())
                val output = sock.getOutputStream()

                // 1) SPAKE2 (Alice = Client)
                val spake = BoringSpake2Alice(CLIENT_NAME, SERVER_NAME)
                val clientMsg = spake.generateMessage(password)
                writePairingPacket(output, TYPE_SPAKE2_MSG, clientMsg)

                val (srvType, srvSpakeMsg) = readPairingPacket(input)
                if (srvType != TYPE_SPAKE2_MSG) {
                    throw IOException("Unerwarteter Pairing-Pakettyp: $srvType (SPAKE2 erwartet)")
                }
                val sharedKeyMaterial = spake.processPeerMessage(srvSpakeMsg)

                // 2) HKDF-SHA256 -> 16-Byte AES-128-GCM-Schlüssel
                val aesKey = hkdfSha256(sharedKeyMaterial, ByteArray(0), HKDF_INFO, 16)

                // 3) PeerInfo verschlüsselt austauschen (8192 Bytes)
                val peerInfoPlain = ByteArray(PEER_INFO_SIZE)
                peerInfoPlain[0] = PEER_TYPE_RSA_PUB_KEY
                val pubKeyBytes = keyManager.getAdbPublicKeyPayload()
                System.arraycopy(pubKeyBytes, 0, peerInfoPlain, 1, minOf(pubKeyBytes.size, PEER_INFO_SIZE - 1))

                val encryptedPeerInfo = aesGcmEncrypt(aesKey, seq = 0L, plain = peerInfoPlain)
                writePairingPacket(output, TYPE_PEER_INFO, encryptedPeerInfo)

                val (respType, respCipher) = readPairingPacket(input)
                if (respType != TYPE_PEER_INFO) {
                    throw IOException("Kopplung abgelehnt (Typ $respType) — falscher Code?")
                }
                val serverPeerInfo = try {
                    aesGcmDecrypt(aesKey, seq = 0L, cipherText = respCipher)
                } catch (e: Exception) {
                    throw IOException("Entschlüsselung fehlgeschlagen — Kopplungscode prüfen!", e)
                }

                // Server sendet Typ 1 (ADB_DEVICE_GUID) + nullterminierten String
                val guidEnd = serverPeerInfo.indexOf(0.toByte(), startIndex = 1).let { if (it < 0) 64 else it }
                String(serverPeerInfo, 1, (guidEnd - 1).coerceAtLeast(0), Charsets.UTF_8)
            }
        } catch (t: Throwable) {
            runCatching { rawSocket.close() }
            throw t
        }
    }

    private fun ByteArray.indexOf(value: Byte, startIndex: Int): Int {
        for (i in startIndex until size) {
            if (this[i] == value) return i
        }
        return -1
    }

    private fun exportTlsKeyingMaterial(sock: SSLSocket): ByteArray {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return SSLSockets.exportKeyingMaterial(sock, "adb-label\u0000", null, 64)
                ?: throw IOException("TLS exportKeyingMaterial lieferte null")
        }
        // Fallback für Android 11–12 via Conscrypt-Reflection
        val cls = Class.forName("com.android.org.conscrypt.Conscrypt")
        val method = cls.getMethod(
            "exportKeyingMaterial",
            SSLSocket::class.java,
            String::class.java,
            ByteArray::class.java,
            Int::class.javaPrimitiveType
        )
        return (method.invoke(null, sock, "adb-label\u0000", null, 64) as? ByteArray)
            ?: throw IOException("Conscrypt exportKeyingMaterial fehlgeschlagen")
    }

    private fun writePairingPacket(out: OutputStream, type: Byte, payload: ByteArray) {
        val hdr = ByteBuffer.allocate(6).order(ByteOrder.BIG_ENDIAN)
        hdr.put(HEADER_VERSION)
        hdr.put(type)
        hdr.putInt(payload.size)
        out.write(hdr.array())
        out.write(payload)
        out.flush()
    }

    private fun readPairingPacket(input: InputStream): Pair<Byte, ByteArray> {
        val hdrBytes = readFully(input, 6)
        val hdr = ByteBuffer.wrap(hdrBytes).order(ByteOrder.BIG_ENDIAN)
        val version = hdr.get()
        val type = hdr.get()
        val len = hdr.int
        if (version != HEADER_VERSION) {
            throw IOException("Nicht unterstützte Pairing-Header-Version: $version")
        }
        if (len < 0 || len > 16384) {
            throw IOException("Ungültige Pairing-Payload-Länge: $len")
        }
        return type to readFully(input, len)
    }

    private fun readFully(input: InputStream, count: Int): ByteArray {
        val buf = ByteArray(count)
        var off = 0
        while (off < count) {
            val n = input.read(buf, off, count - off)
            if (n < 0) throw EOFException("Pairing-Verbindung vom Gerät geschlossen")
            off += n
        }
        return buf
    }

    private fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArrayOutputStream(length)
        var t = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            t = hmacSha256(prk, t + info + byteArrayOf(counter.toByte()))
            out.write(t)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun gcmNonce(seq: Long): ByteArray {
        val buf = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        buf.putLong(seq)
        buf.putInt(0)
        return buf.array()
    }

    private fun aesGcmEncrypt(key: ByteArray, seq: Long, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, gcmNonce(seq)))
        return cipher.doFinal(plain)
    }

    private fun aesGcmDecrypt(key: ByteArray, seq: Long, cipherText: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, gcmNonce(seq)))
        return cipher.doFinal(cipherText)
    }
}

/**
 * Exakte BoringSSL-kompatible SPAKE2-Implementierung (Alice-Rolle) auf Edwards25519
 * in reinem Kotlin (BigInteger-Kurvenarithmetik).
 */
internal class BoringSpake2Alice(
    private val myName: ByteArray,
    private val theirName: ByteArray
) {
    private var privateKey: BigInteger = BigInteger.ZERO
    private var passwordScalar: BigInteger = BigInteger.ZERO
    private var passwordHash: ByteArray = ByteArray(0)
    private var myMsg: ByteArray = ByteArray(0)

    fun generateMessage(password: ByteArray): ByteArray {
        // 1) Zufälliger privater Skalar x = 8 * (rand64 mod L)
        val rand64 = ByteArray(64).also { SecureRandom().nextBytes(it) }
        val xReduced = leBytesToBigInt(rand64).mod(Ed25519.L)
        privateKey = xReduced.shiftLeft(3) // Cofaktor-Clearing (* 8)

        // 2) password_hash = SHA-512(password), password_scalar reduziert mod L + Cofaktor-Fix
        passwordHash = sha512(password)
        var w = leBytesToBigInt(passwordHash).mod(Ed25519.L)
        // Exakter BoringSSL-Cofaktor-Fix: addiere L, 2L, 4L so dass (w & 7) == 0
        var order = Ed25519.L
        if (w.testBit(0)) w = w.add(order)
        order = order.shiftLeft(1)
        if (w.testBit(1)) w = w.add(order)
        order = order.shiftLeft(1)
        if (w.testBit(2)) w = w.add(order)
        passwordScalar = w

        // 3) P* = x*B + w*M
        val p = Ed25519.scalarMult(Ed25519.B, privateKey)
        val mask = Ed25519.scalarMult(Ed25519.M, passwordScalar)
        val pStar = Ed25519.add(p, mask)
        myMsg = Ed25519.encodePoint(pStar)
        return myMsg.copyOf()
    }

    fun processPeerMessage(theirMsg: ByteArray): ByteArray {
        if (theirMsg.size != 32) throw IOException("Ungültige SPAKE2-Nachrichtenlänge: ${theirMsg.size}")
        val qStar = Ed25519.decodePoint(theirMsg)
        val peerMask = Ed25519.scalarMult(Ed25519.N, passwordScalar)
        val q = Ed25519.add(qStar, Ed25519.negate(peerMask))
        val dhShared = Ed25519.scalarMult(q, privateKey)
        val dhBytes = Ed25519.encodePoint(dhShared)

        // BoringSSL SHA-512 Transcript mit 8-Byte Little-Endian Längenpräfixen
        val md = MessageDigest.getInstance("SHA-512")
        updateLenPrefixed(md, myName)
        updateLenPrefixed(md, theirName)
        updateLenPrefixed(md, myMsg)
        updateLenPrefixed(md, theirMsg)
        updateLenPrefixed(md, dhBytes)
        updateLenPrefixed(md, passwordHash)
        return md.digest()
    }

    private fun updateLenPrefixed(md: MessageDigest, data: ByteArray) {
        val lenBuf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(data.size.toLong()).array()
        md.update(lenBuf)
        md.update(data)
    }

    private fun sha512(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-512").digest(data)

    private fun leBytesToBigInt(bytes: ByteArray): BigInteger {
        val be = bytes.reversedArray()
        return BigInteger(1, be)
    }
}

/**
 * Kompakte Twisted-Edwards-Kurve Ed25519 (p = 2^255 - 19, -x^2 + y^2 = 1 + d*x^2*y^2)
 * inkl. der exakten BoringSSL-SPAKE2-Generatorpunkte M und N.
 */
internal object Ed25519 {
    val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    val L: BigInteger = BigInteger.ONE.shiftLeft(252)
        .add(BigInteger("27742317777372353535851937790883648493"))
    private val D: BigInteger = BigInteger.valueOf(-121665)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val TWO = BigInteger.valueOf(2)
    private val SQRT_M1: BigInteger = TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)
    private val P_PLUS_3_DIV_8: BigInteger = P.add(BigInteger.valueOf(3)).shiftRight(3)

    // Erweiterte Koordinaten (X, Y, Z, T) mit x = X/Z, y = Y/Z, x*y = T/Z
    data class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    // Ed25519 Standard-Basispunkt B
    val B: Point = fromAffine(
        BigInteger("15112221349535400772501151409588531511454012693041857206046113283949847762202"),
        BigInteger("46316835694926478169428394003475163141307993866256225615783033603165251855960")
    )

    // Exakte BoringSSL SPAKE25519-Generatorpunkte (aus boringssl/crypto/curve25519/spake25519.cc)
    val M: Point = fromAffine(
        BigInteger("31406539342727633121250288103050113562375374900226415211311216773867585644232"),
        BigInteger("21177308356423958466833845032658859666296341766942662650232962324899758529114")
    )
    val N: Point = fromAffine(
        BigInteger("49918732221787544735331783592030787422991506689877079631459872391322455579424"),
        BigInteger("54629554431565467720832445949441049581317094546788069926228343916274969994000")
    )

    private fun fromAffine(x: BigInteger, y: BigInteger): Point =
        Point(x.mod(P), y.mod(P), BigInteger.ONE, x.multiply(y).mod(P))

    fun negate(p: Point): Point = Point(P.subtract(p.x).mod(P), p.y, p.z, P.subtract(p.t).mod(P))

    fun add(p1: Point, p2: Point): Point {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = TWO.multiply(p1.t).multiply(p2.t).multiply(D).mod(P)
        val d = TWO.multiply(p1.z).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return Point(
            e.multiply(f).mod(P),
            g.multiply(h).mod(P),
            f.multiply(g).mod(P),
            e.multiply(h).mod(P)
        )
    }

    fun scalarMult(base: Point, scalar: BigInteger): Point {
        var r = IDENTITY
        var q = base
        for (i in 0 until scalar.bitLength()) {
            if (scalar.testBit(i)) {
                r = add(r, q)
            }
            q = add(q, q)
        }
        return r
    }

    fun encodePoint(p: Point): ByteArray {
        val zInv = p.z.modInverse(P)
        val x = p.x.multiply(zInv).mod(P)
        val y = p.y.multiply(zInv).mod(P)
        val out = ByteArray(32)
        val yBe = y.toByteArray()
        // Little-Endian nach out[0..31] kopieren
        var idx = 0
        for (i in yBe.size - 1 downTo 0) {
            if (idx < 32) out[idx++] = yBe[i]
        }
        if (x.testBit(0)) {
            out[31] = (out[31].toInt() or 0x80).toByte()
        }
        return out
    }

    fun decodePoint(encoded: ByteArray): Point {
        if (encoded.size != 32) throw IOException("Ungültige Ed25519-Punktlänge")
        val copy = encoded.copyOf()
        val xSign = (copy[31].toInt() ushr 7) and 1
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = BigInteger(1, copy.reversedArray())
        if (y >= P) throw IOException("Ed25519-Punkt ungültig (y >= p)")

        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val x2 = u.multiply(v.modInverse(P)).mod(P)

        var x = x2.modPow(P_PLUS_3_DIV_8, P)
        if (x.multiply(x).mod(P) != x2) {
            x = x.multiply(SQRT_M1).mod(P)
            if (x.multiply(x).mod(P) != x2) {
                throw IOException("Punkt liegt nicht auf Ed25519")
            }
        }
        if (x == BigInteger.ZERO && xSign == 1) {
            throw IOException("Ungültiges Vorzeichen für x = 0")
        }
        if ((if (x.testBit(0)) 1 else 0) != xSign) {
            x = P.subtract(x).mod(P)
        }
        return fromAffine(x, y)
    }
}
