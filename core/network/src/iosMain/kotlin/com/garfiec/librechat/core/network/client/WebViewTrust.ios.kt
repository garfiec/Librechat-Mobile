package com.garfiec.librechat.core.network.client

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURLAuthenticationChallenge
import platform.Foundation.NSURLAuthenticationMethodClientCertificate
import platform.Foundation.NSURLAuthenticationMethodServerTrust
import platform.Foundation.NSURLCredential
import platform.Foundation.NSURLSessionAuthChallengeDisposition
import platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling
import platform.Foundation.NSURLSessionAuthChallengeUseCredential
import platform.Foundation.credentialForTrust
import platform.Foundation.serverTrust
import platform.Security.SecTrustEvaluateWithError
import platform.darwin.DISPATCH_QUEUE_PRIORITY_DEFAULT
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue

/**
 * Answers a `WKWebView`'s [challenge] with a certificate the user trusted in the app for that
 * `host:port`, or the client certificate configured for it (loaded off the main thread, answered on
 * it). Every other challenge gets the default handling.
 */
@OptIn(ExperimentalForeignApi::class)
fun answerWebViewChallenge(
    challenge: NSURLAuthenticationChallenge,
    trustStore: ServerTrustStore,
    clientCertStore: ClientCertificateStore,
    completionHandler: (NSURLSessionAuthChallengeDisposition, NSURLCredential?) -> Unit,
) {
    val space = challenge.protectionSpace
    val host = space.host
    val port = space.port.toInt().takeIf { it > 0 } ?: DEFAULT_HTTPS_PORT
    val answer = { credential: NSURLCredential? ->
        val disposition =
            if (credential != null) NSURLSessionAuthChallengeUseCredential else NSURLSessionAuthChallengePerformDefaultHandling
        completionHandler(disposition, credential)
    }
    if (space.authenticationMethod == NSURLAuthenticationMethodClientCertificate) {
        if (challenge.previousFailureCount > 0L) {
            answer(null)
            return
        }
        dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_DEFAULT.toLong(), 0u)) {
            val credential = clientCertStore.credentialFor(host, port)
            dispatch_async(dispatch_get_main_queue()) { answer(credential) }
        }
        return
    }
    val trust = space.serverTrust
    val acceptedByApp = space.authenticationMethod == NSURLAuthenticationMethodServerTrust && trust != null &&
        !SecTrustEvaluateWithError(trust, null) && trustStore.accepts(host, port, trust)
    answer(if (acceptedByApp) NSURLCredential.credentialForTrust(trust) else null)
}

private const val DEFAULT_HTTPS_PORT = 443
