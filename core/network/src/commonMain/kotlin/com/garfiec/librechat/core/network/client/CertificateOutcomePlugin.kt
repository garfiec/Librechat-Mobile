package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateRejectedException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.certificateProblem
import com.garfiec.librechat.core.common.result.failureKind
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpClientPlugin
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.plugin
import io.ktor.http.URLProtocol
import io.ktor.util.AttributeKey
import kotlinx.coroutines.CancellationException

/**
 * The DER certificates a platform's certificate failure carries, leaf first, or null. Android's
 * path validator keeps the chain it rejected; iOS reports its chain through the challenge handler
 * instead ([CertificateTrustRegistry.presented]).
 */
internal expect fun certificatesCarriedBy(failure: Throwable): List<ByteArray>?

/**
 * Tells [CertificateTrustRegistry] how each `https` request ended: a completed one confirms the
 * chain the endpoint presented, one that failed on the certificate records why. When the failure
 * itself names no cause and the platform's own evaluation of the presented chain did (iOS reports a
 * wrong host name and an unknown issuer under one error code), it is rethrown with that cause, so
 * every message built from it can name it. Install it before (outside) `TransportRecoveryPlugin`, so
 * it sees the certificate failure that plugin types on iOS.
 */
internal class CertificateOutcomePlugin private constructor(private val registry: CertificateTrustRegistry) {

    class Config {
        var registry: CertificateTrustRegistry? = null
    }

    companion object : HttpClientPlugin<Config, CertificateOutcomePlugin> {
        override val key = AttributeKey<CertificateOutcomePlugin>("CertificateOutcome")

        override fun prepare(block: Config.() -> Unit): CertificateOutcomePlugin =
            CertificateOutcomePlugin(checkNotNull(Config().apply(block).registry) { "registry is required" })

        override fun install(plugin: CertificateOutcomePlugin, scope: HttpClient) {
            scope.plugin(HttpSend).intercept { request ->
                if (request.url.protocol != URLProtocol.HTTPS) return@intercept execute(request)
                val host = request.url.host
                // The builder's port is 0 when the URL leaves it to the scheme.
                val port = request.url.port.takeIf { it != 0 } ?: URLProtocol.HTTPS.defaultPort
                val call = try {
                    execute(request)
                } catch (e: CancellationException) {
                    throw e
                } catch (
                    @Suppress("TooGenericExceptionCaught") e: Exception,
                ) {
                    if (e.failureKind() != FailureKind.Tls) throw e
                    val known = e.certificateProblem()
                    val problem = known ?: plugin.registry.presentedProblem(host, port)
                    val chain = certificatesCarriedBy(e)?.let(plugin.registry::summarize)
                    plugin.registry.failed(host, port, problem, chain)
                    throw if (known == null && problem != null) CertificateRejectedException(problem, e) else e
                }
                plugin.registry.confirmed(host, port)
                call
            }
        }
    }
}
