package com.garfiec.librechat.feature.settings.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.ApiKey
import com.garfiec.librechat.core.ui.grant.RunGrantSheetState

@Immutable
data class ApiKeysUiState(
    val keys: List<ApiKey> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val error: String? = null,
    val showCreateDialog: Boolean = false,
    val isCreating: Boolean = false,
    val createdKey: ApiKey? = null,
    val deletingKeyId: String? = null,
    /** The server can limit a new key to the chats it takes part in; the create dialog offers it. */
    val canLimitToOwnChats: Boolean = false,
    /**
     * The server limits a key's runs to the MCP tools its owner granted per agent (`grants: true`):
     * the page says so, and each key offers its grants.
     */
    val mcpGrantsRequired: Boolean = false,
    /** The open MCP access sheet of one key; null while it is closed. */
    val grant: ApiKeyGrantUiState? = null,
    /** Why the last load of the list failed; the page shows it in place of an empty list. */
    val loadFailure: ApiKeysLoadFailure? = null,
)

@Immutable
sealed interface ApiKeysLoadFailure {
    /** The server has no API keys route (404). */
    data object NotSupported : ApiKeysLoadFailure

    /** Any other failure, with the server's or client's message when there is one. Retry reloads. */
    data class Failed(val message: String?) : ApiKeysLoadFailure
}

/** A key's MCP access sheet (web `ApiKeys/KeyGrant.tsx`): an agent picked, then that agent's grant. */
@Immutable
data class ApiKeyGrantUiState(
    val keyId: String,
    val keyName: String,
    /** The agents the key could run; null until read. */
    val agents: List<ApiKeyAgentOption>? = null,
    val agentsLoading: Boolean = true,
    /** The list couldn't be read and there is none to show: the sheet offers Retry. */
    val agentsFailed: Boolean = false,
    val selectedAgentId: String? = null,
    /** The picked agent's grant, exactly as the server last reported it. */
    val consent: RunGrantSheetState? = null,
)

/** One agent in the picker: its name, else its id. */
@Immutable
data class ApiKeyAgentOption(val id: String, val label: String)
