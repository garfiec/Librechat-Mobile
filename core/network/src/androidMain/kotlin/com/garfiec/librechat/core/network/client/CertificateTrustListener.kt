package com.garfiec.librechat.core.network.client

import android.net.http.X509TrustManagerExtensions
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.logging.Diag
import com.garfiec.librechat.core.model.server.CertificateAuthority
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.engine.okhttp.OkHttpConfig
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.internal.tls.OkHostnameVerifier
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/**
 * Reports each new TLS connection to [CertificateTrustRegistry]: its validated chain, and whether
 * the certificate authority that vouched for the server is one the user (or device management)
 * installed. `network_security_config.xml` trusts those alongside the system's, and this is how the
 * app can say so.
 *
 * The handshake OkHttp hands [secureConnectEnd] is not the chain the server sent: its
 * [Handshake.peerCertificates] go through `AndroidCertificateChainCleaner`, which returns
 * `X509TrustManagerExtensions.checkServerTrusted`'s validated path, ending at the trust anchor. So
 * the last certificate is the authority to ask about even when the server leaves its root out.
 */
internal class CertificateTrustListener(
    private val registry: CertificateTrustRegistry,
    private val store: ServerTrustStore,
) : EventListener() {

    private val extensions: X509TrustManagerExtensions? by lazy {
        runCatching {
            val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            factory.init(null as KeyStore?)
            factory.trustManagers.filterIsInstance<X509TrustManager>().firstOrNull()
                ?.let(::X509TrustManagerExtensions)
        }.getOrNull()
    }

    override fun secureConnectEnd(call: Call, handshake: Handshake?) {
        val certificates = handshake?.let { runCatching { it.peerCertificates }.getOrNull() }
            ?.filterIsInstance<X509Certificate>() ?: return
        val anchor = certificates.lastOrNull() ?: return
        val url = call.request().url
        val addedInApp = store.forEndpoint(url.host, url.port).any { it.encoded().contentEquals(anchor.encoded) }
        val authority = if (addedInApp) {
            CertificateAuthority.AddedInApp
        } else {
            extensions?.let { ext ->
                runCatching { ext.isUserAddedCertificate(anchor) }
                    .onFailure { Diag.w("TLS", throwable = it) { "Couldn't tell whether the trust anchor is user-installed" } }
                    .getOrNull()
            }?.let { userInstalled -> if (userInstalled) CertificateAuthority.UserInstalled else CertificateAuthority.System }
        }
        val before = registry.endpoints.value[CertificateTrustRegistry.endpointKey(url.host, url.port)]?.lastGood?.authority
        registry.connected(url.host, url.port, registry.summarize(certificates.map { it.encoded }), authority)
        if (authority == CertificateAuthority.UserInstalled && before != authority) {
            Diag.i("TLS") { "Server certificate trusted via a user-installed CA" }
        }
    }
}

/**
 * OkHttp's own host name check, which also reports the chain of a server whose certificate names
 * another host: OkHttp's error for it carries no certificates. Decides nothing differently.
 */
internal class RecordingHostnameVerifier(
    private val registry: CertificateTrustRegistry,
    private val delegate: HostnameVerifier = OkHostnameVerifier,
) : HostnameVerifier {
    override fun verify(hostname: String, session: SSLSession): Boolean {
        val verified = delegate.verify(hostname, session)
        if (!verified) {
            val chain = runCatching { session.peerCertificates.filterIsInstance<X509Certificate>() }.getOrNull()
            if (chain != null) {
                registry.presented(hostname, session.peerPort, registry.summarize(chain.map { it.encoded }), CertificateProblem.WrongHost)
            }
        }
        return verified
    }
}

/**
 * The TLS every OkHttp client in the app shares: [AppTrustManager] over the platform's trust,
 * [AppKeyManager] for per-endpoint client certificates, and the recording host name check.
 * Connections and TLS sessions are dropped whenever trust is taken away or a client certificate
 * changes, so the next request performs a fresh handshake.
 */
class AppTls internal constructor(
    private val store: ServerTrustStore,
    internal val hostnameVerifier: HostnameVerifier = OkHostnameVerifier,
    private val clientCertStore: ClientCertificateStore = ClientCertificateStore(),
    val keyManager: AppKeyManager = AppKeyManager(clientCertStore),
) {
    internal val trustManager = AppTrustManager(store)
    internal val socketFactory: SSLSocketFactory =
        AppTrustSocketFactory(trustManager, store, keyManager, clientCertStore)

    /** A connection pool emptied whenever trust is removed or a client certificate changes; off the caller's thread. */
    internal fun connectionPool(): ConnectionPool = ConnectionPool().also { pool ->
        val evict = {
            thread(name = "tls-state-evict") { pool.evictAll() }
            Unit
        }
        store.onTrustRemoved(evict)
        clientCertStore.onChanged(listener = evict)
    }

    /** For libraries that make their own requests (Media3), so they follow the same trust and mTLS identity. */
    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .sslSocketFactory(socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
            .connectionPool(connectionPool())
            .addInterceptor(ClientCertErrorInterceptor(keyManager.challenges))
            // Never from https to http, as Media3's own HTTP stack refuses.
            .followSslRedirects(false)
            .build()
    }
}

internal class CertificateTrustOkHttp(
    private val listener: EventListener,
    private val tls: AppTls,
) : HttpClientEngineFactory<OkHttpConfig> {
    override fun create(block: OkHttpConfig.() -> Unit): HttpClientEngine = OkHttp.create {
        block()
        config {
            eventListener(listener)
            sslSocketFactory(tls.socketFactory, tls.trustManager)
            hostnameVerifier(tls.hostnameVerifier)
            connectionPool(tls.connectionPool())
            addInterceptor(ClientCertErrorInterceptor(tls.keyManager.challenges))
            addInterceptor(ReplayableUploadBodies)
            addNetworkInterceptor(GateChallengeInterceptor)
        }
    }
}
