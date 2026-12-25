package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.common.result.CertificateRejectedException
import com.garfiec.librechat.core.common.result.certificateProblem
import com.garfiec.librechat.core.logging.Diag
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager

/** A loaded private key and leaf-first certificate chain ready for TLS client authentication. */
class ClientIdentity(
    val privateKey: PrivateKey,
    val chain: Array<X509Certificate>,
)

internal enum class ClientCertChallenge {
    /** Server asked for a client cert and none was configured for this endpoint. */
    RequestedWithoutCert,

    /** Server asked for a client cert and this endpoint had one configured (presented or incompatible). */
    PresentedCert,
}

/** Records the latest TLS CertificateRequest outcome per endpoint so handshake failures name the cause. */
internal class ClientCertChallengeTracker {
    private val challenges = ConcurrentHashMap<String, ClientCertChallenge>()

    fun record(endpoint: String, challenge: ClientCertChallenge) {
        challenges[endpoint] = challenge
    }

    fun get(endpoint: String): ClientCertChallenge? = challenges[endpoint]

    fun clear(endpoint: String) {
        challenges.remove(endpoint)
    }

    fun clearAll() {
        challenges.clear()
    }
}

/**
 * Per-endpoint mTLS key manager. Presents a client certificate ONLY when the peer's exact
 * `host:port` has one configured in [store]; third-party hosts never receive another server's
 * client certificate.
 */
class AppKeyManager internal constructor(
    private val store: ClientCertificateStore,
    private val systemIdentityLoader: (alias: String) -> ClientIdentity? = { null },
) : X509ExtendedKeyManager() {

    internal val challenges = ClientCertChallengeTracker()

    // An entry counts only for the material it was loaded from: a load can finish after its certificate was replaced.
    private val cache = ConcurrentHashMap<String, Pair<ClientIdentityMaterial, ClientIdentity>>()

    private val peers = Collections.synchronizedMap(WeakHashMap<Socket, Pair<String, Int>>())

    init {
        store.onChanged {
            cache.clear()
            challenges.clearAll()
        }
    }

    /** Loads or returns the cached [ClientIdentity] for [endpoint] (`host:port`), or null if none is set. */
    fun identityForEndpoint(endpoint: String): ClientIdentity? {
        val material = store.materialForEndpoint(endpoint) ?: return null
        cache[endpoint]?.let { (source, identity) -> if (source === material) return identity }
        val loaded = when (material) {
            is ClientIdentityMaterial.Pkcs12 ->
                (loadPkcs12Identity(material.bytes, material.password) as? Pkcs12LoadResult.Loaded)?.identity
            is ClientIdentityMaterial.SystemKeyChain -> systemIdentityLoader(material.alias)
        }
        if (loaded != null) {
            cache[endpoint] = material to loaded
        } else {
            Diag.w("TLS") { "Configured client certificate could not be loaded for handshake" }
        }
        return loaded
    }

    /** Notes the server [socket] was opened for. Android 8.0 has no handshake session yet when it asks for a certificate. */
    internal fun rememberPeer(socket: Socket, host: String, port: Int) {
        peers[socket] = host to port
    }

    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? {
        val session = (socket as? SSLSocket)?.handshakeSession
        val (host, port) = session?.peerHost?.let { it to session.peerPort } ?: socket?.let(peers::get) ?: return null
        return chooseForPeer(keyType, host, port)
    }

    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
        chooseForPeer(keyType, engine?.peerHost, engine?.peerPort)

    private fun chooseForPeer(keyType: Array<out String>?, host: String?, port: Int?): String? {
        if (host.isNullOrBlank() || port == null || port <= 0) return null
        val endpoint = CertificateTrustRegistry.endpointKey(host, port)
        val identity = identityForEndpoint(endpoint)
        if (identity == null) {
            challenges.record(endpoint, ClientCertChallenge.RequestedWithoutCert)
            return null
        }
        if (!keyTypeMatches(identity.privateKey.algorithm, keyType)) {
            Diag.w("TLS") { "Client certificate key algorithm did not match server CertificateRequest" }
            challenges.record(endpoint, ClientCertChallenge.PresentedCert)
            return null
        }
        challenges.record(endpoint, ClientCertChallenge.PresentedCert)
        return endpoint
    }

    override fun getPrivateKey(alias: String?): PrivateKey? = alias?.let(::identityForEndpoint)?.privateKey

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? = alias?.let(::identityForEndpoint)?.chain

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
}

internal fun keyTypeMatches(algorithm: String?, requestedTypes: Array<out String>?): Boolean {
    if (requestedTypes.isNullOrEmpty() || algorithm.isNullOrBlank()) return true
    val normalized = when (val upper = algorithm.uppercase()) {
        "ECDSA" -> "EC"
        else -> upper
    }
    return requestedTypes.any { raw ->
        val type = raw.uppercase()
        when {
            type == "GENERIC" -> true
            type == normalized -> true
            normalized == "EC" && (type == "EC_EC" || type == "EC_RSA" || type == "ECDSA") -> true
            normalized == "RSA" && (type == "RSA" || type == "RSASSA-PSS") -> true
            (normalized == "EDDSA" || normalized == "ED25519" || normalized == "ED448") &&
                (type == "EDDSA" || type == "ED25519" || type == "ED448" || type == "EC" || type == "EC_EC") -> true
            else -> false
        }
    }
}

/**
 * Turns OkHttp TLS failures caused by a missing or rejected client certificate into an
 * [SSLHandshakeException] wrapping [CertificateRejectedException], so OkHttp's async dispatcher
 * delivers it cleanly as an [IOException], retry stops immediately (`FailureKind.Tls`), and the UI
 * offers client-cert setup.
 *
 * Catches [IOException] rather than only [SSLException]: in TLS 1.3 the client starts writing the
 * HTTP request before the server's post-handshake `certificate_required` / `bad_certificate` alert
 * arrives, so OkHttp may throw `SocketException: Broken pipe` with the `SSLHandshakeException`
 * attached in `suppressedExceptions`.
 */
internal class ClientCertErrorInterceptor(
    private val challenges: ClientCertChallengeTracker,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.isHttps) return chain.proceed(request)
        val endpoint = CertificateTrustRegistry.endpointKey(request.url.host, request.url.port)
        return try {
            chain.proceed(request).also { challenges.clear(endpoint) }
        } catch (e: IOException) {
            val all = collectErrorGraph(e)
            if (all.any { it.certificateProblem() != null }) {
                challenges.clear(endpoint)
                throw e
            }
            val problem = classifyClientCertSslException(e, challenges.get(endpoint))
            if (problem != null) {
                throw SSLHandshakeException("Client certificate rejected").apply {
                    initCause(CertificateRejectedException(problem, e))
                }
            }
            throw e
        }
    }
}

/**
 * Identifies client-certificate TLS alerts from Conscrypt/JSSE exceptions (including suppressed
 * TLS 1.3 alerts attached to a write `SocketException`) combined with whether the server sent a
 * TLS CertificateRequest on this endpoint. Server-certificate problems are excluded beforehand so
 * this never mislabels untrusted/expired server certs or plain HTTP.
 */
internal fun classifyClientCertSslException(
    error: Throwable,
    challenge: ClientCertChallenge?,
): CertificateProblem? {
    val graph = collectErrorGraph(error)
    val hasSsl = graph.any { it is SSLException }
    if (!hasSsl && challenge == null) return null
    val messages = graph.mapNotNull { it.message?.lowercase() }.joinToString("\n")
    return when {
        "certificate_required" in messages -> CertificateProblem.ClientCertificateRequired
        REJECTED_ALERT_MARKERS.any { it in messages } -> when (challenge) {
            ClientCertChallenge.RequestedWithoutCert -> CertificateProblem.ClientCertificateRequired
            else -> CertificateProblem.ClientCertificateRejected
        }
        challenge != null && (hasSsl && HANDSHAKE_ALERT_MARKERS.any { it in messages }) -> when (challenge) {
            ClientCertChallenge.RequestedWithoutCert -> CertificateProblem.ClientCertificateRequired
            ClientCertChallenge.PresentedCert -> CertificateProblem.ClientCertificateRejected
        }
        else -> null
    }
}

private fun collectErrorGraph(root: Throwable): List<Throwable> {
    val visited = ArrayList<Throwable>(ERROR_CHAIN_LIMIT)
    val queue = ArrayDeque<Throwable>()
    queue.add(root)
    while (queue.isNotEmpty() && visited.size < ERROR_CHAIN_LIMIT) {
        val current = queue.removeFirst()
        if (visited.any { it === current }) continue
        visited.add(current)
        current.cause?.let(queue::addLast)
        current.suppressedExceptions.forEach(queue::addLast)
    }
    return visited
}

private val REJECTED_ALERT_MARKERS = listOf(
    "bad_certificate",
    "unsupported_certificate",
    "certificate_revoked",
    "certificate_expired",
    "certificate_unknown",
    "unknown_ca",
)

private val HANDSHAKE_ALERT_MARKERS = listOf(
    "handshake_failure",
    "alert",
)

private const val ERROR_CHAIN_LIMIT = 12
