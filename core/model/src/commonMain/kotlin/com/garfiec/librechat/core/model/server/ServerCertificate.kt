package com.garfiec.librechat.core.model.server

import com.garfiec.librechat.core.common.result.CertificateProblem
import kotlinx.serialization.Serializable

/** Which kind of certificate authority vouched for a server's TLS certificate. */
@Serializable
enum class CertificateAuthority {
    /** One the OS ships with. */
    System,

    /** One installed on the device by the user or by device management. Android only can tell. */
    UserInstalled,

    /** One the user trusted in this app, for this server only. */
    AddedInApp,
}

/** The parts of one X.509 certificate a person can check. */
@Serializable
data class CertificateSummary(
    /** The subject's common name, or its whole name when it has none. */
    val subject: String?,
    /** The DNS names and IP addresses it is issued for. */
    val names: List<String>,
    val issuer: String?,
    val notBeforeMillis: Long,
    val notAfterMillis: Long,
    /** SHA-256 of the DER encoding, upper-case hex without separators. */
    val sha256: String,
    val isAuthority: Boolean,
    /** SHA-256 of its subject public key info, upper-case hex; empty when unknown. */
    val keySha256: String = "",
)

/** A TLS endpoint's certificate chain as last presented, leaf first. */
@Serializable
data class ServerCertificate(
    /** `host:port`, lower-case. */
    val endpoint: String,
    val chain: List<CertificateSummary>,
    /** Null where the platform can't tell (iOS), or the chain wasn't validated. */
    val authority: CertificateAuthority? = null,
    val seenAtMillis: Long,
)

/** What the app knows about a TLS endpoint: its last good certificate, and a current failure. */
data class EndpointCertificates(
    val endpoint: String,
    val lastGood: ServerCertificate?,
    val failure: CertificateFailure?,
)

/** The last connection to an endpoint failed on its certificate. */
data class CertificateFailure(
    val problem: CertificateProblem?,
    /** What the server presented, leaf first, when the platform exposed it. */
    val presented: List<CertificateSummary>,
)

/** How a certificate the user added in the app vouches for its server. */
@Serializable
enum class TrustKind {
    /** A certificate authority: any certificate it issues for the server's name is accepted. */
    Authority,

    /** Exactly this server certificate; a different one is asked about again. */
    Exact,
}

/** A certificate the user trusted for one server ([endpoint], `host:port`) in this app. */
@Serializable
data class TrustedCertificate(
    val endpoint: String,
    val kind: TrustKind,
    /** The DER encoding, base64. */
    val der: String,
    val summary: CertificateSummary,
    val addedAtMillis: Long,
)

/**
 * What the app remembers of one server's certificate authority (`ServerTrustStore`), to notice when
 * a different one starts vouching for it.
 */
@Serializable
data class WatchedServer(
    /** `host:port`, lower-case. */
    val endpoint: String,
    /** [CertificateSummary.keySha256] of the root that vouched on the last good connection; null until one is seen. */
    val rootKey: String? = null,
    val rootName: String? = null,
    /** How that root was trusted; null where the platform can't tell (iOS). */
    val rootAuthority: CertificateAuthority? = null,
    /** Refuse any change of authority instead of asking. */
    val blockOnChange: Boolean = false,
)
