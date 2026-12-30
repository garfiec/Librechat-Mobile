package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.HttpClientEngineFactory
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.engine.darwin.DarwinClientEngineConfig
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import platform.CoreFoundation.CFArrayGetCount
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFDataGetBytePtr
import platform.CoreFoundation.CFDataGetLength
import platform.CoreFoundation.CFErrorGetCode
import platform.CoreFoundation.CFErrorRefVar
import platform.CoreFoundation.CFRelease
import platform.Foundation.NSURLAuthenticationMethodClientCertificate
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionAuthChallengeCancelAuthenticationChallenge
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionAuthChallengeUseCredential
import platform.Foundation.credentialForTrust
import platform.Foundation.serverTrust
import platform.Security.SecCertificateCopyData
import platform.Security.SecCertificateRef
import platform.Security.SecTrustCopyCertificateChain
import platform.Security.SecTrustEvaluateWithError
import platform.Security.SecTrustRef

/**
 * The Darwin engine, reporting every server-trust challenge to [CertificateTrustRegistry]: the
 * chain the server presented and the platform's verdict on it. A chain the platform refused is
 * accepted when a certificate the user trusted in the app for that server vouches for it
 * ([ServerTrustStore.accepts]). An accepted chain whose root changed in a way the user should see
 * ([ServerTrustStore.checkRoot]), or a server trusted in the app that presents something else, is
 * refused by cancelling the challenge, noted in [CertificateWatchTrips] so the failure names why.
 * Client-certificate challenges are answered with the endpoint's configured credential from
 * [clientCertStore]. Every other challenge is handled by default, exactly as without this handler.
 */
internal class CertificateTrustDarwin(
    private val registry: CertificateTrustRegistry,
    private val trustStore: ServerTrustStore,
    private val clientCertStore: ClientCertificateStore = ClientCertificateStore(),
) : HttpClientEngineFactory<DarwinClientEngineConfig> {
    private val sessions = MutableStateFlow<Set<NSURLSession>>(emptySet())

    init {
        val resetSessions = {
            sessions.value.forEach { it.resetWithCompletionHandler {} }
        }
        clientCertStore.onChanged(includeSeed = false, listener = resetSessions)
        trustStore.onTrustRemoved(resetSessions)
    }

    @OptIn(ExperimentalForeignApi::class)
    override fun create(block: DarwinClientEngineConfig.() -> Unit): HttpClientEngine = Darwin.create {
        block()
        // The shared cache would keep the server's answers on disk, whichever account they were for.
        configureSession { setURLCache(null) }
        handleChallenge { session, _, challenge, completionHandler ->
            if (session !in sessions.value) {
                sessions.update { it + session }
            }
            val space = challenge.protectionSpace
            val host = space.host
            val port = space.port.toInt().takeIf { it > 0 } ?: DEFAULT_HTTPS_PORT
            if (space.authenticationMethod == NSURLAuthenticationMethodClientCertificate) {
                val endpoint = CertificateTrustRegistry.endpointKey(host, port)
                if (challenge.previousFailureCount > 0L) {
                    if (clientCertStore.forEndpoint(host, port) != null) {
                        CertificateWatchTrips.record(endpoint, CertificateProblem.ClientCertificateRejected)
                        completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
                    } else {
                        completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                    }
                    return@handleChallenge
                }
                val credential = clientCertStore.credentialFor(host, port)
                if (credential != null) {
                    completionHandler(NSURLSessionAuthChallengeUseCredential, credential)
                } else {
                    completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                }
                return@handleChallenge
            }
            val trust = space.serverTrust.takeIf { space.authenticationMethod == NSURLAuthenticationMethodServerTrust }
            if (trust == null) {
                completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                return@handleChallenge
            }
            val endpoint = CertificateTrustRegistry.endpointKey(host, port)
            val verdict = verdictOf(trust)
            val refuse = { problem: CertificateProblem ->
                registry.presented(host, port, registry.summarize(chainOf(trust)), problem)
                CertificateWatchTrips.record(endpoint, problem)
                completionHandler(NSURLSessionAuthChallengeCancelAuthenticationChallenge, null)
            }
            when {
                verdict.passed -> {
                    val ders = chainOf(trust)
                    val problem = ders.lastOrNull()?.let(::summarizeCertificate)?.let { trustStore.checkRoot(endpoint, it, null) }
                    if (problem != null) {
                        refuse(problem)
                    } else {
                        registry.presented(host, port, registry.summarize(ders), null)
                        completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                    }
                }
                trustStore.accepts(host, port, trust) -> {
                    // Evaluated against the app's anchors, so the chain now ends at the one that vouched.
                    val ders = chainOf(trust)
                    val root = ders.lastOrNull()?.let(::summarizeCertificate)
                    val problem = root?.let { trustStore.checkRoot(endpoint, it, CertificateAuthority.AddedInApp) }
                    if (problem != null) {
                        refuse(problem)
                    } else {
                        registry.connected(host, port, registry.summarize(ders), CertificateAuthority.AddedInApp)
                        completionHandler(NSURLSessionAuthChallengeUseCredential, NSURLCredential.credentialForTrust(trust))
                    }
                }
                verdict.problem == CertificateProblem.Untrusted && trustStore.forEndpoint(host, port).isNotEmpty() ->
                    refuse(CertificateProblem.IdentityChanged)
                else -> {
                    registry.presented(host, port, registry.summarize(chainOf(trust)), verdict.problem)
                    completionHandler(NSURLSessionAuthChallengePerformDefaultHandling, null)
                }
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun chainOf(trust: SecTrustRef): List<ByteArray> {
    val chain = SecTrustCopyCertificateChain(trust) ?: return emptyList()
    try {
        return (0 until CFArrayGetCount(chain)).mapNotNull { index ->
            val certificate: SecCertificateRef = CFArrayGetValueAtIndex(chain, index)?.reinterpret() ?: return@mapNotNull null
            val data = SecCertificateCopyData(certificate) ?: return@mapNotNull null
            try {
                CFDataGetBytePtr(data)?.reinterpret<ByteVar>()?.readBytes(CFDataGetLength(data).toInt())
            } finally {
                CFRelease(data)
            }
        }
    } finally {
        CFRelease(chain)
    }
}

/** The platform's verdict on a chain: whether it [passed], else its reason when this app reads one. */
private class Verdict(val passed: Boolean, val problem: CertificateProblem?)

@OptIn(ExperimentalForeignApi::class)
private fun verdictOf(trust: SecTrustRef): Verdict = memScoped {
    val error = alloc<CFErrorRefVar>()
    if (SecTrustEvaluateWithError(trust, error.ptr)) return@memScoped Verdict(passed = true, problem = null)
    val cause = error.value ?: return@memScoped Verdict(passed = false, problem = null)
    val problem = try {
        when (CFErrorGetCode(cause)) {
            ERR_CERTIFICATE_EXPIRED, CSSM_CERT_EXPIRED -> CertificateProblem.Expired
            ERR_CERTIFICATE_NOT_VALID_YET, CSSM_CERT_NOT_VALID_YET -> CertificateProblem.NotYetValid
            ERR_HOST_NAME_MISMATCH -> CertificateProblem.WrongHost
            ERR_NOT_TRUSTED, CSSM_NOT_TRUSTED -> CertificateProblem.Untrusted
            else -> null
        }
    } finally {
        CFRelease(cause)
    }
    Verdict(passed = false, problem = problem)
}

/**
 * Endpoints whose last server-trust challenge this app refused itself, and why. Cancelling a
 * challenge fails the request as cancelled, so [darwinTransportVerdict] reads the reason here.
 */
internal object CertificateWatchTrips {
    private val trips = MutableStateFlow<Map<String, CertificateProblem>>(emptyMap())

    fun record(endpoint: String, problem: CertificateProblem) {
        trips.update { it + (endpoint to problem) }
    }

    /** The reason [endpoint]'s challenge was refused, once. */
    fun take(endpoint: String): CertificateProblem? {
        var taken: CertificateProblem? = null
        trips.update { all ->
            taken = all[endpoint]
            all - endpoint
        }
        return taken
    }
}

// OSStatus codes SecTrustEvaluateWithError reports, and their older CSSM equivalents.
private const val ERR_CERTIFICATE_EXPIRED = -67818L
private const val ERR_CERTIFICATE_NOT_VALID_YET = -67819L
private const val ERR_HOST_NAME_MISMATCH = -67602L
private const val ERR_NOT_TRUSTED = -67843L
private const val CSSM_CERT_EXPIRED = -2147409654L
private const val CSSM_CERT_NOT_VALID_YET = -2147409653L
private const val CSSM_NOT_TRUSTED = -2147409622L
private const val DEFAULT_HTTPS_PORT = 443
