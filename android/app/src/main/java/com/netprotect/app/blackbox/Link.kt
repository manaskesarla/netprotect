package com.netprotect.app.blackbox

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/*
 * Phones talk over TLS, and both ends show a certificate. A certificate is accepted only if its
 * fingerprint is listed for an active phone of the household, so a stranger on the same Wi-Fi is
 * refused during the handshake.
 *
 * Messages from the camera are one byte of kind, then its contents. Every one is answered with
 * the last sequence number stored.
 */
const val HELLO = 1
const val PIECE = 2
const val PING = 3
const val STOP = 4
const val ALARM = 5

private const val TLS = "TLSv1.2"

fun fingerprint(certificate: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(certificate).joinToString("") { "%02x".format(it) }

/** This phone's own certificate. Its private key stays inside Android Keystore. */
class Identity(private val alias: String = "netprotect-phone") {
    private val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    init {
        if (!store.containsAlias(alias)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        // TLS hashes the handshake itself on some Android versions.
                        .setDigests(
                            KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512,
                        )
                        .build(),
                )
                generateKeyPair()
            }
        }
    }

    private val certificate = store.getCertificate(alias) as X509Certificate
    val fingerprint = fingerprint(certificate.encoded)

    private val keys = object : X509ExtendedKeyManager() {
        override fun getClientAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(alias)
        override fun getServerAliases(type: String?, issuers: Array<out Principal>?) = arrayOf(alias)
        override fun chooseClientAlias(types: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = alias
        override fun chooseServerAlias(type: String?, issuers: Array<out Principal>?, socket: Socket?) =
            alias.takeIf { type?.startsWith("EC") == true }
        override fun chooseEngineServerAlias(type: String?, issuers: Array<out Principal>?, engine: SSLEngine?) =
            chooseServerAlias(type, issuers, null)
        override fun getCertificateChain(name: String?) = arrayOf(certificate)
        override fun getPrivateKey(name: String?) = store.getKey(alias, null) as PrivateKey
    }

    private fun context(allowed: (String) -> Boolean) = SSLContext.getInstance(TLS).apply {
        val check = object : X509TrustManager {
            fun verify(chain: Array<out X509Certificate>?) {
                val shown = chain?.firstOrNull()?.encoded ?: throw CertificateException("No certificate")
                if (!allowed(fingerprint(shown))) throw CertificateException("Not a phone of this household")
            }
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, type: String?) = verify(chain)
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, type: String?) = verify(chain)
            override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
        }
        init(arrayOf(keys), arrayOf(check), null)
    }

    fun listen(allowed: (String) -> Boolean): SSLServerSocket =
        (context(allowed).serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply {
            needClientAuth = true
            enabledProtocols = arrayOf(TLS)
        }

    /** Connects only to the phone with exactly this fingerprint. */
    fun connect(address: InetSocketAddress, expected: String, timeoutMs: Int): SSLSocket {
        val plain = Socket()
        try {
            plain.connect(address, timeoutMs)
            plain.soTimeout = timeoutMs
            val socket = context { it == expected }.socketFactory
                .createSocket(plain, address.hostString, address.port, true) as SSLSocket
            socket.enabledProtocols = arrayOf(TLS)
            socket.startHandshake()
            return socket
        } catch (e: Exception) {
            plain.close()
            throw e
        }
    }
}

/** The fingerprint the other end showed during the handshake. */
fun SSLSocket.peer(): String = fingerprint(session.peerCertificates[0].encoded)
