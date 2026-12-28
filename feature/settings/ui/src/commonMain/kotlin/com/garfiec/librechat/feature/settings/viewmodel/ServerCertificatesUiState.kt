package com.garfiec.librechat.feature.settings.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.ui.certificates.CertificateDetails

/** Settings › Advanced › Server certificates: one row per saved server. */
@Immutable
data class ServerCertificatesUiState(
    val servers: List<ServerCertificateRow> = emptyList(),
    /** The endpoint whose picked certificate file held no certificate. */
    val unreadableFileFor: String? = null,
    /** Warn when a different, non-built-in authority starts vouching for a server. */
    val warnOnAuthorityChange: Boolean = true,
)

@Immutable
data class ServerCertificateRow(
    /** The server's address without its scheme. */
    val label: String,
    /** Null for an `http://` server, which has no certificate. */
    val details: CertificateDetails?,
    /** Unique in the list: an `http://` server and a certificate for its port share a [label]. */
    val key: String = label,
)
