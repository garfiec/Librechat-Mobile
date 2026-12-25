package com.garfiec.librechat.core.network.client

import com.garfiec.librechat.core.common.toByteArray
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.network.sse.nwparams.librechat_make_client_credential
import com.garfiec.librechat.core.network.sse.nwparams.librechat_parse_pkcs12_cert_der
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import platform.Foundation.NSURLCredential
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.NSEC_PER_MSEC
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time

@OptIn(ExperimentalForeignApi::class)
internal actual class ReadinessLatch {
    private val semaphore = dispatch_semaphore_create(0)
    private val signaled = MutableStateFlow(false)

    actual fun signal() {
        if (signaled.compareAndSet(expect = false, update = true)) {
            dispatch_semaphore_signal(semaphore)
        }
    }

    actual fun awaitBlocking(timeoutMillis: Long) {
        if (signaled.value) return
        val timeout = dispatch_time(DISPATCH_TIME_NOW, timeoutMillis * NSEC_PER_MSEC.toLong())
        if (dispatch_semaphore_wait(semaphore, timeout) == 0L) {
            // Re-signal for any subsequent concurrent waiters.
            dispatch_semaphore_signal(semaphore)
        }
    }
}

internal actual fun canonicalHost(host: String): String = host.lowercase()

@OptIn(ExperimentalForeignApi::class)
internal actual fun parsePkcs12Identity(bytes: ByteArray, password: String): Pkcs12ParseResult = memScoped {
    val status = alloc<IntVar>()
    val der = librechat_parse_pkcs12_cert_der(bytes.toNSData(), password, status.ptr)
    when (status.value) {
        STATUS_OK -> {
            val derBytes = der?.toByteArray()
                ?: return@memScoped Pkcs12ParseResult.Invalid(ClientCertificateImportError.NoIdentity)
            val summary = summarizeCertificate(derBytes)
                ?: return@memScoped Pkcs12ParseResult.Invalid(ClientCertificateImportError.NoIdentity)
            Pkcs12ParseResult.Valid(summary)
        }
        STATUS_WRONG_PASSWORD -> Pkcs12ParseResult.Invalid(ClientCertificateImportError.WrongPassword)
        STATUS_NO_IDENTITY -> Pkcs12ParseResult.Invalid(ClientCertificateImportError.NoIdentity)
        STATUS_UNSUPPORTED_ENCRYPTION -> Pkcs12ParseResult.Invalid(ClientCertificateImportError.UnsupportedEncryption)
        else -> Pkcs12ParseResult.Invalid(ClientCertificateImportError.InvalidFile)
    }
}

private class CachedIosCredential(
    val material: ClientIdentityMaterial.Pkcs12,
    val credential: NSURLCredential,
)

private val iosCredentialCache = MutableStateFlow<Map<String, CachedIosCredential>>(emptyMap())

/**
 * Returns an [NSURLCredential] for [host]:[port] when a PKCS#12 client certificate is configured,
 * caching the parsed credential per endpoint until the underlying [ClientIdentityMaterial] changes.
 */
@OptIn(ExperimentalForeignApi::class)
fun ClientCertificateStore.credentialFor(host: String, port: Int): NSURLCredential? {
    val effectivePort = port.takeIf { it > 0 } ?: DEFAULT_HTTPS_PORT
    val endpoint = CertificateTrustRegistry.endpointKey(host, effectivePort)
    val material = materialForEndpoint(endpoint) as? ClientIdentityMaterial.Pkcs12
    if (material == null) {
        iosCredentialCache.update { it - endpoint }
        return null
    }
    iosCredentialCache.value[endpoint]?.takeIf { it.material === material }?.let { return it.credential }
    val created = librechat_make_client_credential(material.bytes.toNSData(), material.password) ?: return null
    iosCredentialCache.update { it + (endpoint to CachedIosCredential(material, created)) }
    return created
}

private const val STATUS_OK = 0
private const val STATUS_WRONG_PASSWORD = 1
private const val STATUS_NO_IDENTITY = 2
private const val STATUS_UNSUPPORTED_ENCRYPTION = 4
private const val DEFAULT_HTTPS_PORT = 443
