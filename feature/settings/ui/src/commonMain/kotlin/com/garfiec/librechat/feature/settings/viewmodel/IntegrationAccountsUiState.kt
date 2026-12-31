package com.garfiec.librechat.feature.settings.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch

/** An account's standing as the row words it. */
enum class IntegrationAccountState { ACTIVE, EXPIRED, NEEDS_RECONNECT, MISSING_PERMISSION }

/** One GitHub account the user connected. */
@Immutable
data class IntegrationAccountRow(
    val id: String,
    val name: String,
    val state: IntegrationAccountState,
    /** It serves pull request lookups, so the row offers to make it their default. */
    val servesPulls: Boolean,
    val isPullsDefault: Boolean,
    /** Re-consent is possible: some feature of its own is still offered. */
    val canReconnect: Boolean,
)

/** A one-shot message for the page's snackbar. */
enum class IntegrationAccountsNotice { CONNECT_FAILED, DEFAULT_FAILED, LOAD_FAILED }

/** Settings › Account's GitHub accounts (`/api/integrations`). */
@Immutable
data class IntegrationAccountsUiState(
    /** Upstream shows the GitHub entry when the user can sign in to one or already has one. */
    val visible: Boolean = false,
    val accounts: List<IntegrationAccountRow> = emptyList(),
    /** "Add account": the deployment offers a GitHub sign-in for pull requests. */
    val canAdd: Boolean = false,
    /** What events arrive from can be opened: the server runs events and this user may see them. */
    val eventConnections: Boolean = false,
    /** A sign-in or default change is out. */
    val busy: Boolean = false,
    val signIn: McpOAuthLaunch.InApp? = null,
    /** The account whose disconnect is being confirmed. */
    val confirmingDisconnect: IntegrationAccountRow? = null,
    val disconnecting: Boolean = false,
    val disconnectFailed: Boolean = false,
    val notice: IntegrationAccountsNotice? = null,
)
