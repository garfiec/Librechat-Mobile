package com.garfiec.librechat.feature.schedules.screen

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.events.EventConnectionAccess
import com.garfiec.librechat.core.model.events.EventConnectionKind
import com.garfiec.librechat.core.model.events.EventConnectionUsage
import com.garfiec.librechat.core.model.events.EventDeadLetter
import com.garfiec.librechat.core.model.events.EventHook
import com.garfiec.librechat.core.model.events.EventProviderSetup
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSetupConnections
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.EventSources
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.schedules.viewmodel.EventConnectionsUiState
import com.garfiec.librechat.feature.schedules.viewmodel.EventDeadLettersUiState
import com.garfiec.librechat.feature.schedules.viewmodel.EventRemoval

@PreviewNarrowScreens
@Composable
private fun EventConnectionsMaterialPreview() = EventConnectionsHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun EventConnectionsGlassPreview() = EventConnectionsHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun ConnectProviderPreview() = LibreChatTheme(darkTheme = true) {
    ConnectProviderSheet(EventProviders.GITHUB, previewState, onConnect = {}, onDismiss = {})
}

@PreviewNarrowScreens
@Composable
private fun AddTokenPreview() = LibreChatTheme(darkTheme = true) {
    AddTokenSheet(previewState, onAdd = { _, _ -> }, onDismiss = {})
}

@PreviewNarrowScreens
@Composable
private fun SourceSecretPreview() = LibreChatTheme(darkTheme = true) {
    SourceSecretSheet(EventSourceSecret(buildServer, "whsec_c2FtcGxlLXNlY3JldC1ub3QtcmVhbA=="), onSave = {})
}

@PreviewNarrowScreens
@Composable
private fun RemovalPreview() = LibreChatTheme(darkTheme = true) {
    RemovalDialog(EventRemoval(connection = acme, usage = EventConnectionUsage(3, 1)), onConfirm = {}, onDismiss = {})
}

@PreviewNarrowScreens
@Composable
private fun DeadLettersPreview() = LibreChatTheme(darkTheme = true) {
    EventDeadLettersContent(
        uiState = EventDeadLettersUiState(
            letters = listOf(
                EventDeadLetter(
                    id = "d1",
                    event = "github.pull_request_review.submitted",
                    agentId = "a1",
                    attempts = 5,
                    code = "agent_unavailable",
                    requeueable = true,
                    dismissable = true,
                    createdAt = "2026-12-10T09:00:02.000Z",
                ),
            ),
            total = 24,
            canManage = true,
            agentNames = mapOf("a1" to "Support helper"),
            isLoaded = true,
        ),
        actions = EventDeadLettersActions(),
        snackbarHostState = SnackbarHostState(),
    )
}

@Composable
private fun EventConnectionsHost(style: UiStyle) = LibreChatTheme(darkTheme = true, uiStyle = style) {
    EventConnectionsContent(previewState, EventConnectionsActions(), SnackbarHostState())
}

private val access = EventConnectionAccess("r1", EventConnectionAccess.Owner("u1", "Mona"), permissions = 15)

private val acme = EventSetupConnection(
    id = "c1",
    provider = EventProviders.GITHUB,
    account = EventSetupConnection.Account("1", "acme"),
    access = access,
)

private val personal = acme.copy(
    id = "c2",
    account = EventSetupConnection.Account("2", "mona"),
    kind = EventConnectionKind.GITHUB_TOKEN,
    status = EventSetupConnection.SUSPENDED,
    hooks = listOf(
        EventHook("mona/storefront", "active"),
        EventHook("mona/a-repository-with-a-long-name", "failed", error = "forbidden", need = "repository_hooks"),
    ),
)

private val buildServer =
    EventSource("s1", "Build server", url = "https://chat.example.com/api/events/s1", rotating = true, access = access)

private val previewState = EventConnectionsUiState(
    access = EventSetupAccess(read = true, manage = true, use = true),
    isLoaded = true,
    setup = EventSetupConnections(
        connections = listOf(acme, personal),
        providers = listOf(
            EventProviderSetup(EventProviders.GITHUB, configured = true, ingress = "https://chat.example.com/api/events/github"),
        ),
        tokens = true,
    ),
    sources = EventSources(listOf(buildServer), configured = true, limit = 20),
    usedBy = mapOf("c1" to 3),
    deadLetters = 2,
    server = "https://chat.example.com",
    account = "mona@example.com",
    canSignIn = true,
    arrived = acme,
)
