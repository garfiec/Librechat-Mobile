package com.garfiec.librechat.feature.auth.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.result.CertificateProblem
import com.garfiec.librechat.core.model.server.ClientCertificate
import com.garfiec.librechat.core.model.server.HeaderRejection
import com.garfiec.librechat.core.model.server.HeaderWriteFailure
import com.garfiec.librechat.core.ui.certificates.CertificateDetailsSheet
import com.garfiec.librechat.core.ui.certificates.CertificateTrustActions
import com.garfiec.librechat.core.ui.certificates.ClientCertificateSection
import com.garfiec.librechat.core.ui.certificates.clientCertificateErrorRes
import com.garfiec.librechat.core.ui.certificates.rememberCertificateFilePicker
import com.garfiec.librechat.core.ui.certificates.rememberClientCertificateFlow
import com.garfiec.librechat.core.ui.certificates.splitEndpointHostPort
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedButton
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.CustomHeaderRow
import com.garfiec.librechat.core.ui.components.CustomHeaderRowError
import com.garfiec.librechat.core.ui.components.CustomHeadersEditor
import com.garfiec.librechat.core.ui.components.InitialTile
import com.garfiec.librechat.core.ui.components.UrlKeyboardOptions
import com.garfiec.librechat.core.ui.components.testTagsAsResourceIdSubtree
import com.garfiec.librechat.core.ui.resources.cert_details_action
import com.garfiec.librechat.core.ui.resources.cert_file_unreadable
import com.garfiec.librechat.core.ui.resources.cert_review_action
import com.garfiec.librechat.core.ui.resources.cert_use_file
import com.garfiec.librechat.core.ui.resources.client_cert_choose_device
import com.garfiec.librechat.core.ui.resources.client_cert_import_file
import com.garfiec.librechat.core.ui.resources.server_headers_load_error
import com.garfiec.librechat.core.ui.resources.server_headers_no_server
import com.garfiec.librechat.core.ui.resources.server_headers_save_error
import com.garfiec.librechat.core.ui.resources.server_headers_unverified_delete
import com.garfiec.librechat.feature.auth.resources.*
import com.garfiec.librechat.feature.auth.resources.Res
import com.garfiec.librechat.feature.auth.resources.server_url_connect_instead
import com.garfiec.librechat.feature.auth.viewmodel.GateUi
import com.garfiec.librechat.feature.auth.viewmodel.HeaderFieldError
import com.garfiec.librechat.feature.auth.viewmodel.KnownServer
import com.garfiec.librechat.feature.auth.viewmodel.ServerUrlError
import com.garfiec.librechat.feature.auth.viewmodel.ServerUrlUiState
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import com.garfiec.librechat.core.ui.resources.Res as UiRes

@Composable
fun ServerUrlContent(
    uiState: ServerUrlUiState,
    actions: ServerUrlActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    /** Opens the switcher on the other signed-in accounts; null hides it. */
    onUseAnotherAccount: (() -> Unit)? = null,
    /** The diagnostic-log export offered under a connection error; nothing by default. */
    diagnosticLogLink: @Composable () -> Unit = {},
    /** The gate's own sign-in page while [GateUi.pageSignIn] is on; an empty frame by default. */
    gatePage: @Composable (GateUi) -> Unit = { GatePageSignInFrame(onClose = actions.onDismissGatePage) },
) {
    if (uiState.showHttpWarning) {
        HttpWarningDialog(
            onConfirm = actions.onConfirmHttp,
            onDismiss = actions.onDismissHttpWarning,
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                // No scaffold here: the screen keeps itself clear of the system bars and the keyboard.
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .then(if (onBack != null) Modifier.padding(top = BackAffordanceClearance) else Modifier)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(Res.string.connect_to_librechat),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = stringResource(Res.string.enter_server_url_hint),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(32.dp))

            AdaptiveOutlinedTextField(
                value = uiState.url,
                onValueChange = actions.onUrlChange,
                label = { Text(stringResource(Res.string.server_url_label)) },
                placeholder = { Text(stringResource(Res.string.server_url_placeholder)) },
                modifier = Modifier.fillMaxWidth().testTag("server_url_field"),
                singleLine = true,
                isError = uiState.error != null,
                supportingText = uiState.error?.let { error ->
                    { Text(text = serverUrlErrorText(error), color = MaterialTheme.colorScheme.error) }
                },
                keyboardOptions = UrlKeyboardOptions.copy(imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (uiState.url.isNotBlank()) actions.onConnect() }),
                enabled = !uiState.isLoading,
            )

            val gate = uiState.gate
            if (gate != null) {
                Spacer(modifier = Modifier.height(8.dp))
                GateCard(gate = gate, onPageSignIn = actions.onOpenGatePage)
            }

            Spacer(modifier = Modifier.height(8.dp))

            CustomHeadersSection(
                expanded = uiState.showAdvanced,
                headers = uiState.customHeaders,
                headerError = uiState.headerError,
                // A save failure supersedes the load warning: it is the more recent, more actionable
                // of the two, and the load warning is what the refused save was reacting to.
                // Each case gets the same wording as its Settings counterpart: the two editors write
                // to one store, so one failure must not be described two different ways.
                storeWarning = when (uiState.headersSaveFailure) {
                    HeaderWriteFailure.UnverifiedDelete ->
                        stringResource(UiRes.string.server_headers_unverified_delete)
                    HeaderWriteFailure.NoServer ->
                        stringResource(UiRes.string.server_headers_no_server)
                    // NothingUsable is unreachable from here — Connect validates every row first —
                    // so it shares the generic message rather than getting a string of its own.
                    HeaderWriteFailure.StorageUnavailable, HeaderWriteFailure.NothingUsable ->
                        stringResource(UiRes.string.server_headers_save_error)
                    null -> stringResource(UiRes.string.server_headers_load_error)
                        .takeIf { uiState.headersLoadFailed }
                },
                enabled = !uiState.isLoading,
                onToggle = actions.onToggleAdvanced,
                onNameChange = actions.onHeaderNameChange,
                onValueChange = actions.onHeaderValueChange,
                onAdd = actions.onAddHeader,
                onRemove = actions.onRemoveHeader,
            )

            if (uiState.showAdvanced && actions.clientCertificate != null) {
                Spacer(modifier = Modifier.height(12.dp))
                AdaptiveDivider()
                Spacer(modifier = Modifier.height(12.dp))
                val (host, port) = uiState.clientCertEndpoint?.let(::splitEndpointHostPort) ?: (null to DEFAULT_HTTPS_PORT)
                ClientCertificateSection(
                    certificate = uiState.clientCertificate,
                    endpointHost = host,
                    endpointPort = port,
                    actions = actions.clientCertificate,
                    enabled = !uiState.isLoading,
                    showFingerprint = false,
                )
            }

            if (gate != null && uiState.showAdvanced) {
                Spacer(modifier = Modifier.height(8.dp))
                GateClientIdField(
                    clientId = gate.clientId,
                    enabled = !gate.busy,
                    onChange = actions.onGateClientIdChange,
                )
            }

            Spacer(modifier = Modifier.height(24.dp))

            if (gate != null) {
                AdaptiveButton(
                    onClick = actions.onSignInToGate,
                    modifier = Modifier.fillMaxWidth().testTag("server_url_gate_sign_in"),
                    loading = gate.busy || gate.browserSignIn == null,
                ) {
                    Text(
                        stringResource(
                            if (gate.isAuthelia) Res.string.gate_sign_in_authelia else Res.string.gate_sign_in_generic,
                        ),
                    )
                }
            } else {
                AdaptiveButton(
                    onClick = actions.onConnect,
                    modifier = Modifier.fillMaxWidth().testTag("server_url_connect"),
                    enabled = uiState.url.isNotBlank(),
                    loading = uiState.isLoading,
                ) {
                    Text(stringResource(if (uiState.isLoading) Res.string.progress_connecting else Res.string.server_url_connect))
                }
            }

            val tls = uiState.error as? ServerUrlError.Tls
            if (tls != null && !uiState.isLoading) {
                CertificateActions(tls, uiState.clientCertEndpoint, uiState.clientCertificate, actions)
            }

            if (uiState.error != null && !uiState.isLoading) {
                Spacer(modifier = Modifier.height(8.dp))
                diagnosticLogLink()
            }

            KnownServersSection(
                servers = uiState.knownServers,
                enabled = !uiState.isLoading,
                onSelect = actions.onSelectKnownServer,
            )

            UseAnotherAccountButton(onUseAnotherAccount, modifier = Modifier.padding(top = 8.dp))
        }

        BackAffordanceOverlay(onBack)

        val pageGate = uiState.gate?.takeIf { it.pageSignIn }
        if (pageGate != null) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                gatePage(pageGate)
            }
        }
    }
}

/**
 * Under a rejected certificate: the address it names when that's another one; for an issuer this
 * device doesn't know, or a changed one, a review that can trust or accept it (and a certificate
 * file to trust instead); for a required or rejected client certificate, import/pick actions that
 * immediately reconnect; else its details.
 */
@Composable
private fun CertificateActions(
    error: ServerUrlError.Tls,
    clientCertEndpoint: String?,
    clientCertificate: ClientCertificate?,
    actions: ServerUrlActions,
) {
    var showDetails by rememberSaveable { mutableStateOf(false) }
    val pickFile = rememberCertificateFilePicker(onPick = actions.onCertificateFile)
    // The error is a snapshot; the client certificate can be removed while it is shown.
    val certificate = error.certificate?.copy(clientCertificate = clientCertificate)
    val reviewable = certificate != null && (certificate.trustChoices.isNotEmpty() || certificate.canAcceptChange)
    val isClientCertError = error.problem == CertificateProblem.ClientCertificateRequired ||
        error.problem == CertificateProblem.ClientCertificateRejected
    val clientActions = actions.clientCertificate
    val clientFlow = if (isClientCertError && clientActions != null) {
        val (host, port) = clientCertEndpoint?.let(::splitEndpointHostPort) ?: (null to DEFAULT_HTTPS_PORT)
        rememberClientCertificateFlow(
            host = host,
            port = port,
            actions = clientActions,
            onImportComplete = actions.onConnect,
        )
    } else {
        null
    }
    Column(Modifier.fillMaxWidth()) {
        error.connectInstead?.let { instead ->
            Spacer(modifier = Modifier.height(8.dp))
            AdaptiveOutlinedButton(
                onClick = { actions.onConnectInstead(instead.url) },
                modifier = Modifier.fillMaxWidth().testTag("server_url_connect_instead"),
            ) {
                Text(stringResource(Res.string.server_url_connect_instead, instead.host))
            }
        }
        if (clientFlow != null) {
            clientFlow.onPickFile?.let { pickClientFile ->
                Spacer(modifier = Modifier.height(8.dp))
                AdaptiveOutlinedButton(
                    onClick = pickClientFile,
                    enabled = !clientFlow.busy,
                    modifier = Modifier.fillMaxWidth().testTag("server_url_client_cert_file"),
                ) {
                    Text(stringResource(UiRes.string.client_cert_import_file))
                }
            }
            clientFlow.onPickSystem?.let { pickSystemCert ->
                Spacer(modifier = Modifier.height(8.dp))
                AdaptiveOutlinedButton(
                    onClick = pickSystemCert,
                    enabled = !clientFlow.busy,
                    modifier = Modifier.fillMaxWidth().testTag("server_url_client_cert_device"),
                ) {
                    Text(stringResource(UiRes.string.client_cert_choose_device))
                }
            }
            clientFlow.error?.let { err ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    stringResource(clientCertificateErrorRes(err)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("server_url_client_cert_error"),
                )
            }
        }
        if (reviewable) {
            Spacer(modifier = Modifier.height(8.dp))
            AdaptiveOutlinedButton(
                onClick = { showDetails = true },
                modifier = Modifier.fillMaxWidth().testTag("server_url_review_certificate"),
            ) {
                Text(stringResource(UiRes.string.cert_review_action))
            }
        } else if (certificate != null && !isClientCertError) {
            AdaptiveTextButton(onClick = { showDetails = true }, modifier = Modifier.testTag("server_url_certificate_details")) {
                Text(stringResource(UiRes.string.cert_details_action))
            }
        }
        if (pickFile != null && error.problem == CertificateProblem.Untrusted) {
            AdaptiveTextButton(onClick = pickFile, modifier = Modifier.testTag("server_url_certificate_file")) {
                Text(stringResource(UiRes.string.cert_use_file))
            }
        }
        if (error.fileUnreadable) {
            Text(
                stringResource(UiRes.string.cert_file_unreadable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("server_url_certificate_file_error"),
            )
        }
        if (certificate != null && showDetails) {
            CertificateDetailsSheet(
                certificate,
                onDismiss = { showDetails = false },
                actions = CertificateTrustActions(
                    onTrust = { choice ->
                        showDetails = false
                        actions.onTrustCertificate(choice)
                    },
                    onUseFile = pickFile?.let { pick ->
                        {
                            showDetails = false
                            pick()
                        }
                    }?.takeIf { certificate.trustChoices.isNotEmpty() },
                    onAcceptChange = {
                        showDetails = false
                        actions.onAcceptCertificateChange()
                    },
                    clientCertificate = actions.clientCertificate,
                    onClientCertificateChanged = {
                        showDetails = false
                        actions.onConnect()
                    },
                ),
            )
        }
    }
}

/** One tap to a server an account on this device already uses. */
@Composable
internal fun KnownServersSection(
    servers: List<KnownServer>,
    enabled: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (servers.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth().testTag("server_url_known_servers")) {
        AdaptiveSectionHeader(
            title = stringResource(Res.string.server_url_known_servers),
            horizontalInset = 12.dp,
        )
        AdaptiveCard(modifier = Modifier.fillMaxWidth().alpha(if (enabled) 1f else DisabledAlpha)) {
            servers.forEachIndexed { index, server ->
                if (index > 0) AdaptiveDivider()
                KnownServerRow(server, enabled, onClick = { onSelect(server.url) })
            }
        }
    }
}

private const val DisabledAlpha = 0.38f
private const val DEFAULT_HTTPS_PORT = 443

@Composable
private fun KnownServerRow(server: KnownServer, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(
                enabled = enabled,
                onClickLabel = stringResource(Res.string.server_url_known_server_cd, server.label),
                role = Role.Button,
                onClick = onClick,
            )
            .padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            .testTag("server_url_known_server"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        InitialTile(seed = server.url, label = server.host, size = 36.dp)
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = server.label,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(
                    Res.plurals.server_url_known_server_accounts,
                    server.accountCount,
                    server.accountCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * Collapsed-by-default editor for the server's static gateway headers (issue #287).
 *
 * Pre-login only, and that placement is the point: a deployment behind Cloudflare Access (or
 * Authelia, Authentik, oauth2-proxy…) can't be reached *at all* without these, so a post-login
 * settings screen would be unreachable for exactly the users who need it.
 */
@Composable
private fun CustomHeadersSection(
    expanded: Boolean,
    headers: List<CustomHeaderRow>,
    headerError: HeaderFieldError?,
    /** Store-level warning (a read or a write that failed), as opposed to a rejected row. */
    storeWarning: String?,
    enabled: Boolean,
    onToggle: () -> Unit,
    onNameChange: (Int, String) -> Unit,
    onValueChange: (Int, String) -> Unit,
    onAdd: () -> Unit,
    onRemove: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        TextButton(
            onClick = onToggle,
            modifier = Modifier.align(Alignment.Start).testTag("server_url_advanced_toggle"),
        ) {
            Icon(
                imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                contentDescription = null,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(stringResource(Res.string.server_headers_advanced))
        }

        if (!expanded) return@Column

        if (storeWarning != null) {
            Text(
                text = storeWarning,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("server_url_headers_warning"),
            )
            Spacer(modifier = Modifier.height(8.dp))
        }

        CustomHeadersEditor(
            headers = headers,
            onNameChange = onNameChange,
            onValueChange = onValueChange,
            onAdd = onAdd,
            onRemove = onRemove,
            errorIndex = headerError?.index,
            errorReason = headerError?.reason?.toRowError(),
            enabled = enabled,
        )
    }
}

@Composable
internal fun serverUrlErrorText(error: ServerUrlError): String = when (error) {
    ServerUrlError.EmptyUrl -> stringResource(Res.string.server_url_error_empty)
    ServerUrlError.Unreachable -> stringResource(Res.string.server_url_error_unreachable)
    ServerUrlError.Timeout -> stringResource(Res.string.server_url_error_timeout)
    is ServerUrlError.Tls -> stringResource(
        when (error.problem) {
            CertificateProblem.Untrusted -> Res.string.server_url_error_tls_untrusted
            CertificateProblem.Expired -> Res.string.server_url_error_tls_expired
            CertificateProblem.NotYetValid -> Res.string.server_url_error_tls_not_yet_valid
            CertificateProblem.WrongHost -> Res.string.server_url_error_tls_wrong_host
            CertificateProblem.AuthorityChanged -> Res.string.server_url_error_tls_authority_changed
            CertificateProblem.IdentityChanged -> Res.string.server_url_error_tls_identity_changed
            CertificateProblem.ClientCertificateRequired -> Res.string.server_url_error_tls_client_required
            CertificateProblem.ClientCertificateRejected -> Res.string.server_url_error_tls_client_rejected
            null -> Res.string.server_url_error_tls
        },
    )
    ServerUrlError.Cleartext -> stringResource(Res.string.server_url_error_cleartext)
    ServerUrlError.AccessGateway -> stringResource(Res.string.server_url_error_access_gateway)
    ServerUrlError.NotLibreChat -> stringResource(Res.string.server_url_error_not_librechat)
    ServerUrlError.ServerError -> stringResource(Res.string.server_url_error_server_error)
    ServerUrlError.RedirectLoop -> stringResource(Res.string.server_url_error_redirect_loop)
    ServerUrlError.AddAccountFailed -> stringResource(Res.string.server_url_error_add_account_failed)
    ServerUrlError.Generic -> stringResource(Res.string.server_url_error_generic)
    is ServerUrlError.Unlocalized -> error.text
}

/**
 * `:core:ui` deliberately does not depend on `:core:network`, so the wire-level rejection is mapped to
 * the editor's own enum here. Exhaustive `when` — a new [HeaderRejection] case breaks the build rather
 * than silently rendering no message.
 */
private fun HeaderRejection.toRowError(): CustomHeaderRowError = when (this) {
    HeaderRejection.InvalidName -> CustomHeaderRowError.InvalidName
    HeaderRejection.InvalidValue -> CustomHeaderRowError.InvalidValue
    HeaderRejection.ReservedName -> CustomHeaderRowError.ReservedName
}

@Composable
internal fun HttpWarningDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.insecure_connection_title)) },
        text = {
            Text(stringResource(Res.string.insecure_connection_message))
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier
                    .testTagsAsResourceIdSubtree()
                    .testTag("server_url_http_confirm"),
            ) {
                Text(
                    text = stringResource(Res.string.connect_anyway),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}
