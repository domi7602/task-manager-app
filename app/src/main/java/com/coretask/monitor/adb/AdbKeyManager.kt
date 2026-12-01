package com.coretask.monitor.adb

import android.content.Context
import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Cipher
import javax.net.ssl.KeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Verwaltet den eigenen RSA-2048-Schlüssel und ein selbstsigniertes X.509-Zertifikat
 * komplett ohne externe Krypto-Bibliotheken (reines Android/Java-SDK).
 */
class AdbKeyManager(context: Context) {

    private val privFile = File(context.filesDir, "adbkey.pkcs8")
    private val pubFile = File(context.filesDir, "adbkey.pub.der")
    private val certFile = File(context.filesDir, "adbkey.cert.der")

    private val initLock = Any()
    @Volatile
    private var _keyPair: KeyPair? = null
    @Volatile
    private var _certificate: X509Certificate? = null

    val keyPair: KeyPair
        get() {
            ensureInitialized()
            return _keyPair!!
        }

    val certificate: X509Certificate
        get() {
            ensureInitialized()
            return _certificate!!
        }

    /**
     * Lädt oder generiert das RSA-2048-Schlüsselpaar & X.509-Zertifikat thread-safe.
     * Sollte auf Dispatchers.IO / Default aufgerufen werden, um den Main-Thread beim Erststart nicht zu blockieren.
     */
    fun ensureInitialized() {
        if (_keyPair != null && _certificate != null) return
        synchronized(initLock) {
            if (_keyPair != null && _certificate != null) return
            if (privFile.exists() && pubFile.exists() && certFile.exists()) {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                val cf = CertificateFactory.getInstance("X.509")
                val cert = cf.generateCertificate(ByteArrayInputStream(certFile.readBytes())) as X509Certificate
                _keyPair = KeyPair(pub, priv)
                _certificate = cert
            } else {
                val gen = KeyPairGenerator.getInstance("RSA")
                gen.initialize(2048, SecureRandom())
                val kp = gen.generateKeyPair()
                val certDer = buildSelfSignedX509Der(kp)
                val cf = CertificateFactory.getInstance("X.509")
                val cert = cf.generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
                privFile.writeBytes(kp.private.encoded)
                pubFile.writeBytes(kp.public.encoded)
                certFile.writeBytes(certDer)
                _keyPair = kp
                _certificate = cert
            }
        }
    }

    /**
     * Signiert das 20-Byte-ADB-AUTH-Token (PKCS#1 v1.5 mit SHA-1 DigestInfo-Präfix).
     */
    fun signToken(token: ByteArray): ByteArray {
        val digestInfo = SHA1_DIGEST_INFO_PREFIX + token
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.private as RSAPrivateKey)
        return cipher.doFinal(digestInfo)
    }

    /**
     * Kodiert den öffentlichen Schlüssel im 524-Byte-ADB-RSAPublicKey-Format + Base64.
     * Wird sowohl für klassisches ADB-AUTH als auch für Wireless-Pairing (PeerInfo) genutzt.
     */
    fun getAdbPublicKeyPayload(userHost: String = "coretask@android"): ByteArray {
        val pub = keyPair.public as RSAPublicKey
        val adbStruct = encodeAdbRsaPublicKey(pub)
        val b64 = Base64.encodeToString(adbStruct, Base64.NO_WRAP)
        return "$b64 $userHost\u0000".toByteArray(Charsets.UTF_8)
    }

    /**
     * Erstellt einen TLS-1.3-fähigen SSLContext mit unserem Client-Zertifikat.
     * Der Server wird über SPAKE2 bzw. bereits gekoppeltes Gerät authentifiziert.
     */
    fun createSslContext(): SSLContext {
        val ctx = SSLContext.getInstance("TLSv1.3")
        val km = arrayOf<KeyManager>(object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) =
                arrayOf("adbkey")

            override fun chooseClientAlias(
                keyType: Array<out String>?,
                issuers: Array<out java.security.Principal>?,
                socket: java.net.Socket?
            ) = "adbkey"

            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = null
            override fun chooseServerAlias(
                keyType: String?,
                issuers: Array<out java.security.Principal>?,
                socket: java.net.Socket?
            ) = null

            override fun getCertificateChain(alias: String?) = arrayOf(certificate)
            override fun getPrivateKey(alias: String?) = keyPair.private
        })
        val tm = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        ctx.init(km, tm, SecureRandom())
        return ctx
    }

    /**
     * ADB RSAPublicKey-Binärformat (524 Bytes, Little-Endian):
     *   uint32 len = 64 (2048 Bit / 32)
     *   uint32 n0inv = -(n^-1 mod 2^32) mod 2^32
     *   uint32 n[64]
     *   uint32 rr[64] = (2^2048)^2 mod n
     *   uint32 exponent
     */
    private fun encodeAdbRsaPublicKey(pub: RSAPublicKey): ByteArray {
        val n = pub.modulus
        val e = pub.publicExponent
        val r32 = BigInteger.ONE.shiftLeft(32)
        val n0inv = r32.subtract(n.mod(r32).modInverse(r32)).mod(r32)
        val r = BigInteger.ONE.shiftLeft(2048)
        val rr = r.multiply(r).mod(n)

        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(64)
        buf.putInt(n0inv.toInt())

        var remN = n
        for (i in 0 until 64) {
            buf.putInt(remN.and(MASK_32).toInt())
            remN = remN.shiftRight(32)
        }
        var remRr = rr
        for (i in 0 until 64) {
            buf.putInt(remRr.and(MASK_32).toInt())
            remRr = remRr.shiftRight(32)
        }
        buf.putInt(e.toInt())
        return buf.array()
    }

    /**
     * Minimaler, RFC-5280-konformer X.509-v3-DER-Generator in reinem Kotlin (ohne BouncyCastle).
     */
    private fun buildSelfSignedX509Der(kp: KeyPair): ByteArray {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - 86_400_000L) // -1 Tag gegen Uhrzeit-Drift
        val notAfter = Date(now + 10L * 365L * 86_400_000L) // +10 Jahre

        // AlgorithmIdentifier: sha256WithRSAEncryption (1.2.840.113549.1.1.11) + NULL
        val sigAlgId = derSeq(derOid(byteArrayOf(0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B)) + derNull())

        // Name: CN=CoreTask
        val cnOid = derOid(byteArrayOf(0x55, 0x04, 0x03))
        val cnAttr = derSeq(cnOid + derUtf8String("CoreTask"))
        val name = derSeq(derSet(cnAttr))

        val version = derContext(0, derInteger(BigInteger.valueOf(2))) // v3
        val serial = derInteger(BigInteger(64, SecureRandom()).abs().max(BigInteger.ONE))
        val validity = derSeq(derUtcTime(notBefore) + derUtcTime(notAfter))
        val spki = kp.public.encoded // bereits fertige SubjectPublicKeyInfo-DER-Sequenz

        val tbsCertificate = derSeq(version + serial + sigAlgId + name + validity + name + spki)

        val sig = Signature.getInstance("SHA256withRSA")
        sig.initSign(kp.private)
        sig.update(tbsCertificate)
        val sigBytes = sig.sign()

        return derSeq(tbsCertificate + sigAlgId + derBitString(sigBytes))
    }

    private fun derLength(len: Int): ByteArray = when {
        len < 0x80 -> byteArrayOf(len.toByte())
        len < 0x100 -> byteArrayOf(0x81.toByte(), len.toByte())
        len < 0x10000 -> byteArrayOf(0x82.toByte(), (len shr 8).toByte(), len.toByte())
        else -> byteArrayOf(0x83.toByte(), (len shr 16).toByte(), (len shr 8).toByte(), len.toByte())
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(content.size + 5)
        out.write(tag)
        out.write(derLength(content.size))
        out.write(content)
        return out.toByteArray()
    }

    private fun derSeq(content: ByteArray) = derTlv(0x30, content)
    private fun derSet(content: ByteArray) = derTlv(0x31, content)
    private fun derContext(tagNum: Int, content: ByteArray) = derTlv(0xA0 or tagNum, content)
    private fun derOid(encodedOid: ByteArray) = derTlv(0x06, encodedOid)
    private fun derNull() = byteArrayOf(0x05, 0x00)
    private fun derUtf8String(s: String) = derTlv(0x0C, s.toByteArray(Charsets.UTF_8))
    private fun derInteger(v: BigInteger) = derTlv(0x02, v.toByteArray())
    private fun derBitString(bytes: ByteArray) = derTlv(0x03, byteArrayOf(0x00) + bytes)

    private fun derUtcTime(date: Date): ByteArray {
        val fmt = SimpleDateFormat("yyMMddHHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return derTlv(0x17, fmt.format(date).toByteArray(Charsets.US_ASCII))
    }

    companion object {
        private val MASK_32 = BigInteger.valueOf(0xFFFFFFFFL)
        private val SHA1_DIGEST_INFO_PREFIX = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2B, 0x0E,
            0x03, 0x02, 0x1A, 0x05, 0x00, 0x04, 0x14
        )
    }
}
