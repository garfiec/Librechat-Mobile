package com.garfiec.librechat.core.network.client

import java.security.cert.CertPathValidatorException

internal actual fun certificatesCarriedBy(failure: Throwable): List<ByteArray>? {
    var current: Throwable? = failure
    repeat(CHAIN_LIMIT) {
        val error = current ?: return null
        if (error is CertificateChangeException) return error.chain.mapNotNull { runCatching { it.encoded }.getOrNull() }
        if (error is CertPathValidatorException) {
            return error.certPath?.certificates?.mapNotNull { runCatching { it.encoded }.getOrNull() }?.takeIf { it.isNotEmpty() }
        }
        current = error.cause?.takeIf { it !== error }
    }
    return null
}

private const val CHAIN_LIMIT = 8
