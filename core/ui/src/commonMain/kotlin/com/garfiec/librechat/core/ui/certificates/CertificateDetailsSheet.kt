package com.garfiec.librechat.core.ui.certificates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.CertificateSummary
import com.garfiec.librechat.core.model.server.TrustKind
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveRadioButton
import com.garfiec.librechat.core.ui.components.AdaptiveSwitch
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.cert_accept_authority
import com.garfiec.librechat.core.ui.resources.cert_accept_identity
import com.garfiec.librechat.core.ui.resources.cert_block_change
import com.garfiec.librechat.core.ui.resources.cert_block_change_hint
import com.garfiec.librechat.core.ui.resources.cert_chain
import com.garfiec.librechat.core.ui.resources.cert_chain_authority
import com.garfiec.librechat.core.ui.resources.cert_copy_fingerprint
import com.garfiec.librechat.core.ui.resources.cert_details_title
import com.garfiec.librechat.core.ui.resources.cert_file_unreadable
import com.garfiec.librechat.core.ui.resources.cert_fingerprint
import com.garfiec.librechat.core.ui.resources.cert_issued_by
import com.garfiec.librechat.core.ui.resources.cert_issued_to
import com.garfiec.librechat.core.ui.resources.cert_last_good
import com.garfiec.librechat.core.ui.resources.cert_none
import com.garfiec.librechat.core.ui.resources.cert_previous_authority
import com.garfiec.librechat.core.ui.resources.cert_review_hint
import com.garfiec.librechat.core.ui.resources.cert_review_title
import com.garfiec.librechat.core.ui.resources.cert_status_added
import com.garfiec.librechat.core.ui.resources.cert_status_added_named
import com.garfiec.librechat.core.ui.resources.cert_status_authority_changed
import com.garfiec.librechat.core.ui.resources.cert_status_client_rejected
import com.garfiec.librechat.core.ui.resources.cert_status_client_required
import com.garfiec.librechat.core.ui.resources.cert_status_expired
import com.garfiec.librechat.core.ui.resources.cert_status_identity_changed
import com.garfiec.librechat.core.ui.resources.cert_status_not_yet_valid
import com.garfiec.librechat.core.ui.resources.cert_status_rejected
import com.garfiec.librechat.core.ui.resources.cert_status_trusted
import com.garfiec.librechat.core.ui.resources.cert_status_unknown
import com.garfiec.librechat.core.ui.resources.cert_status_untrusted
import com.garfiec.librechat.core.ui.resources.cert_status_user_authority
import com.garfiec.librechat.core.ui.resources.cert_status_wrong_host
import com.garfiec.librechat.core.ui.resources.cert_stop_trusting
import com.garfiec.librechat.core.ui.resources.cert_trust_and_connect
import com.garfiec.librechat.core.ui.resources.cert_trust_authority
import com.garfiec.librechat.core.ui.resources.cert_trust_authority_hint
import com.garfiec.librechat.core.ui.resources.cert_trust_exact
import com.garfiec.librechat.core.ui.resources.cert_trust_exact_hint
import com.garfiec.librechat.core.ui.resources.cert_use_file
import com.garfiec.librechat.core.ui.resources.cert_valid_for
import com.garfiec.librechat.core.ui.resources.cert_valid_from
import com.garfiec.librechat.core.ui.resources.cert_valid_until
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/**
 * What the user can do about a server's certificate from the sheet. Each action shows only when
 * given: [onTrust] while the sheet offers [CertificateDetails.trustChoices], [onStopTrusting] while
 * the user trusted a certificate for the server in the app, [onAcceptChange] while
 * [CertificateDetails.canAcceptChange], [onBlockChange] wherever it is given (the settings page),
 * and [clientCertificate] to configure or remove an mTLS client certificate for this server.
 */
@Immutable
class CertificateTrustActions(
    val onTrust: ((TrustChoice) -> Unit)? = null,
    val onUseFile: (() -> Unit)? = null,
    val onStopTrusting: (() -> Unit)? = null,
    val onAcceptChange: (() -> Unit)? = null,
    val onBlockChange: ((Boolean) -> Unit)? = null,
    /** The file picked through [onUseFile] held no certificate. */
    val fileUnreadable: Boolean = false,
    /** mTLS client certificate actions for this endpoint; null hides the section. */
    val clientCertificate: ClientCertificateActions? = null,
    /** Optional callback fired after a client certificate is imported or chosen from the sheet. */
    val onClientCertificateChanged: () -> Unit = {},
)

/** What the app knows of one server's certificate: trust status, the certificate, and its chain. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CertificateDetailsSheet(
    details: CertificateDetails,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    actions: CertificateTrustActions = NO_ACTIONS,
) {
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismiss,
        dragHandle = { LowProfileDragHandle() },
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column {
                Text(stringResource(Res.string.cert_details_title), style = MaterialTheme.typography.titleLarge)
                Text(
                    details.endpointLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            StatusLine(details.status)
            details.lastGoodAtMillis?.let { seenAt ->
                Text(
                    stringResource(
                        Res.string.cert_last_good,
                        LocalDateTimeFormat.current.formatAbsolute(Instant.fromEpochMilliseconds(seenAt)),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            details.previousAuthority?.let { previous ->
                Text(
                    stringResource(Res.string.cert_previous_authority, previous),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val leaf = details.leaf
            if (leaf == null) {
                Text(stringResource(Res.string.cert_none), style = MaterialTheme.typography.bodyMedium)
            } else {
                LeafFields(leaf, expired = details.status == CertificateStatus.Rejected(CertificateProblem.Expired))
                Fingerprint(leaf.sha256)
            }
            val onAcceptChange = actions.onAcceptChange
            if (onAcceptChange != null && details.canAcceptChange) {
                AdaptiveOutlinedButton(
                    onClick = onAcceptChange,
                    modifier = Modifier.fillMaxWidth().testTag("certificate_accept_change"),
                ) {
                    val identity = details.status == CertificateStatus.Rejected(CertificateProblem.IdentityChanged)
                    Text(stringResource(if (identity) Res.string.cert_accept_identity else Res.string.cert_accept_authority))
                }
            }
            val onTrust = actions.onTrust
            if (onTrust != null && details.trustChoices.isNotEmpty()) TrustReview(details.trustChoices, onTrust)
            actions.onUseFile?.let { onUseFile ->
                AdaptiveTextButton(onClick = onUseFile, modifier = Modifier.testTag("certificate_use_file")) {
                    Text(stringResource(Res.string.cert_use_file))
                }
            }
            if (actions.fileUnreadable) {
                Text(
                    stringResource(Res.string.cert_file_unreadable),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            val onStopTrusting = actions.onStopTrusting
            if (onStopTrusting != null && details.trustedInApp) {
                AdaptiveOutlinedButton(onClick = onStopTrusting, modifier = Modifier.testTag("certificate_stop_trusting")) {
                    Text(stringResource(Res.string.cert_stop_trusting))
                }
            }
            actions.onBlockChange?.let { onBlockChange -> BlockChangeRow(details.blockOnChange, onBlockChange) }
            actions.clientCertificate?.let { clientActions ->
                val (host, port) = splitEndpointHostPort(details.endpoint)
                AdaptiveDivider()
                ClientCertificateSection(
                    certificate = details.clientCertificate,
                    endpointHost = host,
                    endpointPort = port,
                    actions = clientActions,
                    onImportComplete = actions.onClientCertificateChanged,
                )
            }
            if (details.chain.size > 1) Chain(details.chain)
        }
    }
}

/** "Is this your server?": how much to trust the rejected chain, then trust and connect. */
@Composable
private fun TrustReview(choices: List<TrustChoice>, onTrust: (TrustChoice) -> Unit) {
    var selected by rememberSaveable(choices) { mutableIntStateOf(0) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.cert_review_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(Res.string.cert_review_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.selectableGroup()) {
            choices.forEachIndexed { index, choice ->
                val (title, hint) = when (choice.kind) {
                    TrustKind.Authority -> stringResource(Res.string.cert_trust_authority, choice.name.orEmpty()) to
                        stringResource(Res.string.cert_trust_authority_hint)
                    TrustKind.Exact -> stringResource(Res.string.cert_trust_exact) to stringResource(Res.string.cert_trust_exact_hint)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = selected == index, role = Role.RadioButton, onClick = { selected = index })
                        .padding(vertical = 8.dp)
                        .testTag("certificate_trust_${choice.kind.name.lowercase()}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AdaptiveRadioButton(selected = selected == index, onClick = null)
                    Column {
                        Text(title, style = MaterialTheme.typography.bodyLarge)
                        Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        AdaptiveButton(
            onClick = { onTrust(choices[selected.coerceIn(choices.indices)]) },
            modifier = Modifier.fillMaxWidth().testTag("certificate_trust_and_connect"),
        ) {
            Text(stringResource(Res.string.cert_trust_and_connect))
        }
    }
}

@Composable
private fun BlockChangeRow(blocked: Boolean, onBlockChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = blocked, role = Role.Switch, onValueChange = onBlockChange)
            .testTag("certificate_block_change"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.cert_block_change), style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(Res.string.cert_block_change_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AdaptiveSwitch(checked = blocked, onCheckedChange = null)
    }
}

@Composable
private fun StatusLine(status: CertificateStatus) {
    val rejected = status is CertificateStatus.Rejected
    val tint = if (rejected) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(
            imageVector = if (rejected) Icons.Outlined.WarningAmber else Icons.Outlined.Lock,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            if (status is CertificateStatus.TrustedInApp && status.name != null) {
                stringResource(Res.string.cert_status_added_named, status.name)
            } else {
                stringResource(status.statusLabel())
            },
            style = MaterialTheme.typography.bodyLarge,
            color = if (rejected) tint else Color.Unspecified,
        )
    }
}

/** The one-line wording of a certificate's trust status. */
fun CertificateStatus.statusLabel(): StringResource = when (this) {
    is CertificateStatus.Rejected -> when (problem) {
        CertificateProblem.Untrusted -> Res.string.cert_status_untrusted
        CertificateProblem.Expired -> Res.string.cert_status_expired
        CertificateProblem.NotYetValid -> Res.string.cert_status_not_yet_valid
        CertificateProblem.WrongHost -> Res.string.cert_status_wrong_host
        CertificateProblem.AuthorityChanged -> Res.string.cert_status_authority_changed
        CertificateProblem.IdentityChanged -> Res.string.cert_status_identity_changed
        CertificateProblem.ClientCertificateRequired -> Res.string.cert_status_client_required
        CertificateProblem.ClientCertificateRejected -> Res.string.cert_status_client_rejected
        null -> Res.string.cert_status_rejected
    }
    is CertificateStatus.TrustedInApp -> Res.string.cert_status_added
    CertificateStatus.TrustedByUserAuthority -> Res.string.cert_status_user_authority
    CertificateStatus.Trusted -> Res.string.cert_status_trusted
    CertificateStatus.Unknown -> Res.string.cert_status_unknown
}

@Composable
private fun LeafFields(leaf: CertificateSummary, expired: Boolean) {
    val format = LocalDateTimeFormat.current
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        leaf.subject?.let { Field(Res.string.cert_issued_to, it) }
        if (leaf.names.isNotEmpty()) Field(Res.string.cert_valid_for, leaf.names.joinToString("\n"))
        leaf.issuer?.let { Field(Res.string.cert_issued_by, it) }
        Field(Res.string.cert_valid_from, format.formatAbsolute(Instant.fromEpochMilliseconds(leaf.notBeforeMillis)))
        Field(
            Res.string.cert_valid_until,
            format.formatAbsolute(Instant.fromEpochMilliseconds(leaf.notAfterMillis)),
            color = if (expired) MaterialTheme.colorScheme.error else Color.Unspecified,
        )
    }
}

@Composable
private fun Field(label: StringResource, value: String, color: Color = Color.Unspecified) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = color)
    }
}

@Composable
private fun Fingerprint(sha256: String) {
    val clipboard = rememberClipboardWriter()
    val grouped = groupedFingerprint(sha256)
    val label = stringResource(Res.string.cert_fingerprint)
    Column(Modifier.fillMaxWidth()) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(grouped, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        AdaptiveTextButton(onClick = { clipboard.copy(grouped, label) }) {
            Text(stringResource(Res.string.cert_copy_fingerprint))
        }
    }
}

@Composable
private fun Chain(chain: List<CertificateSummary>) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(Res.string.cert_chain), style = MaterialTheme.typography.titleSmall)
        chain.forEachIndexed { index, certificate ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${index + 1}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    Text(
                        certificate.subject ?: groupedFingerprint(certificate.sha256).take(FINGERPRINT_PREFIX),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (certificate.isAuthority) {
                        Text(
                            stringResource(Res.string.cert_chain_authority),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

private const val FINGERPRINT_PREFIX = 23
private val NO_ACTIONS = CertificateTrustActions()
