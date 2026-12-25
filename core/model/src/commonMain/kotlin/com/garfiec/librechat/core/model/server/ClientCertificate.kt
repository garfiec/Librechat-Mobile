package com.garfiec.librechat.core.model.server

import kotlinx.serialization.Serializable

/** Where a server's mTLS client certificate comes from. */
@Serializable
enum class ClientCertificateSource {
    /** Imported from a PKCS#12 (.p12 / .pfx) file into the app's encrypted store. */
    Pkcs12,

    /** Selected from Android's system credential storage (KeyChain), referenced by alias only. */
    SystemKeyChain,
}

/**
 * Metadata for a client certificate configured for one server ([endpoint], `host:port`), used for
 * mutual TLS (mTLS). Holds no private key or passphrase: those stay in encrypted storage (for
 * [ClientCertificateSource.Pkcs12]) or the OS KeyChain (for [ClientCertificateSource.SystemKeyChain]).
 */
@Serializable
data class ClientCertificate(
    /** `host:port`, lower-case. */
    val endpoint: String,
    val source: ClientCertificateSource,
    /** Android KeyChain alias when [source] is [ClientCertificateSource.SystemKeyChain]; null otherwise. */
    val alias: String? = null,
    val summary: CertificateSummary,
    val addedAtMillis: Long,
)

/** Why importing or selecting a client certificate failed. */
enum class ClientCertificateImportError {
    /** File wasn't valid PKCS#12 or couldn't be read. */
    InvalidFile,

    /** Passphrase didn't unlock the PKCS#12 file. */
    WrongPassword,

    /** This OS version has no cipher for how the PKCS#12 file is encrypted. */
    UnsupportedEncryption,

    /** File opened, or alias selected, without a usable private key and X.509 certificate. */
    NoIdentity,

    /** File exceeded the safe size limit. */
    FileTooLarge,

    /** The device credential store denied or lost access to the selected alias. */
    KeyChainUnavailable,

    /** The device picker closed without a choice: cancelled, or no certificate is installed. */
    NoneChosen,
}
