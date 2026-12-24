package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.ui.certificates.CertificateDetailsSheet
import com.garfiec.librechat.core.ui.certificates.CertificateStatus
import com.garfiec.librechat.core.ui.certificates.CertificateTrustActions
import com.garfiec.librechat.core.ui.certificates.ClientCertificateActions
import com.garfiec.librechat.core.ui.certificates.rememberCertificateFilePicker
import com.garfiec.librechat.core.ui.certificates.statusLabel
import com.garfiec.librechat.core.ui.components.adaptiveSection
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.resources.server_certificates_change_warning
import com.garfiec.librechat.feature.settings.resources.server_certificates_change_warning_hint
import com.garfiec.librechat.feature.settings.resources.server_certificates_cleartext
import com.garfiec.librechat.feature.settings.resources.server_certificates_with_client_cert
import com.garfiec.librechat.feature.settings.viewmodel.ServerCertificatesUiState
import org.jetbrains.compose.resources.stringResource

/**
 * Every saved server and how its certificate is trusted; a row opens the certificate's details,
 * where a certificate file can be trusted for it ([onUseFile]), trust added in the app taken away,
 * any change of its authority blocked ([onBlockChange]), or an mTLS client certificate configured.
 * Above them, the switch that warns when a server's authority changes.
 */
@Composable
fun ServerCertificatesContent(
    uiState: ServerCertificatesUiState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    onUseFile: (endpoint: String, bytes: ByteArray?) -> Unit = { _, _ -> },
    onStopTrusting: (endpoint: String) -> Unit = {},
    onBlockChange: (endpoint: String, block: Boolean) -> Unit = { _, _ -> },
    onWarnOnAuthorityChange: (Boolean) -> Unit = {},
    onImportClientCertificate:
    suspend (endpoint: String, bytes: ByteArray, password: String) -> ClientCertificateImportError? =
        { _, _, _ -> null },
    onSelectSystemClientCertificate:
    suspend (endpoint: String, alias: String) -> ClientCertificateImportError? =
        { _, _ -> null },
    onRemoveClientCertificate: (endpoint: String) -> Unit = {},
) {
    var openLabel by rememberSaveable { mutableStateOf<String?>(null) }
    val open = uiState.servers.firstOrNull { it.label == openLabel }?.details
    val currentOpen by rememberUpdatedState(open)
    val pickFile = rememberCertificateFilePicker { bytes -> currentOpen?.let { onUseFile(it.endpoint, bytes) } }
    SettingsListPage(contentPadding = contentPadding, modifier = modifier) {
        item(key = "top_gap") { Spacer(modifier = Modifier.height(16.dp)) }
        adaptiveSection {
            row(key = "change_warning") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.server_certificates_change_warning),
                    description = stringResource(Res.string.server_certificates_change_warning_hint),
                    checked = uiState.warnOnAuthorityChange,
                    onCheckedChange = onWarnOnAuthorityChange,
                    icon = Icons.Outlined.Visibility,
                    showDivider = false,
                    modifier = Modifier.testTag("server_certificates_change_warning"),
                )
            }
        }
        item(key = "servers_gap") { Spacer(modifier = Modifier.height(16.dp)) }
        adaptiveSection {
            uiState.servers.forEach { server ->
                row(key = server.label) {
                    val details = server.details
                    val summary = when {
                        details == null -> stringResource(Res.string.server_certificates_cleartext)
                        details.clientCertificate != null -> stringResource(
                            Res.string.server_certificates_with_client_cert,
                            stringResource(details.status.statusLabel()),
                        )
                        else -> stringResource(details.status.statusLabel())
                    }
                    SettingsRow(
                        title = server.label,
                        summary = summary,
                        icon = when {
                            details == null -> Icons.Outlined.LockOpen
                            details.status is CertificateStatus.Rejected -> Icons.Outlined.WarningAmber
                            else -> Icons.Outlined.Lock
                        },
                        tileTint = if (details?.status is CertificateStatus.Rejected) SettingsTileTint.ERROR else SettingsTileTint.NEUTRAL,
                        onClick = details?.let { { openLabel = server.label } },
                    )
                }
            }
        }
    }
    open?.let { details ->
        CertificateDetailsSheet(
            details,
            onDismiss = { openLabel = null },
            actions = CertificateTrustActions(
                onUseFile = pickFile,
                onStopTrusting = { onStopTrusting(details.endpoint) },
                onBlockChange = { block -> onBlockChange(details.endpoint, block) },
                fileUnreadable = uiState.unreadableFileFor == details.endpoint,
                clientCertificate = ClientCertificateActions(
                    onImportPkcs12 = { bytes, password -> onImportClientCertificate(details.endpoint, bytes, password) },
                    onSelectSystemAlias = { alias -> onSelectSystemClientCertificate(details.endpoint, alias) },
                    onRemove = { onRemoveClientCertificate(details.endpoint) },
                ),
            ),
        )
    }
}
