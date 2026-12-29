package com.garfiec.librechat.core.network.client

import android.annotation.SuppressLint
import android.net.http.X509TrustManagerExtensions
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.TrustKind
import com.garfiec.librechat.core.model.server.TrustedCertificate
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertPathValidator
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.PKIXParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/**
 * The platform's trust (system and user-installed CAs, per `network_security_config.xml`), plus the
 * certificates the user trusted in the app for one server ([ServerTrustStore]). A chain is first
 * checked exactly as the platform would; only a chain the platform refuses is checked against the
 * server's own records, and the platform's error stands when none of them vouches for it.
 *
 * Dates are always checked, so an expired certificate is refused however it is trusted. The name is
 * checked by OkHttp's host name verifier afterwards, also for every kind of trust.
 */
@SuppressLint("CustomX509TrustManager")
internal class AppTrustManager(
    private val store: ServerTrustStore,
    private val platform: X509TrustManager = platformTrustManager(),
) : X509ExtendedTrustManager() {

    private val platformExtensions = X509TrustManagerExtensions(platform)

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) {
        val session = (socket as? SSLSocket)?.handshakeSession
        check(chain, authType, session?.peerHost, session?.peerPort)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) {
        check(chain, authType, engine?.peerHost, engine?.peerPort)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = check(chain, authType, null, null)

    /**
     * The validated path, ending at its trust anchor, as OkHttp's chain cleaner asks for it
     * through [X509TrustManagerExtensions]. It has the host but not the port, so it matches the
     * host's records on any port: the handshake has already been checked by then.
     */
    @Suppress("unused")
    fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, host: String): List<X509Certificate> =
        try {
            platformExtensions.checkServerTrusted(chain, authType, host)
        } catch (refused: CertificateException) {
            val records = store.trusted.value.filterKeys { it.substringBeforeLast(':') == host.lowercase() }.values.flatten()
            pathTrustedByApp(chain, records) ?: throw refused
        }

    /**
     * The platform's check, then the app's for a chain it refused; then [ServerTrustStore.checkRoot]
     * on the root that vouched. A server trusted in the app that presents something its records
     * don't vouch for is refused as changed, not as unknown.
     */
    private fun check(chain: Array<X509Certificate>, authType: String, host: String?, port: Int?) {
        val endpoint = if (host != null && port != null && port > 0) CertificateTrustRegistry.endpointKey(host, port) else null
        val (path, authority) = try {
            if (host != null) {
                platformExtensions.checkServerTrusted(chain, authType, host).let { it to authorityOf(it.lastOrNull()) }
            } else {
                platform.checkServerTrusted(chain, authType)
                chain.toList() to null
            }
        } catch (refused: CertificateException) {
            val records = endpoint?.let { store.trusted.value[it] }.orEmpty()
            if (records.isEmpty()) throw refused
            val path = pathTrustedByApp(chain, records) ?: throw CertificateIdentityChangedException(chain.toList(), refused)
            path to CertificateAuthority.AddedInApp
        }
        val root = path.lastOrNull()?.let { summarizeCertificate(it.encoded) } ?: return
        when (endpoint?.let { store.checkRoot(it, root, authority) }) {
            CertificateProblem.AuthorityChanged -> throw CertificateAuthorityChangedException((chain.toList() + path.last()).distinct())
            CertificateProblem.IdentityChanged -> throw CertificateIdentityChangedException((chain.toList() + path.last()).distinct(), null)
            else -> Unit
        }
    }

    private fun authorityOf(anchor: X509Certificate?): CertificateAuthority? = anchor
        ?.let { runCatching { platformExtensions.isUserAddedCertificate(it) }.getOrNull() }
        ?.let { userAdded -> if (userAdded) CertificateAuthority.UserInstalled else CertificateAuthority.System }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket?) =
        platform.checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine?) =
        platform.checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = platform.checkClientTrusted(chain, authType)

    override fun getAcceptedIssuers(): Array<X509Certificate> = platform.acceptedIssuers
}

/** A handshake refused because the server's certificate changed; [chain] is what it presented, leaf first. */
internal sealed class CertificateChangeException(
    message: String,
    val chain: List<X509Certificate>,
    cause: Throwable?,
) : CertificateException(message, cause)

/** [com.garfiec.librechat.core.common.result.CertificateProblem.AuthorityChanged], named so `certificateProblem()` reads it. */
internal class CertificateAuthorityChangedException(chain: List<X509Certificate>) :
    CertificateChangeException("A different certificate authority now vouches for this server", chain, null)

/** [com.garfiec.librechat.core.common.result.CertificateProblem.IdentityChanged], named so `certificateProblem()` reads it. */
internal class CertificateIdentityChangedException(chain: List<X509Certificate>, cause: Throwable?) :
    CertificateChangeException("This server's certificate isn't the one trusted for it", chain, cause)

/**
 * The path from [chain]'s leaf to the record that vouches for it, or null when none does. Throws
 * the dates' own exception when a record matches but a certificate is expired or not yet valid.
 */
internal fun pathTrustedByApp(chain: Array<X509Certificate>, records: List<TrustedCertificate>): List<X509Certificate>? {
    val leaf = chain.firstOrNull() ?: return null
    val factory = CertificateFactory.getInstance("X.509")
    val trusted = records.mapNotNull { record ->
        runCatching { factory.generateCertificate(record.encoded().inputStream()) as X509Certificate }
            .getOrNull()
            ?.let { record.kind to it }
    }
    trusted.firstOrNull { (kind, certificate) -> kind == TrustKind.Exact && certificate == leaf }?.let {
        leaf.checkValidity()
        return listOf(leaf)
    }
    for ((kind, authority) in trusted) {
        if (kind != TrustKind.Authority) continue
        val issued = chain.indexOfFirst { it.issuerX500Principal == authority.subjectX500Principal }
        if (issued < 0) continue
        val path = chain.take(issued + 1)
        val parameters = PKIXParameters(setOf(TrustAnchor(authority, null))).apply {
            isRevocationEnabled = false
            // Dates are checked below, so an expired certificate reports its own cause.
            date = path.maxOf { it.notBefore }
        }
        val valid = runCatching { CertPathValidator.getInstance("PKIX").validate(factory.generateCertPath(path), parameters) }.isSuccess
        if (valid) {
            (path + authority).forEach { it.checkValidity() }
            return path + authority
        }
    }
    return null
}

/** The platform's default trust manager, which applies `network_security_config.xml`. */
internal fun platformTrustManager(): X509TrustManager {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(null as KeyStore?)
    return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
}

/**
 * Sockets for [trustManager] and [keyManager] from a TLS context replaced whenever trust is taken
 * away or a client certificate changes: a resumed session skips both the server certificate check
 * and client authentication, and Conscrypt can't list its cached sessions to drop them.
 */
internal class AppTrustSocketFactory(
    private val trustManager: X509TrustManager,
    store: ServerTrustStore,
    private val keyManager: AppKeyManager? = null,
    clientCertStore: ClientCertificateStore? = null,
) : SSLSocketFactory() {
    @Volatile
    private var current: SSLSocketFactory = newFactory()

    init {
        store.onTrustRemoved { current = newFactory() }
        clientCertStore?.onChanged { current = newFactory() }
    }

    private fun newFactory(): SSLSocketFactory = SSLContext.getInstance("TLS").apply {
        init(keyManager?.let { arrayOf(it) }, arrayOf(trustManager), SecureRandom())
    }.socketFactory

    override fun getDefaultCipherSuites(): Array<String> = current.defaultCipherSuites

    override fun getSupportedCipherSuites(): Array<String> = current.supportedCipherSuites

    override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket =
        current.createSocket(s, host, port, autoClose).also { if (host != null) keyManager?.rememberPeer(it, host, port) }

    override fun createSocket(): Socket = current.createSocket()

    override fun createSocket(host: String?, port: Int): Socket = current.createSocket(host, port)

    override fun createSocket(host: String?, port: Int, localHost: InetAddress?, localPort: Int): Socket =
        current.createSocket(host, port, localHost, localPort)

    override fun createSocket(host: InetAddress?, port: Int): Socket = current.createSocket(host, port)

    override fun createSocket(address: InetAddress?, port: Int, localAddress: InetAddress?, localPort: Int): Socket =
        current.createSocket(address, port, localAddress, localPort)
}
