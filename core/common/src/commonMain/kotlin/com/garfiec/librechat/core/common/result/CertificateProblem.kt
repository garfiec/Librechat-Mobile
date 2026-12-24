package com.garfiec.librechat.core.common.result

/** Why the server's certificate was rejected, when the platform says. */
enum class CertificateProblem {
    /** No authority this device trusts issued it: self-signed, or from a private CA. */
    Untrusted,

    /** Past its end date. */
    Expired,

    /** Before its start date, which usually means this device's clock is wrong. */
    NotYetValid,

    /** Valid, but issued for another host name. */
    WrongHost,

    /**
     * A certificate authority not built into the OS now vouches for the server, where another
     * did on the last good connection: what a workplace proxy or a security app does. A warning:
     * the user may accept the new authority.
     */
    AuthorityChanged,

    /**
     * The server no longer presents what the user trusted for it: its certificate is not one they
     * trusted in the app, or its authority changed while they chose to block any change.
     */
    IdentityChanged,

    /** The server requires a client certificate (mTLS) and none was presented. */
    ClientCertificateRequired,

    /** The server rejected the client certificate presented for mTLS. */
    ClientCertificateRejected,
}

/**
 * A rejected server certificate, with the reason when the platform gave one. Its name contains
 * "Certificate", so [classifyFailure] reads it as [FailureKind.Tls].
 */
class CertificateRejectedException(
    val problem: CertificateProblem?,
    cause: Throwable? = null,
) : Exception("Server certificate rejected", cause)

/**
 * The [CertificateProblem] behind this failure, or null when it isn't a certificate failure or the
 * platform didn't say which. Walks the whole cause chain, by type name as [classifyFailure] does:
 * Android reports an expired certificate as a `CertPathValidatorException` whose cause is the
 * `CertificateExpiredException`, so a date found anywhere wins over the path failure above it.
 */
fun Throwable.certificateProblem(): CertificateProblem? {
    var current: Throwable? = this
    var found: CertificateProblem? = null
    repeat(CHAIN_LIMIT) {
        val error = current ?: return found
        val problem = when {
            error is CertificateRejectedException -> error.problem
            else -> {
                val name = error::class.simpleName.orEmpty()
                when {
                    name.contains("CertificateExpired") -> CertificateProblem.Expired
                    name.contains("CertificateNotYetValid") -> CertificateProblem.NotYetValid
                    name.contains("SSLPeerUnverified") -> CertificateProblem.WrongHost
                    name.contains("AuthorityChanged") -> CertificateProblem.AuthorityChanged
                    name.contains("IdentityChanged") -> CertificateProblem.IdentityChanged
                    name.contains("CertPathValidator") -> CertificateProblem.Untrusted
                    else -> null
                }
            }
        }
        if (problem == CertificateProblem.Expired || problem == CertificateProblem.NotYetValid) return problem
        if (found == null) found = problem
        current = error.cause?.takeIf { it !== error }
    }
    return found
}

/** The safe, user-facing text for a certificate failure, naming [problem] when known. */
fun certificateFailureMessage(problem: CertificateProblem?): String = when (problem) {
    CertificateProblem.Untrusted -> FailureMessages.TLS_UNTRUSTED
    CertificateProblem.Expired -> FailureMessages.TLS_EXPIRED
    CertificateProblem.NotYetValid -> FailureMessages.TLS_NOT_YET_VALID
    CertificateProblem.WrongHost -> FailureMessages.TLS_WRONG_HOST
    CertificateProblem.AuthorityChanged -> FailureMessages.TLS_AUTHORITY_CHANGED
    CertificateProblem.IdentityChanged -> FailureMessages.TLS_IDENTITY_CHANGED
    CertificateProblem.ClientCertificateRequired -> FailureMessages.TLS_CLIENT_CERT_REQUIRED
    CertificateProblem.ClientCertificateRejected -> FailureMessages.TLS_CLIENT_CERT_REJECTED
    null -> FailureMessages.TLS
}

private const val CHAIN_LIMIT = 8
