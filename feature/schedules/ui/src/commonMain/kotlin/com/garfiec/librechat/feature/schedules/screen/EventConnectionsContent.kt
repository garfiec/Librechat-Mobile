package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.canShare
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.core.ui.components.AdaptiveCard
import com.garfiec.librechat.core.ui.components.AdaptiveCircularProgressIndicator
import com.garfiec.librechat.core.ui.components.AdaptiveConfirmation
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenu
import com.garfiec.librechat.core.ui.components.AdaptiveDropdownMenuItem
import com.garfiec.librechat.core.ui.components.AdaptiveFilledTonalButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.AdaptiveSnackbarHost
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.core.ui.mcp.McpOAuthSignInDialog
import com.garfiec.librechat.core.ui.theme.statusColors
import com.garfiec.librechat.feature.schedules.components.eventHookLabel
import com.garfiec.librechat.feature.schedules.components.eventProviderName
import com.garfiec.librechat.feature.schedules.resources.Res
import com.garfiec.librechat.feature.schedules.resources.event_admin
import com.garfiec.librechat.feature.schedules.resources.event_arrived_body_github
import com.garfiec.librechat.feature.schedules.resources.event_arrived_body_linear
import com.garfiec.librechat.feature.schedules.resources.event_arrived_restrict
import com.garfiec.librechat.feature.schedules.resources.event_arrived_title
import com.garfiec.librechat.feature.schedules.resources.event_awaiting
import com.garfiec.librechat.feature.schedules.resources.event_connect
import com.garfiec.librechat.feature.schedules.resources.event_connection_held
import com.garfiec.librechat.feature.schedules.resources.event_connection_none
import com.garfiec.librechat.feature.schedules.resources.event_connection_none_ask
import com.garfiec.librechat.feature.schedules.resources.event_connection_not_set_up
import com.garfiec.librechat.feature.schedules.resources.event_connection_options
import com.garfiec.librechat.feature.schedules.resources.event_connection_owner
import com.garfiec.librechat.feature.schedules.resources.event_connection_personal
import com.garfiec.librechat.feature.schedules.resources.event_connection_remove
import com.garfiec.librechat.feature.schedules.resources.event_connection_resume
import com.garfiec.librechat.feature.schedules.resources.event_connection_share
import com.garfiec.librechat.feature.schedules.resources.event_connection_suspend
import com.garfiec.librechat.feature.schedules.resources.event_connection_suspended_there
import com.garfiec.librechat.feature.schedules.resources.event_connection_used_by
import com.garfiec.librechat.feature.schedules.resources.event_connections
import com.garfiec.librechat.feature.schedules.resources.event_connections_failed
import com.garfiec.librechat.feature.schedules.resources.event_connections_intro
import com.garfiec.librechat.feature.schedules.resources.event_connections_not_offered
import com.garfiec.librechat.feature.schedules.resources.event_dead
import com.garfiec.librechat.feature.schedules.resources.event_dead_body
import com.garfiec.librechat.feature.schedules.resources.event_dead_count
import com.garfiec.librechat.feature.schedules.resources.event_dead_none
import com.garfiec.librechat.feature.schedules.resources.event_dismiss
import com.garfiec.librechat.feature.schedules.resources.event_everyone
import com.garfiec.librechat.feature.schedules.resources.event_everyone_body
import com.garfiec.librechat.feature.schedules.resources.event_hooks_none
import com.garfiec.librechat.feature.schedules.resources.event_own_account
import com.garfiec.librechat.feature.schedules.resources.event_own_account_body
import com.garfiec.librechat.feature.schedules.resources.event_own_sign_in
import com.garfiec.librechat.feature.schedules.resources.event_own_token
import com.garfiec.librechat.feature.schedules.resources.event_own_unused
import com.garfiec.librechat.feature.schedules.resources.event_own_use
import com.garfiec.librechat.feature.schedules.resources.event_source_add
import com.garfiec.librechat.feature.schedules.resources.event_source_retire
import com.garfiec.librechat.feature.schedules.resources.event_source_retire_body
import com.garfiec.librechat.feature.schedules.resources.event_source_rotate
import com.garfiec.librechat.feature.schedules.resources.event_source_rotate_body
import com.garfiec.librechat.feature.schedules.resources.event_source_rotating
import com.garfiec.librechat.feature.schedules.resources.event_source_url
import com.garfiec.librechat.feature.schedules.resources.event_sources
import com.garfiec.librechat.feature.schedules.resources.event_sources_about
import com.garfiec.librechat.feature.schedules.resources.event_sources_empty
import com.garfiec.librechat.feature.schedules.resources.event_sources_failed
import com.garfiec.librechat.feature.schedules.resources.event_sources_full
import com.garfiec.librechat.feature.schedules.resources.event_sources_off
import com.garfiec.librechat.feature.schedules.resources.schedule_cancel
import com.garfiec.librechat.feature.schedules.resources.schedule_runs_retry
import com.garfiec.librechat.feature.schedules.viewmodel.EventConnectionsUiState
import com.garfiec.librechat.feature.schedules.viewmodel.GitHubAccount
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the connections page asks of its owner. */
class EventConnectionsActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onConnect: (provider: String, installed: Boolean) -> Unit = { _, _ -> },
    val onStopAwaiting: () -> Unit = {},
    val onDismissArrived: () -> Unit = {},
    /** Edits who may use a connection or source, by its id for the permissions routes. */
    val onShare: (resourceId: String) -> Unit = {},
    val onSetSuspended: (EventSetupConnection, Boolean) -> Unit = { _, _ -> },
    val onRemoveConnection: (EventSetupConnection) -> Unit = {},
    val onRemoveSource: (EventSource) -> Unit = {},
    val onConfirmRemoval: () -> Unit = {},
    val onCancelRemoval: () -> Unit = {},
    /** The last parameter closes the form. */
    val onAddToken: (token: String, name: String, onAdded: () -> Unit) -> Unit = { _, _, _ -> },
    val onSignIn: () -> Unit = {},
    val onSignInOutcome: (McpOAuthOutcome) -> Unit = {},
    val onUseAccount: (GitHubAccount) -> Unit = {},
    val onAddSource: (name: String, onAdded: () -> Unit) -> Unit = { _, _ -> },
    val onRotateSecret: (source: EventSource, onAnswered: () -> Unit) -> Unit = { _, _ -> },
    val onRetireSecret: (EventSource) -> Unit = {},
    val onSecretSaved: () -> Unit = {},
    val onClearFormError: () -> Unit = {},
    val onOpenEveryone: () -> Unit = {},
    val onOpenDeadLetters: () -> Unit = {},
)

/** What events arrive from (web Automations "Connections"), and for an admin how everyone's fare. */
@Composable
fun EventConnectionsContent(
    uiState: EventConnectionsUiState,
    actions: EventConnectionsActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    var connecting by rememberSaveable { mutableStateOf<String?>(null) }
    var addsToken by rememberSaveable { mutableStateOf(false) }
    var addsSource by rememberSaveable { mutableStateOf(false) }

    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Back, null, actions.onBack),
                    title = BarTitle(stringResource(Res.string.event_connections)),
                    actions = emptyList(),
                ),
            )
        },
        snackbarHost = { AdaptiveSnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !uiState.isLoaded -> LoadingIndicator()
                uiState.notOffered -> CenteredMessage(stringResource(Res.string.event_connections_not_offered))
                uiState.loadFailed && uiState.setup == null && uiState.sources == null -> Box(Modifier.padding(16.dp)) {
                    SetupFailed(stringResource(Res.string.event_connections_failed), actions.onRetry)
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "intro") { Note(stringResource(Res.string.event_connections_intro)) }
                    uiState.arrived?.let { item(key = "arrived") { ArrivedCard(it, uiState, actions) } }
                    uiState.awaiting?.let { item(key = "awaiting") { AwaitingCard(it, actions.onStopAwaiting) } }
                    if (uiState.connectionsFailed) {
                        item(key = "connections_failed") {
                            SetupFailed(stringResource(Res.string.event_connections_failed), actions.onRetry)
                        }
                    }
                    uiState.providers.forEach { provider ->
                        providerSection(
                            provider = provider,
                            uiState = uiState,
                            actions = actions,
                            onConnect = { connecting = provider },
                            onAddToken = {
                                actions.onClearFormError()
                                addsToken = true
                            },
                        )
                    }
                    sourcesSection(uiState, actions) {
                        actions.onClearFormError()
                        addsSource = true
                    }
                    adminSection(uiState, actions)
                }
            }
        }
    }

    connecting?.let { provider ->
        ConnectProviderSheet(
            provider = provider,
            uiState = uiState,
            onConnect = { installed ->
                connecting = null
                actions.onConnect(provider, installed)
            },
            onDismiss = { connecting = null },
        )
    }
    if (addsToken) {
        AddTokenSheet(uiState, onAdd = { token, name -> actions.onAddToken(token, name) { addsToken = false } }) { addsToken = false }
    }
    if (addsSource) {
        AddSourceSheet(uiState, onAdd = { name -> actions.onAddSource(name) { addsSource = false } }) { addsSource = false }
    }
    uiState.secret?.let { SourceSecretSheet(it, actions.onSecretSaved) }
    uiState.removal?.let { RemovalDialog(it, actions.onConfirmRemoval, actions.onCancelRemoval) }
    uiState.signIn?.let { McpOAuthSignInDialog(launch = it, onOutcome = actions.onSignInOutcome) }
}

private fun LazyListScope.providerSection(
    provider: String,
    uiState: EventConnectionsUiState,
    actions: EventConnectionsActions,
    onConnect: () -> Unit,
    onAddToken: () -> Unit,
) {
    val setup = uiState.setup ?: return
    val connections = uiState.connectionsOf(provider)
    val canInstall = uiState.access.manage && setup.setupOf(provider)?.configured == true
    val ownAccounts = provider == EventProviders.GITHUB && setup.tokens
    item(key = "header:$provider") { AdaptiveSectionHeader(eventProviderName(provider), horizontalInset = 0.dp) }
    items(connections, key = { it.id }) { ConnectionCard(it, uiState, actions) }
    if (connections.isEmpty() && !ownAccounts) {
        item(key = "none:$provider") {
            Note(
                when {
                    canInstall -> stringResource(Res.string.event_connection_none)
                    uiState.access.manage ->
                        stringResource(Res.string.event_connection_not_set_up, eventProviderName(provider))
                    else -> stringResource(Res.string.event_connection_none_ask)
                },
            )
        }
    }
    if (canInstall) {
        item(key = "connect:$provider") {
            AdaptiveFilledTonalButton(onClick = onConnect, enabled = !uiState.isWorking) {
                Text(stringResource(Res.string.event_connect, eventProviderName(provider)))
            }
        }
    } else if (uiState.access.manage) {
        item(key = "details:$provider") { SetupDetails(provider, uiState) }
    }
    if (ownAccounts) item(key = "own") { OwnAccountCard(uiState, actions, onAddToken) }
}

@Composable
private fun OwnAccountCard(uiState: EventConnectionsUiState, actions: EventConnectionsActions, onAddToken: () -> Unit) {
    AdaptiveCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(Res.string.event_own_account), style = MaterialTheme.typography.titleSmall)
            Note(stringResource(Res.string.event_own_account_body), Modifier.padding(top = 4.dp))
            uiState.unusedAccounts.forEach { account ->
                Note(stringResource(Res.string.event_own_unused, account.name), Modifier.padding(top = 12.dp))
                AdaptiveTextButton(onClick = { actions.onUseAccount(account) }, enabled = !uiState.isWorking) {
                    Text(stringResource(Res.string.event_own_use))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                if (uiState.canSignIn) {
                    AdaptiveFilledTonalButton(onClick = actions.onSignIn, enabled = !uiState.isWorking) {
                        Text(stringResource(Res.string.event_own_sign_in))
                    }
                }
                AdaptiveTextButton(onClick = onAddToken, enabled = !uiState.isWorking) {
                    Text(stringResource(Res.string.event_own_token))
                }
            }
        }
    }
}

private fun LazyListScope.sourcesSection(uiState: EventConnectionsUiState, actions: EventConnectionsActions, onAdd: () -> Unit) {
    val list = uiState.sources
    if (list == null && !uiState.sourcesFailed) return
    item(key = "header:sources") { AdaptiveSectionHeader(stringResource(Res.string.event_sources), horizontalInset = 0.dp) }
    item(key = "about:sources") { Note(stringResource(Res.string.event_sources_about)) }
    if (uiState.sourcesFailed) {
        item(key = "sources_failed") { SetupFailed(stringResource(Res.string.event_sources_failed), actions.onRetry) }
    }
    if (list == null) return
    items(list.sources, key = { it.id }) { SourceCard(it, uiState, actions) }
    if (list.sources.isEmpty()) item(key = "none:sources") { Note(stringResource(Res.string.event_sources_empty)) }
    if (!uiState.access.manage) return
    item(key = "add:source") {
        when {
            !list.configured -> Note(stringResource(Res.string.event_sources_off))
            list.isFull -> Note(stringResource(Res.string.event_sources_full, list.limit ?: 0))
            else -> AdaptiveFilledTonalButton(onClick = onAdd, enabled = !uiState.isWorking) {
                Text(stringResource(Res.string.event_source_add))
            }
        }
    }
}

private fun LazyListScope.adminSection(uiState: EventConnectionsUiState, actions: EventConnectionsActions) {
    if (!uiState.access.manage && !uiState.access.read) return
    item(key = "header:admin") { AdaptiveSectionHeader(stringResource(Res.string.event_admin), horizontalInset = 0.dp) }
    if (uiState.access.manage) {
        item(key = "everyone") {
            PageRow(
                title = stringResource(Res.string.event_everyone),
                summary = stringResource(Res.string.event_everyone_body),
                enabled = true,
                onClick = actions.onOpenEveryone,
            )
        }
    }
    if (uiState.access.read) {
        item(key = "dead") {
            PageRow(
                title = stringResource(Res.string.event_dead),
                summary = when (val count = uiState.deadLetters) {
                    null -> stringResource(Res.string.event_dead_body)
                    0 -> stringResource(Res.string.event_dead_none)
                    else -> stringResource(Res.string.event_dead_count, count)
                },
                enabled = true,
                onClick = actions.onOpenDeadLetters,
            )
        }
    }
}

@Composable
private fun ConnectionCard(connection: EventSetupConnection, uiState: EventConnectionsUiState, actions: EventConnectionsActions) {
    val provider = eventProviderName(connection.provider)
    SetupCard(
        name = connection.displayName,
        isBusy = connection.id in uiState.busyIds,
        menu = buildList {
            val resourceId = connection.access?.resourceId
            if (resourceId != null && connection.access.canShare(uiState.access)) {
                add(MenuEntry(Res.string.event_connection_share) { actions.onShare(resourceId) })
            }
            if (uiState.access.manage && connection.isHeld) {
                add(MenuEntry(Res.string.event_connection_resume) { actions.onSetSuspended(connection, false) })
            } else if (uiState.access.manage && connection.isActive) {
                add(MenuEntry(Res.string.event_connection_suspend) { actions.onSetSuspended(connection, true) })
            }
            if (connection.canRemove(uiState.access)) {
                add(MenuEntry(Res.string.event_connection_remove, isDestructive = true) { actions.onRemoveConnection(connection) })
            }
        },
    ) {
        // A name of its own hides whose account it is.
        if (connection.displayName != connection.account.name) Note(connection.account.name)
        if (connection.isPersonal) Note(stringResource(Res.string.event_connection_personal))
        OwnerLine(connection.access?.owner?.name)
        uiState.usedBy?.get(connection.id)?.let { Note(stringResource(Res.string.event_connection_used_by, it)) }
        when {
            connection.isHeld -> Warning(stringResource(Res.string.event_connection_held))
            !connection.isActive -> Warning(stringResource(Res.string.event_connection_suspended_there, provider))
        }
        connection.hooks?.let { hooks ->
            if (hooks.isEmpty()) Note(stringResource(Res.string.event_hooks_none))
            hooks.forEach { hook ->
                if (hook.status == "failed") Warning(eventHookLabel(hook)) else Note(eventHookLabel(hook))
            }
        }
    }
}

@Composable
private fun SourceCard(source: EventSource, uiState: EventConnectionsUiState, actions: EventConnectionsActions) {
    var asksRotate by remember { mutableStateOf(false) }
    var asksRetire by remember { mutableStateOf(false) }
    val manage = uiState.access.manage
    SetupCard(
        name = source.name,
        isBusy = source.id in uiState.busyIds,
        menu = buildList {
            val resourceId = source.access?.resourceId
            if (resourceId != null && source.access.canShare(uiState.access)) {
                add(MenuEntry(Res.string.event_connection_share) { actions.onShare(resourceId) })
            }
            if (manage && source.rotating) add(MenuEntry(Res.string.event_source_retire) { asksRetire = true })
            if (manage && !source.rotating) add(MenuEntry(Res.string.event_source_rotate) { asksRotate = true })
            if (manage) add(MenuEntry(Res.string.event_connection_remove, isDestructive = true) { actions.onRemoveSource(source) })
        },
    ) {
        OwnerLine(source.access?.owner?.name)
        uiState.usedBy?.get(source.id)?.let { Note(stringResource(Res.string.event_connection_used_by, it)) }
        if (source.status != EventSetupConnection.ACTIVE) Warning(stringResource(Res.string.event_connection_held))
        if (source.rotating) Warning(stringResource(Res.string.event_source_rotating))
        if (manage) CopyLine(stringResource(Res.string.event_source_url), source.url)
    }
    if (asksRotate) {
        AskDialog(
            title = stringResource(Res.string.event_source_rotate),
            body = stringResource(Res.string.event_source_rotate_body, source.name),
            confirmLabel = stringResource(Res.string.event_source_rotate),
            onConfirm = { actions.onRotateSecret(source) { asksRotate = false } },
            onDismiss = { asksRotate = false },
            isWorking = uiState.isWorking,
        )
    }
    if (asksRetire) {
        AdaptiveConfirmation(
            title = stringResource(Res.string.event_source_retire),
            confirmLabel = stringResource(Res.string.event_source_retire),
            cancelLabel = stringResource(Res.string.schedule_cancel),
            onConfirm = {
                asksRetire = false
                actions.onRetireSecret(source)
            },
            onDismiss = { asksRetire = false },
            text = { Text(stringResource(Res.string.event_source_retire_body, source.name)) },
        )
    }
}

private class MenuEntry(
    val label: StringResource,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

@Composable
private fun SetupCard(name: String, isBusy: Boolean, menu: List<MenuEntry>, lines: @Composable ColumnScope.() -> Unit) {
    AdaptiveCard(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                lines()
            }
            if (isBusy || menu.isNotEmpty()) SetupMenu(name, isBusy, menu)
        }
    }
}

@Composable
private fun SetupMenu(name: String, isBusy: Boolean, menu: List<MenuEntry>) {
    var expanded by remember { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center) {
        AdaptiveIconButton(onClick = { expanded = true }, enabled = !isBusy) {
            if (isBusy) {
                AdaptiveCircularProgressIndicator(Modifier.padding(12.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(Res.string.event_connection_options, name))
            }
        }
        AdaptiveDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            menu.forEach { entry ->
                AdaptiveDropdownMenuItem(
                    text = {
                        Text(
                            stringResource(entry.label),
                            color = MaterialTheme.colorScheme.run { if (entry.isDestructive) error else onSurface },
                        )
                    },
                    onClick = {
                        expanded = false
                        entry.onClick()
                    },
                )
            }
        }
    }
}

@Composable
private fun OwnerLine(name: String?) {
    if (!name.isNullOrBlank()) Note(stringResource(Res.string.event_connection_owner, name))
}

@Composable
internal fun Warning(text: String) = Note(text, color = statusColors().warning)

@Composable
private fun ArrivedCard(connection: EventSetupConnection, uiState: EventConnectionsUiState, actions: EventConnectionsActions) {
    AdaptiveCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(
                stringResource(Res.string.event_arrived_title, connection.displayName),
                style = MaterialTheme.typography.titleSmall,
                color = statusColors().success,
            )
            Note(
                stringResource(
                    if (connection.provider == EventProviders.GITHUB) {
                        Res.string.event_arrived_body_github
                    } else {
                        Res.string.event_arrived_body_linear
                    },
                ),
                Modifier.padding(top = 4.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val resourceId = connection.access?.resourceId
                if (resourceId != null && connection.access.canShare(uiState.access)) {
                    AdaptiveTextButton(onClick = { actions.onShare(resourceId) }) {
                        Text(stringResource(Res.string.event_arrived_restrict))
                    }
                }
                AdaptiveTextButton(onClick = actions.onDismissArrived) { Text(stringResource(Res.string.event_dismiss)) }
            }
        }
    }
}

@Composable
private fun AwaitingCard(provider: String, onDismiss: () -> Unit) {
    AdaptiveCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)) {
            Note(stringResource(Res.string.event_awaiting, eventProviderName(provider)))
            AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.event_dismiss)) }
        }
    }
}

@Composable
internal fun SetupFailed(text: String, onRetry: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f),
        )
        AdaptiveTextButton(onClick = onRetry) { Text(stringResource(Res.string.schedule_runs_retry)) }
    }
}
