package com.garfiec.librechat.core.ui.certificates

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.model.server.ClientCertificate
import com.garfiec.librechat.core.model.server.ClientCertificateImportError
import com.garfiec.librechat.core.model.server.ClientCertificateSource
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.SecretTextField
import com.garfiec.librechat.core.ui.components.SecureWindowEffect
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.datetime.LocalDateTimeFormat
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.cert_copy_fingerprint
import com.garfiec.librechat.core.ui.resources.cert_fingerprint
import com.garfiec.librechat.core.ui.resources.cert_issued_by
import com.garfiec.librechat.core.ui.resources.cert_valid_until
import com.garfiec.librechat.core.ui.resources.client_cert_choose_device
import com.garfiec.librechat.core.ui.resources.client_cert_error_invalid_file
import com.garfiec.librechat.core.ui.resources.client_cert_error_keychain
import com.garfiec.librechat.core.ui.resources.client_cert_error_no_identity
import com.garfiec.librechat.core.ui.resources.client_cert_error_none_chosen
import com.garfiec.librechat.core.ui.resources.client_cert_error_too_large
import com.garfiec.librechat.core.ui.resources.client_cert_error_unsupported_encryption
import com.garfiec.librechat.core.ui.resources.client_cert_error_wrong_password
import com.garfiec.librechat.core.ui.resources.client_cert_import_confirm
import com.garfiec.librechat.core.ui.resources.client_cert_import_file
import com.garfiec.librechat.core.ui.resources.client_cert_need_https_url
import com.garfiec.librechat.core.ui.resources.client_cert_password_hint
import com.garfiec.librechat.core.ui.resources.client_cert_password_label
import com.garfiec.librechat.core.ui.resources.client_cert_password_title
import com.garfiec.librechat.core.ui.resources.client_cert_remove
import com.garfiec.librechat.core.ui.resources.client_cert_section_hint
import com.garfiec.librechat.core.ui.resources.client_cert_section_title
import com.garfiec.librechat.core.ui.resources.client_cert_source_file
import com.garfiec.librechat.core.ui.resources.client_cert_source_keychain
import com.garfiec.librechat.core.ui.resources.pdf_password_cancel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Callbacks for configuring a server's mTLS client certificate.
 * [onImportPkcs12] returns null on success or the [ClientCertificateImportError] to show.
 * [onSelectSystemAlias] runs after the Android KeyChain picker returns an alias.
 */
@Immutable
class ClientCertificateActions(
    val onImportPkcs12: suspend (bytes: ByteArray, password: String) -> ClientCertificateImportError?,
    val onSelectSystemAlias: (suspend (alias: String) -> ClientCertificateImportError?)? = null,
    val onRemove: (() -> Unit)? = null,
)

/**
 * Reusable flow state for importing a PKCS#12 file (auto-trying an empty password before prompting)
 * and picking an Android system KeyChain alias. Shared by `ServerUrlContent`,
 * `CertificateDetailsSheet`, and `ServerCertificateBanner`.
 */
@Composable
fun rememberClientCertificateFlow(
    host: String?,
    port: Int,
    actions: ClientCertificateActions,
    onImportComplete: () -> Unit = {},
): ClientCertificateFlowState {
    val scope = rememberCoroutineScope()
    val currentActions by rememberUpdatedState(actions)
    val currentOnImportComplete by rememberUpdatedState(onImportComplete)
    var pendingPkcs12 by remember { mutableStateOf<ByteArray?>(null) }
    var dialogError by remember { mutableStateOf<ClientCertificateImportError?>(null) }
    var inlineError by remember { mutableStateOf<ClientCertificateImportError?>(null) }
    var busy by remember { mutableStateOf(false) }

    val pickFile = rememberCertificateFilePicker { bytes ->
        if (bytes == null) {
            inlineError = ClientCertificateImportError.InvalidFile
            return@rememberCertificateFilePicker
        }
        inlineError = null
        scope.launch {
            busy = true
            val result = try {
                currentActions.onImportPkcs12(bytes, "")
            } finally {
                busy = false
            }
            when (result) {
                null -> currentOnImportComplete()
                ClientCertificateImportError.WrongPassword -> {
                    dialogError = null
                    pendingPkcs12 = bytes
                }
                else -> inlineError = result
            }
        }
    }

    val pickSystem = currentActions.onSelectSystemAlias?.let { selectAlias ->
        val currentSelect by rememberUpdatedState(selectAlias)
        rememberSystemClientCertPicker(host = host, port = port) { alias ->
            if (alias == null) {
                // Android shows no dialog at all when nothing is installed.
                inlineError = ClientCertificateImportError.NoneChosen
                return@rememberSystemClientCertPicker
            }
            inlineError = null
            scope.launch {
                busy = true
                val result = try {
                    currentSelect(alias)
                } finally {
                    busy = false
                }
                if (result == null) currentOnImportComplete() else inlineError = result
            }
        }
    }

    pendingPkcs12?.let { bytes ->
        Pkcs12PasswordDialog(
            error = dialogError,
            busy = busy,
            onSubmit = { password ->
                scope.launch {
                    busy = true
                    val result = try {
                        currentActions.onImportPkcs12(bytes, password)
                    } finally {
                        busy = false
                    }
                    if (result == null) {
                        pendingPkcs12 = null
                        dialogError = null
                        currentOnImportComplete()
                    } else {
                        dialogError = result
                    }
                }
            },
            onDismiss = {
                pendingPkcs12 = null
                dialogError = null
            },
        )
    }

    return ClientCertificateFlowState(
        onPickFile = pickFile,
        onPickSystem = pickSystem,
        error = inlineError,
        busy = busy,
        clearError = { inlineError = null },
    )
}

@Immutable
class ClientCertificateFlowState(
    val onPickFile: (() -> Unit)?,
    val onPickSystem: (() -> Unit)?,
    val error: ClientCertificateImportError?,
    val busy: Boolean,
    val clearError: () -> Unit,
)

/**
 * Displays a server's configured mTLS client certificate (if any) and lets the user import a
 * `.p12`/`.pfx` file, pick from Android's KeyChain, replace, or remove it.
 */
@Composable
fun ClientCertificateSection(
    certificate: ClientCertificate?,
    endpointHost: String?,
    endpointPort: Int,
    actions: ClientCertificateActions,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showFingerprint: Boolean = true,
    onImportComplete: () -> Unit = {},
) {
    val flow = rememberClientCertificateFlow(
        host = endpointHost,
        port = endpointPort,
        actions = actions,
        onImportComplete = onImportComplete,
    )
    val canConfigure = enabled && !flow.busy && !endpointHost.isNullOrBlank()
    Column(
        modifier = modifier.fillMaxWidth().testTag("client_cert_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(Res.string.client_cert_section_title),
            style = MaterialTheme.typography.titleSmall,
        )
        if (certificate != null) {
            ClientCertificateCard(
                certificate = certificate,
                showFingerprint = showFingerprint,
                enabled = enabled && !flow.busy,
                onRemove = actions.onRemove?.let { remove ->
                    {
                        flow.clearError()
                        remove()
                    }
                },
            )
        } else {
            Text(
                text = stringResource(Res.string.client_cert_section_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            flow.onPickFile?.let { pickFile ->
                AdaptiveOutlinedButton(
                    onClick = pickFile,
                    enabled = canConfigure,
                    modifier = Modifier.testTag("client_cert_import_file"),
                ) {
                    Text(stringResource(Res.string.client_cert_import_file))
                }
            }
            flow.onPickSystem?.let { pickSystem ->
                AdaptiveOutlinedButton(
                    onClick = pickSystem,
                    enabled = canConfigure,
                    modifier = Modifier.testTag("client_cert_choose_device"),
                ) {
                    Text(stringResource(Res.string.client_cert_choose_device))
                }
            }
        }
        if (endpointHost.isNullOrBlank() && certificate == null) {
            Text(
                text = stringResource(Res.string.client_cert_need_https_url),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        flow.error?.let { error ->
            Text(
                text = stringResource(clientCertificateErrorRes(error)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("client_cert_error"),
            )
        }
    }
}

@Composable
private fun ClientCertificateCard(
    certificate: ClientCertificate,
    showFingerprint: Boolean,
    enabled: Boolean,
    onRemove: (() -> Unit)?,
) {
    val summary = certificate.summary
    val format = LocalDateTimeFormat.current
    val expired = summary.notAfterMillis < Clock.System.now().toEpochMilliseconds()
    val clipboard = rememberClipboardWriter()
    val fingerprintLabel = stringResource(Res.string.cert_fingerprint)

    AdaptiveCard(modifier = Modifier.fillMaxWidth().testTag("client_cert_card")) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Key,
                    contentDescription = null,
                    tint = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = summary.subject
                        ?: certificate.alias
                        ?: groupedFingerprint(summary.sha256).take(FINGERPRINT_PREFIX),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
            }
            val sourceText = when (certificate.source) {
                ClientCertificateSource.Pkcs12 -> stringResource(Res.string.client_cert_source_file)
                ClientCertificateSource.SystemKeyChain -> stringResource(Res.string.client_cert_source_keychain)
            }
            Text(
                text = sourceText,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            summary.issuer?.let { issuer ->
                Text(
                    text = "${stringResource(Res.string.cert_issued_by)}: $issuer",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = "${stringResource(Res.string.cert_valid_until)}: " +
                    format.formatAbsolute(Instant.fromEpochMilliseconds(summary.notAfterMillis)),
                style = MaterialTheme.typography.bodySmall,
                color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (showFingerprint) {
                AdaptiveDivider()
                val grouped = groupedFingerprint(summary.sha256)
                Text(
                    text = grouped,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AdaptiveTextButton(onClick = { clipboard.copy(grouped, fingerprintLabel) }) {
                        Text(stringResource(Res.string.cert_copy_fingerprint))
                    }
                    if (onRemove != null) {
                        AdaptiveTextButton(
                            onClick = onRemove,
                            enabled = enabled,
                            modifier = Modifier.testTag("client_cert_remove"),
                        ) {
                            Text(
                                text = stringResource(Res.string.client_cert_remove),
                                color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified,
                            )
                        }
                    }
                }
            } else if (onRemove != null) {
                AdaptiveTextButton(
                    onClick = onRemove,
                    enabled = enabled,
                    modifier = Modifier.testTag("client_cert_remove"),
                ) {
                    Text(
                        text = stringResource(Res.string.client_cert_remove),
                        color = if (enabled) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
            }
        }
    }
}

@Composable
internal fun Pkcs12PasswordDialog(
    error: ClientCertificateImportError?,
    busy: Boolean,
    onSubmit: (password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val submit = { if (!busy) onSubmit(password) }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { revealed = false }
    SecureWindowEffect(revealed)
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    AdaptiveAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        scrollableText = false,
        modifier = Modifier.testTag("client_cert_password_dialog").clearFocusOnTap(),
        title = { Text(stringResource(Res.string.client_cert_password_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.client_cert_password_hint),
                    style = MaterialTheme.typography.bodyMedium,
                )
                SecretTextField(
                    value = password,
                    onValueChange = { password = it },
                    revealed = revealed,
                    onRevealedChange = { revealed = it },
                    enabled = !busy,
                    label = { Text(stringResource(Res.string.client_cert_password_label)) },
                    isError = error != null,
                    supportingText = error?.let { err ->
                        { Text(stringResource(clientCertificateErrorRes(err))) }
                    },
                    imeAction = ImeAction.Done,
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("client_cert_password_field"),
                )
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                onClick = submit,
                enabled = !busy,
                modifier = Modifier.testTag("client_cert_password_confirm"),
            ) {
                Text(stringResource(Res.string.client_cert_import_confirm))
            }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(Res.string.pdf_password_cancel))
            }
        },
    )
}

fun clientCertificateErrorRes(error: ClientCertificateImportError): StringResource = when (error) {
    ClientCertificateImportError.WrongPassword -> Res.string.client_cert_error_wrong_password
    ClientCertificateImportError.InvalidFile -> Res.string.client_cert_error_invalid_file
    ClientCertificateImportError.UnsupportedEncryption -> Res.string.client_cert_error_unsupported_encryption
    ClientCertificateImportError.NoIdentity -> Res.string.client_cert_error_no_identity
    ClientCertificateImportError.FileTooLarge -> Res.string.client_cert_error_too_large
    ClientCertificateImportError.KeyChainUnavailable -> Res.string.client_cert_error_keychain
    ClientCertificateImportError.NoneChosen -> Res.string.client_cert_error_none_chosen
}

/** Splits an endpoint `host:port` into its host and port (default 443). */
fun splitEndpointHostPort(endpoint: String): Pair<String, Int> {
    val colon = endpoint.lastIndexOf(':')
    if (colon <= 0) return endpoint to DEFAULT_HTTPS_PORT
    val port = endpoint.substring(colon + 1).toIntOrNull() ?: return endpoint to DEFAULT_HTTPS_PORT
    val host = endpoint.substring(0, colon).removePrefix("[").removeSuffix("]")
    return host to port
}

private const val FINGERPRINT_PREFIX = 23
private const val DEFAULT_HTTPS_PORT = 443
