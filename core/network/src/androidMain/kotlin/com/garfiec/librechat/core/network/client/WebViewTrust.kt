package com.garfiec.librechat.core.network.client

import android.net.Uri
import android.net.http.SslCertificate
import android.net.http.SslError
import android.os.Build
import android.webkit.ClientCertRequest
import com.garfiec.librechat.core.model.server.TrustKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * Answers a WebView's mTLS [request] with the client certificate configured for its exact
 * `host:port`, loading key material off the UI thread. Calls [ClientCertRequest.ignore] when no
 * client certificate is configured for that endpoint or loading fails.
 */
fun AppKeyManager.handleWebViewClientCertRequest(
    request: ClientCertRequest,
    scope: CoroutineScope,
    ioDispatcher: CoroutineDispatcher,
) {
    val host = request.host
    val port = if (request.port > 0) request.port else HTTPS_PORT
    if (host.isNullOrBlank()) {
        request.ignore()
        return
    }
    val endpoint = CertificateTrustRegistry.endpointKey(host, port)
    scope.launch(ioDispatcher) {
        val identity = identityForEndpoint(endpoint)
        if (identity != null) {
            request.proceed(identity.privateKey, identity.chain)
        } else {
            request.ignore()
        }
    }
}

/**
 * Whether a WebView's certificate [error] is only that the platform doesn't know the issuer, for a
 * certificate the user trusted in the app for that page's server. A WebView reports only the leaf,
 * so this accepts exactly a trusted certificate, or one issued directly by a trusted authority.
 * Every other error (dates, name, anything malformed) is refused, as is any server without records.
 */
fun ServerTrustStore.acceptsWebViewError(error: SslError): Boolean {
    if (!error.hasError(SslError.SSL_UNTRUSTED) || REFUSED_ERRORS.any(error::hasError)) return false
    val url = Uri.parse(error.url)
    if (url.scheme != "https") return false
    val host = url.host ?: return false
    val records = forEndpoint(host, if (url.port > 0) url.port else HTTPS_PORT)
    if (records.isEmpty()) return false
    val leaf = error.certificate.toX509() ?: return false
    val factory = CertificateFactory.getInstance("X.509")
    return records.any { record ->
        val trusted = runCatching { factory.generateCertificate(record.encoded().inputStream()) as X509Certificate }.getOrNull()
            ?: return@any false
        when (record.kind) {
            TrustKind.Exact -> trusted == leaf
            TrustKind.Authority -> leaf.issuerX500Principal == trusted.subjectX500Principal &&
                runCatching { leaf.verify(trusted.publicKey) }.isSuccess
        }
    }
}

private fun SslCertificate.toX509(): X509Certificate? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
    x509Certificate
} else {
    SslCertificate.saveState(this).getByteArray("x509-certificate")?.let { der ->
        runCatching { CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate }.getOrNull()
    }
}

private val REFUSED_ERRORS = listOf(
    SslError.SSL_EXPIRED,
    SslError.SSL_NOTYETVALID,
    SslError.SSL_IDMISMATCH,
    SslError.SSL_DATE_INVALID,
    SslError.SSL_INVALID,
)
private const val HTTPS_PORT = 443
