package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.config.BuildInfo
import com.garfiec.librechat.core.ui.certificates.CertificateDetailsSheet
import com.garfiec.librechat.core.ui.certificates.statusLabel
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.adaptiveSection
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.resources.cert_details_title
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.DataSettingsUiState
import com.garfiec.librechat.feature.settings.viewmodel.GeneralSettingsUiState
import com.garfiec.librechat.feature.settings.viewmodel.UpdateCheckUiState
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as UiRes

/** Settings › About's page: the builds, troubleshooting rows and updates; Copy diagnostics confirms on [snackbarHostState]. */
@Composable
fun AboutSettingsContent(
    uiState: GeneralSettingsUiState,
    updateState: UpdateCheckUiState,
    data: DataSettingsUiState,
    releaseNotesAvailable: Boolean,
    updatesSupported: Boolean,
    onNavigateToWhatsNew: () -> Unit,
    onNavigateToReleaseNotes: () -> Unit,
    onNavigateToReportProblem: () -> Unit,
    onExportLogs: () -> Unit,
    onClearLogs: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onAutoCheckEnabledChange: (Boolean) -> Unit,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    var showClearLogsDialog by remember { mutableStateOf(false) }
    var showCertificate by rememberSaveable { mutableStateOf(false) }
    val clipboard = rememberClipboardWriter()
    val scope = rememberCoroutineScope()
    val copiedMsg = stringResource(Res.string.copied_to_clipboard)
    val diagnosticsLabel = stringResource(Res.string.about_copy_diagnostics)

    SettingsListPage(contentPadding = contentPadding, modifier = modifier) {
        item(key = "about_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_about))
        }
        adaptiveSection {
            row(key = "about_info") {
                AboutInfo(
                    serverUrl = uiState.serverUrl,
                    appVersion = uiState.appVersion,
                    serverVersion = uiState.serverVersion,
                )
            }
            if (hasServerDetails(uiState.gitSha, uiState.serverTrustedViaUserCa, uiState.buildInfo)) {
                row(key = "server_details") {
                    ServerDetails(
                        gitSha = uiState.gitSha,
                        serverTrustedViaUserCa = uiState.serverTrustedViaUserCa,
                        buildInfo = uiState.buildInfo,
                    )
                }
            }
            uiState.serverCertificate?.let { certificate ->
                row(key = "server_certificate") {
                    SettingsRow(
                        icon = Icons.Outlined.Lock,
                        title = stringResource(UiRes.string.cert_details_title),
                        summary = stringResource(certificate.status.statusLabel()),
                        onClick = { showCertificate = true },
                    )
                }
            }
            row(key = "copy_diagnostics") {
                SettingsRow(
                    icon = Icons.Default.ContentCopy,
                    title = diagnosticsLabel,
                    summary = stringResource(Res.string.about_copy_diagnostics_desc),
                    onClick = {
                        clipboard.copy(uiState.diagnostics, diagnosticsLabel)
                        scope.launch { snackbarHostState.showSnackbar(copiedMsg) }
                    },
                    showChevron = false,
                )
            }
            row(key = "privacy_policy") {
                val uriHandler = LocalUriHandler.current
                SettingsRow(
                    icon = Icons.Default.PrivacyTip,
                    title = stringResource(Res.string.privacy_policy_title),
                    summary = stringResource(Res.string.privacy_policy_desc),
                    // Android throws when no browser is installed (de-Googled ROMs, work profiles).
                    onClick = { runCatching { uriHandler.openUri(PRIVACY_POLICY_URL) } },
                )
            }
        }

        item(key = "troubleshooting_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_troubleshooting))
        }
        adaptiveSection {
            row(key = "report_problem") {
                SettingsRow(
                    icon = Icons.Default.BugReport,
                    tileTint = SettingsTileTint.PRIMARY,
                    title = stringResource(Res.string.report_problem_title),
                    summary = stringResource(Res.string.report_problem_row_summary),
                    onClick = onNavigateToReportProblem,
                )
            }
            row(key = "export_logs") {
                SettingsRow(
                    title = stringResource(Res.string.export_diagnostic_logs),
                    summary = when {
                        data.isLogsExporting -> stringResource(Res.string.exporting_logs)
                        data.logsBufferBytes > 0 -> formatBytes(data.logsBufferBytes)
                        else -> null
                    },
                    onClick = onExportLogs,
                    enabled = !data.isLogsExporting,
                    showChevron = false,
                )
            }
            row(key = "clear_logs") {
                SettingsRow(
                    title = stringResource(Res.string.clear_diagnostic_logs),
                    summary = if (data.isLogsClearing) stringResource(Res.string.clearing_logs) else null,
                    onClick = { showClearLogsDialog = true },
                    enabled = !data.isLogsClearing,
                    destructive = true,
                )
            }
        }

        if (releaseNotesAvailable || updatesSupported) {
            item(key = "updates_header") {
                AdaptiveSectionHeader(stringResource(Res.string.section_updates))
            }
        }
        adaptiveSection {
            if (releaseNotesAvailable) {
                row(key = "release_notes") {
                    SettingsRow(
                        icon = Icons.Default.Description,
                        title = stringResource(Res.string.release_notes_title),
                        summary = stringResource(Res.string.release_notes_desc, uiState.appVersion),
                        onClick = onNavigateToReleaseNotes,
                    )
                }
            }
            if (updatesSupported) {
                row(key = "update_check") {
                    UpdateCheckRow(
                        state = updateState.checkState,
                        onCheck = onCheckForUpdate,
                        onOpenWhatsNew = onNavigateToWhatsNew,
                    )
                }
                row(key = "update_auto_check") {
                    UpdateAutoCheckToggle(
                        enabled = updateState.autoCheckEnabled,
                        onEnabledChange = onAutoCheckEnabledChange,
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(32.dp)) }
    }

    val certificate = uiState.serverCertificate
    if (showCertificate && certificate != null) {
        CertificateDetailsSheet(certificate, onDismiss = { showCertificate = false })
    }
    if (showClearLogsDialog) {
        ConfirmDialog(
            title = Res.string.dialog_title_clear_logs,
            message = Res.string.dialog_clear_logs_message,
            confirmLabel = Res.string.clear_all,
            destructive = true,
            onConfirm = onClearLogs,
            onDismiss = { showClearLogsDialog = false },
        )
    }
}

@Composable
internal fun AboutInfo(
    serverUrl: String,
    appVersion: String,
    serverVersion: String?,
) {
    Column {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            AboutRow(stringResource(Res.string.app_version_label), appVersion)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(Res.string.server_label),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = serverUrl.ifBlank { stringResource(Res.string.server_not_configured) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            // Resolved LibreChat server version. Always shown — "Unknown" when it can't be
            // determined (LibreChat has no version endpoint; we infer it from the build commit).
            Spacer(modifier = Modifier.height(8.dp))
            AboutRow(
                label = stringResource(Res.string.server_version_label),
                value = serverVersion ?: stringResource(Res.string.server_version_unknown),
            )
        }
        AdaptiveDivider(modifier = Modifier.padding(top = 8.dp))
    }
}

internal fun hasServerDetails(gitSha: String, serverTrustedViaUserCa: Boolean, buildInfo: BuildInfo?): Boolean =
    gitSha.isNotBlank() || serverTrustedViaUserCa || buildInfo?.let {
        !(it.commitShort ?: it.commit).isNullOrBlank() || !it.branch.isNullOrBlank() || !it.buildDate.isNullOrBlank()
    } == true

/** About: the app's build, the server's build metadata (v0.8.6) and how its certificate is trusted. */
@Composable
internal fun ServerDetails(
    gitSha: String,
    serverTrustedViaUserCa: Boolean,
    buildInfo: BuildInfo?,
) {
    Column {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (gitSha.isNotBlank()) AboutRow(stringResource(Res.string.app_build_label), gitSha)
            val commit = buildInfo?.commitShort ?: buildInfo?.commit
            if (!commit.isNullOrBlank()) AboutRow(stringResource(Res.string.server_build_commit_label), commit)
            buildInfo?.branch?.takeIf { it.isNotBlank() }?.let { branch ->
                AboutRow(stringResource(Res.string.server_build_branch_label), branch)
            }
            buildInfo?.buildDate?.takeIf { it.isNotBlank() }?.let { buildDate ->
                AboutRow(stringResource(Res.string.server_build_date_label), buildDate)
            }
            if (serverTrustedViaUserCa) {
                Text(
                    text = stringResource(Res.string.server_user_ca_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        AdaptiveDivider(modifier = Modifier.padding(top = 8.dp))
    }
}

/**
 * A label with its value on the trailing edge, or on the line below when a translation leaves them
 * too little room side by side: a version or a commit is no use cut short.
 */
@Composable
private fun AboutRow(label: String, value: String) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            // Counted when the pair is fitted on one line, so the two never run together.
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * The published policy (docs/PRIVACY.md). Google Play and the App Store both require an in-app link;
 * it is shown on every channel. Installed builds keep this URL for good, so moving the file needs a
 * stub left at this path, plus the Play Console entry and PRIVACY.md section 16.
 */
private const val PRIVACY_POLICY_URL = "https://github.com/garfiec/Librechat-Mobile/blob/develop/docs/PRIVACY.md"
