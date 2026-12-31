package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.garfiec.librechat.core.model.events.AddEventTokenRequest
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.ui.components.AdaptiveAlertDialog
import com.garfiec.librechat.core.ui.components.AdaptiveButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveOutlinedTextField
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.SecretTextField
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.platform.rememberClipboardWriter
import com.garfiec.librechat.feature.schedules.components.eventProviderName
import com.garfiec.librechat.feature.schedules.components.eventSetupNoticeLabel
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_connect
import com.garfiec.librechat.feature.schedules.resources.event_connect_account
import com.garfiec.librechat.feature.schedules.resources.event_connect_body
import com.garfiec.librechat.feature.schedules.resources.event_connect_callback
import com.garfiec.librechat.feature.schedules.resources.event_connect_continue
import com.garfiec.librechat.feature.schedules.resources.event_connect_details
import com.garfiec.librechat.feature.schedules.resources.event_connect_details_note
import com.garfiec.librechat.feature.schedules.resources.event_connect_installed
import com.garfiec.librechat.feature.schedules.resources.event_connect_owner_github
import com.garfiec.librechat.feature.schedules.resources.event_connect_owner_linear
import com.garfiec.librechat.feature.schedules.resources.event_connect_shared_github
import com.garfiec.librechat.feature.schedules.resources.event_connect_shared_linear
import com.garfiec.librechat.feature.schedules.resources.event_connection_remove
import com.garfiec.librechat.feature.schedules.resources.event_copy
import com.garfiec.librechat.feature.schedules.resources.event_remove_body
import com.garfiec.librechat.feature.schedules.resources.event_remove_count_failed
import com.garfiec.librechat.feature.schedules.resources.event_remove_counting
import com.garfiec.librechat.feature.schedules.resources.event_remove_installed
import com.garfiec.librechat.feature.schedules.resources.event_remove_title
import com.garfiec.librechat.feature.schedules.resources.event_remove_usage
import com.garfiec.librechat.feature.schedules.resources.event_secret
import com.garfiec.librechat.feature.schedules.resources.event_secret_once
import com.garfiec.librechat.feature.schedules.resources.event_secret_saved
import com.garfiec.librechat.feature.schedules.resources.event_secret_title
import com.garfiec.librechat.feature.schedules.resources.event_source_add
import com.garfiec.librechat.feature.schedules.resources.event_source_name
import com.garfiec.librechat.feature.schedules.resources.event_source_name_hint
import com.garfiec.librechat.feature.schedules.resources.event_source_url
import com.garfiec.librechat.feature.schedules.resources.event_token_add
import com.garfiec.librechat.feature.schedules.resources.event_token_body
import com.garfiec.librechat.feature.schedules.resources.event_token_field
import com.garfiec.librechat.feature.schedules.resources.event_token_name
import com.garfiec.librechat.feature.schedules.resources.event_token_stored
import com.garfiec.librechat.feature.schedules.resources.event_token_title
import com.garfiec.librechat.feature.schedules.resources.schedule_cancel
import com.garfiec.librechat.feature.schedules.viewmodel.EventConnectionsUiState
import com.garfiec.librechat.feature.schedules.viewmodel.EventRemoval
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice
import org.jetbrains.compose.resources.stringResource

/** What happens in the browser, before it opens: whose account to use there, and who ends up with access. */
@Composable
internal fun ConnectProviderSheet(
    provider: String,
    uiState: EventConnectionsUiState,
    onConnect: (installed: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val name = eventProviderName(provider)
    val isGitHub = provider == EventProviders.GITHUB
    SetupSheet(stringResource(Res.string.event_connect, name), onDismiss = onDismiss) {
        Text(stringResource(Res.string.event_connect_body, name), style = MaterialTheme.typography.bodyMedium)
        if (uiState.account.isNotEmpty() && uiState.server.isNotEmpty()) {
            Text(
                stringResource(Res.string.event_connect_account, uiState.account, uiState.server.substringAfter("://")),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            stringResource(if (isGitHub) Res.string.event_connect_owner_github else Res.string.event_connect_owner_linear),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            stringResource(if (isGitHub) Res.string.event_connect_shared_github else Res.string.event_connect_shared_linear),
            style = MaterialTheme.typography.bodyMedium,
        )
        AdaptiveButton(onClick = { onConnect(false) }, enabled = !uiState.isWorking, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.event_connect_continue))
        }
        if (isGitHub) {
            AdaptiveTextButton(onClick = { onConnect(true) }, enabled = !uiState.isWorking, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.event_connect_installed))
            }
        }
        SetupDetails(provider, uiState)
    }
}

/** The addresses the server's admin registers on the provider's app, folded until asked for. */
@Composable
internal fun SetupDetails(provider: String, uiState: EventConnectionsUiState) {
    val setup = uiState.setup?.setupOf(provider)?.takeIf { it.ingress.isNotEmpty() } ?: return
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        AdaptiveTextButton(onClick = { expanded = !expanded }) { Text(stringResource(Res.string.event_connect_details)) }
        if (expanded) {
            Note(stringResource(Res.string.event_connect_details_note, eventProviderName(provider)))
            CopyLine(stringResource(Res.string.event_source_url), setup.ingress)
            CopyLine(stringResource(Res.string.event_connect_callback), setup.callbackOn(uiState.server))
        }
    }
}

@Composable
internal fun AddTokenSheet(uiState: EventConnectionsUiState, onAdd: (token: String, name: String) -> Unit, onDismiss: () -> Unit) {
    // Never saved: a token must not reach the saved instance state.
    var token by remember { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var revealed by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { revealed = false }
    val canAdd = token.isNotBlank() && !uiState.isWorking
    SetupSheet(
        title = stringResource(Res.string.event_token_title),
        secure = revealed,
        locked = uiState.isWorking,
        onDismiss = onDismiss,
    ) {
        Text(stringResource(Res.string.event_token_body), style = MaterialTheme.typography.bodyMedium)
        SecretTextField(
            value = token,
            onValueChange = { token = it.take(AddEventTokenRequest.TOKEN_MAX) },
            revealed = revealed,
            onRevealedChange = { revealed = it },
            enabled = !uiState.isWorking,
            label = { Text(stringResource(Res.string.event_token_field)) },
            supportingText = { Text(stringResource(Res.string.event_token_stored)) },
            imeAction = ImeAction.Next,
            modifier = Modifier.fillMaxWidth(),
        )
        NameField(
            name = name,
            onChange = { name = it },
            label = stringResource(Res.string.event_token_name),
            enabled = !uiState.isWorking,
            onDone = { if (canAdd) onAdd(token, name) },
        )
        FormError(uiState.formError)
        AdaptiveButton(
            onClick = { onAdd(token, name) },
            enabled = canAdd,
            loading = uiState.isWorking,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(Res.string.event_token_add)) }
    }
}

@Composable
internal fun AddSourceSheet(uiState: EventConnectionsUiState, onAdd: (name: String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val canAdd = name.isNotBlank() && !uiState.isWorking
    SetupSheet(stringResource(Res.string.event_source_add), locked = uiState.isWorking, onDismiss = onDismiss) {
        NameField(
            name = name,
            onChange = { name = it },
            label = stringResource(Res.string.event_source_name),
            hint = stringResource(Res.string.event_source_name_hint),
            enabled = !uiState.isWorking,
            onDone = { if (canAdd) onAdd(name) },
        )
        FormError(uiState.formError)
        AdaptiveButton(
            onClick = { onAdd(name) },
            enabled = canAdd,
            loading = uiState.isWorking,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(Res.string.event_token_add)) }
    }
}

/** A source's address and its new secret. Only the button closes it: the server won't show the secret again. */
@Composable
internal fun SourceSecretSheet(made: EventSourceSecret, onSave: () -> Unit) {
    SetupSheet(stringResource(Res.string.event_secret_title, made.source.name), secure = true, locked = true, onDismiss = {}) {
        Text(
            stringResource(Res.string.event_secret_once),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
        )
        CopyLine(stringResource(Res.string.event_source_url), made.source.url)
        CopyLine(stringResource(Res.string.event_secret), made.secret, isSecret = true)
        AdaptiveButton(onClick = onSave, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.event_secret_saved))
        }
    }
}

/** Says what stops with it, whoever's it is. */
@Composable
internal fun RemovalDialog(removal: EventRemoval, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AdaptiveAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.event_remove_title, removal.name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(Res.string.event_remove_body))
                val usage = removal.usage
                Text(
                    when {
                        usage != null -> stringResource(Res.string.event_remove_usage, usage.subscriptions, usage.watches)
                        removal.usageFailed -> stringResource(Res.string.event_remove_count_failed)
                        else -> stringResource(Res.string.event_remove_counting)
                    },
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                removal.connection?.takeUnless { it.isPersonal }?.let {
                    Text(stringResource(Res.string.event_remove_installed, eventProviderName(it.provider)))
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(onClick = onConfirm) {
                Text(stringResource(Res.string.event_connection_remove), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.schedule_cancel)) } },
    )
}

/** Asks before something that takes nothing away; `AdaptiveConfirmation` is for what does. */
@Composable
internal fun AskDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    isWorking: Boolean = false,
) {
    AdaptiveAlertDialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = { AdaptiveTextButton(onClick = onConfirm, enabled = !isWorking) { Text(confirmLabel) } },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss, enabled = !isWorking) { Text(stringResource(Res.string.schedule_cancel)) }
        },
    )
}

/** An address or a secret to hand to another service, with a button that copies it. */
@Composable
internal fun CopyLine(label: String, value: String, isSecret: Boolean = false) {
    val clipboard = rememberClipboardWriter()
    var copied by remember(value) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            SelectionContainer { Note(value) }
        }
        AdaptiveIconButton(
            onClick = {
                clipboard.copy(value, label, sensitive = isSecret)
                copied = true
            },
        ) {
            Icon(
                if (copied) Icons.Default.Check else Icons.Outlined.ContentCopy,
                contentDescription = stringResource(Res.string.event_copy, label),
            )
        }
    }
}

@Composable
private fun NameField(
    name: String,
    onChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    onDone: () -> Unit,
    hint: String? = null,
) {
    AdaptiveOutlinedTextField(
        value = name,
        onValueChange = { onChange(it.take(EventSource.MAX_NAME_LENGTH)) },
        label = { Text(label) },
        supportingText = hint?.let { { Text(it) } },
        enabled = enabled,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun FormError(error: EventSetupNotice?) {
    if (error == null) return
    Text(
        text = stringResource(eventSetupNoticeLabel(error.kind), eventProviderName(error.name)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** [locked] keeps it open while a request is out, or until its own button closes it. */
@Composable
private fun SetupSheet(
    title: String,
    onDismiss: () -> Unit,
    secure: Boolean = false,
    locked: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    AdaptiveModalBottomSheet(
        onDismissRequest = { if (!locked) onDismiss() },
        modifier = Modifier.clearFocusOnTap(),
        interceptDismiss = locked,
        skipPartiallyExpanded = true,
        secure = secure,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            content()
        }
    }
}
