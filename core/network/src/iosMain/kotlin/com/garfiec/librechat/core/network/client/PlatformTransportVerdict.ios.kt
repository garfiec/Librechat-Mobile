package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.result.CertificateProblem
import io.ktor.client.engine.darwin.DarwinHttpRequestException
import platform.Foundation.NSError
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorAppTransportSecurityRequiresSecureConnection
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorClientCertificateRejected
import platform.Foundation.NSURLErrorClientCertificateRequired
import platform.Foundation.NSURLErrorDNSLookupFailed
import platform.Foundation.NSURLErrorDataNotAllowed
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorFailingURLErrorKey
import platform.Foundation.NSURLErrorInternationalRoamingOff
import platform.Foundation.NSURLErrorNetworkConnectionLost
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorRequestBodyStreamExhausted
import platform.Foundation.NSURLErrorServerCertificateHasBadDate
import platform.Foundation.NSURLErrorServerCertificateHasUnknownRoot
import platform.Foundation.NSURLErrorServerCertificateNotYetValid
import platform.Foundation.NSURLErrorServerCertificateUntrusted

internal actual val platformTransportVerdict: ((Throwable) -> TransportVerdict?)? = ::darwinTransportVerdict

/**
 * A POST on a connection the server already closed fails with connection-lost, or with
 * body-stream-exhausted when NSURLSession would resend it but can't rewind Ktor's body stream;
 * either way the request wasn't processed. Tls names the certificate failure: -1200 (secure
 * connection failed) also reports a reset mid-handshake and stays retryable.
 */
internal fun darwinTransportVerdict(cause: Throwable): TransportVerdict? {
    val error = (cause as? DarwinHttpRequestException)?.origin ?: return null
    if (error.domain != NSURLErrorDomain) return null
    return when (error.code) {
        NSURLErrorNetworkConnectionLost, NSURLErrorRequestBodyStreamExhausted -> TransportVerdict.StaleConnection
        NSURLErrorCannotFindHost,
        NSURLErrorCannotConnectToHost,
        NSURLErrorDNSLookupFailed,
        NSURLErrorNotConnectedToInternet,
        NSURLErrorInternationalRoamingOff,
        NSURLErrorDataNotAllowed,
        -> TransportVerdict.Network
        NSURLErrorServerCertificateHasBadDate -> TransportVerdict.Tls(CertificateProblem.Expired)
        NSURLErrorServerCertificateHasUnknownRoot -> TransportVerdict.Tls(CertificateProblem.Untrusted)
        NSURLErrorServerCertificateNotYetValid -> TransportVerdict.Tls(CertificateProblem.NotYetValid)
        // Also reported for a name mismatch, so it names no cause.
        NSURLErrorServerCertificateUntrusted -> TransportVerdict.Tls(problem = null)
        NSURLErrorClientCertificateRequired -> TransportVerdict.Tls(CertificateProblem.ClientCertificateRequired)
        NSURLErrorClientCertificateRejected -> TransportVerdict.Tls(CertificateProblem.ClientCertificateRejected)
        NSURLErrorAppTransportSecurityRequiresSecureConnection -> TransportVerdict.CleartextBlocked
        // The trust handler cancels a challenge it refuses itself, and notes why.
        NSURLErrorCancelled -> failingEndpoint(error)?.let(CertificateWatchTrips::take)?.let { TransportVerdict.Tls(it) }
        else -> null
    }
}

/** `host:port` of the URL [error] failed on, as [CertificateTrustRegistry] keys it. */
private fun failingEndpoint(error: NSError): String? {
    val url = error.userInfo[NSURLErrorFailingURLErrorKey] as? NSURL ?: return null
    val host = url.host ?: return null
    val port = url.port?.intValue ?: if (url.scheme == "http") HTTP_PORT else HTTPS_PORT
    return CertificateTrustRegistry.endpointKey(host, port)
}

private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
