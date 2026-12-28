package com.garfiec.librechat.feature.auth.screen

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.ui.certificates.ClientCertificateActions
import com.garfiec.librechat.core.ui.certificates.TrustChoice

@Immutable
data class ServerUrlActions(
    val onUrlChange: (String) -> Unit = {},
    val onConnect: () -> Unit = {},
    val onConfirmHttp: () -> Unit = {},
    val onDismissHttpWarning: () -> Unit = {},
    val onToggleAdvanced: () -> Unit = {},
    val onHeaderNameChange: (Int, String) -> Unit = { _, _ -> },
    val onHeaderValueChange: (Int, String) -> Unit = { _, _ -> },
    val onAddHeader: () -> Unit = {},
    val onRemoveHeader: (Int) -> Unit = {},
    val onSelectKnownServer: (String) -> Unit = {},
    /** Connects to the other address a rejected certificate names. */
    val onConnectInstead: (String) -> Unit = {},
    /** Trusts one certificate of the rejected chain for this server, then connects. */
    val onTrustCertificate: (TrustChoice) -> Unit = {},
    /** Trusts what a picked certificate file holds (null: it couldn't be read), then connects. */
    val onCertificateFile: (ByteArray?) -> Unit = {},
    /** Accepts the certificate authority that now vouches for this server, then connects. */
    val onAcceptCertificateChange: () -> Unit = {},
    /** Configures or removes an mTLS client certificate for the typed server. */
    val clientCertificate: ClientCertificateActions? = null,
    val onGateClientIdChange: (String) -> Unit = {},
    val onSignInToGate: () -> Unit = {},
    val onOpenGatePage: () -> Unit = {},
    val onDismissGatePage: () -> Unit = {},
)
