package com.garfiec.librechat.core.ui.certificates

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.ClientCertificate
import com.garfiec.librechat.core.model.server.EndpointCertificates
import com.garfiec.librechat.core.model.server.TrustKind
import com.garfiec.librechat.core.model.server.TrustedCertificate
import com.garfiec.librechat.core.model.server.WatchedServer

/** What [CertificateDetailsSheet] shows for one server endpoint. */
@Immutable
data class CertificateDetails(
    /** `host:port`, as the trust store keys it. */
    val endpoint: String,
    /** The endpoint as a person reads it: the host, with the port unless it's 443. */
    val endpointLabel: String,
    val status: CertificateStatus,
    /** The chain to describe, leaf first: the rejected one while failing, else the last good one. */
    val chain: List<CertificateSummary>,
    /** When the last good connection was seen, shown only while the endpoint is failing. */
    val lastGoodAtMillis: Long?,
    /** How the user may trust the rejected chain in the app; empty unless its issuer is unknown. */
    val trustChoices: List<TrustChoice> = emptyList(),
    /** Whether the user trusted a certificate for this endpoint in the app. */
    val trustedInApp: Boolean = false,
    /** The authority that vouched on the last good connection, shown while it's refused as changed. */
    val previousAuthority: String? = null,
    /** The refusal is a changed authority the user may accept as expected. */
    val canAcceptChange: Boolean = false,
    /** The user chose to refuse any change of this server's authority instead of being asked. */
    val blockOnChange: Boolean = false,
    /** Client certificate configured for mTLS on this endpoint, if any. */
    val clientCertificate: ClientCertificate? = null,
) {
    val leaf: CertificateSummary? get() = chain.firstOrNull()
}

@Immutable
sealed interface CertificateStatus {
    /** The latest connection failed on the certificate, for [problem] when the platform said. */
    data class Rejected(val problem: CertificateProblem?) : CertificateStatus

    /** Trusted through a certificate the user added in this app, named [name] when known. */
    data class TrustedInApp(val name: String?) : CertificateStatus

    /** Trusted through an authority the user installed on this device (Android). */
    data object TrustedByUserAuthority : CertificateStatus

    data object Trusted : CertificateStatus

    /** Nothing seen yet for this endpoint. */
    data object Unknown : CertificateStatus
}

/** One way to trust a rejected chain: [kind] of trust in the certificate with [sha256], named [name]. */
@Immutable
data class TrustChoice(val kind: TrustKind, val sha256: String, val name: String?)

/**
 * Maps what the app knows of [endpoint] (`host:port`) to the sheet's view data. [trusted] is what
 * the user trusted for it in the app, null where the caller doesn't track it. Once that trust is
 * taken away, a last good connection made under it says nothing any more.
 */
fun certificateDetails(
    endpoint: String,
    certificates: EndpointCertificates?,
    trusted: List<TrustedCertificate>? = null,
    watched: WatchedServer? = null,
    clientCertificate: ClientCertificate? = null,
): CertificateDetails {
    val failure = certificates?.failure
    val lastGood = certificates?.lastGood
    val status = when {
        failure != null -> CertificateStatus.Rejected(failure.problem)
        lastGood == null && !trusted.isNullOrEmpty() -> CertificateStatus.TrustedInApp(trusted.first().summary.subject)
        lastGood == null -> CertificateStatus.Unknown
        lastGood.authority == CertificateAuthority.AddedInApp && trusted?.isEmpty() == true -> CertificateStatus.Unknown
        lastGood.authority == CertificateAuthority.AddedInApp -> CertificateStatus.TrustedInApp(trusted?.firstOrNull()?.summary?.subject)
        lastGood.authority == CertificateAuthority.UserInstalled -> CertificateStatus.TrustedByUserAuthority
        else -> CertificateStatus.Trusted
    }
    val chain = failure?.presented?.ifEmpty { null } ?: lastGood?.chain.orEmpty()
    val changed = failure?.problem == CertificateProblem.AuthorityChanged || failure?.problem == CertificateProblem.IdentityChanged
    // A server trusted in the app that now presents something else is reviewed like an unknown one.
    val reviewable = failure?.problem == CertificateProblem.Untrusted ||
        (failure?.problem == CertificateProblem.IdentityChanged && !trusted.isNullOrEmpty())
    val trustChoices = if (reviewable) trustChoices(chain) else emptyList()
    return CertificateDetails(
        endpoint = endpoint,
        endpointLabel = endpoint.removeSuffix(":443"),
        status = status,
        chain = chain,
        lastGoodAtMillis = lastGood?.seenAtMillis?.takeIf { failure != null },
        trustChoices = trustChoices,
        trustedInApp = !trusted.isNullOrEmpty(),
        previousAuthority = watched?.rootName.takeIf { changed },
        canAcceptChange = changed && trustChoices.isEmpty(),
        blockOnChange = watched?.blockOnChange == true,
        clientCertificate = clientCertificate,
    )
}

/**
 * The topmost authority in the chain the server sent (renewals keep working), then exactly its
 * certificate. Expired, wrong-name and not-yet-valid certificates get none: no trust fixes those.
 */
private fun trustChoices(chain: List<CertificateSummary>): List<TrustChoice> {
    val leaf = chain.firstOrNull() ?: return emptyList()
    val authority = chain.drop(1).lastOrNull { it.isAuthority }
    return listOfNotNull(
        authority?.let { TrustChoice(TrustKind.Authority, it.sha256, it.subject) },
        TrustChoice(TrustKind.Exact, leaf.sha256, leaf.subject),
    )
}

/** A SHA-256 hex string as colon-separated byte pairs, the way certificate viewers show it. */
fun groupedFingerprint(hex: String): String = hex.uppercase().chunked(2).joinToString(":")
