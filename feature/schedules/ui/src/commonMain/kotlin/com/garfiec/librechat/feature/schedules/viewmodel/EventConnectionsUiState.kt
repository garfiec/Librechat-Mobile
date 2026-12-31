package com.garfiec.librechat.feature.schedules.viewmodel

import androidx.compose.runtime.Immutable
import com.garfiec.librechat.core.model.events.EventConnectionUsage
import com.garfiec.librechat.core.model.events.EventDeadLetter
import com.garfiec.librechat.core.model.events.EventProviders
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSetupConnection
import com.garfiec.librechat.core.model.events.EventSetupConnections
import com.garfiec.librechat.core.model.events.EventSource
import com.garfiec.librechat.core.model.events.EventSourceSecret
import com.garfiec.librechat.core.model.events.EventSources
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch

/** What events arrive from (0.9.0-rc1): connected accounts, webhook sources, and what only an admin sees. */
@Immutable
data class EventConnectionsUiState(
    val access: EventSetupAccess = EventSetupAccess(),
    /** [access] has been read. */
    val isLoaded: Boolean = false,
    /** The server has no event connections, or this user may not see them. */
    val notOffered: Boolean = false,
    val loadFailed: Boolean = false,
    /** Null while unread. */
    val setup: EventSetupConnections? = null,
    val connectionsFailed: Boolean = false,
    val sources: EventSources? = null,
    val sourcesFailed: Boolean = false,
    /** How many of the user's own automations use each connection, by its id; null where they can't have any. */
    val usedBy: Map<String, Int>? = null,
    /** Failed deliveries; null where they can't be seen or read. */
    val deadLetters: Int? = null,
    /** The web app's address, and who is signed in here: the account to finish a connection with there. */
    val server: String = "",
    val account: String = "",
    val userId: String? = null,
    /** GitHub accounts the user signed in to that no connection uses yet. */
    val unusedAccounts: List<GitHubAccount> = emptyList(),
    /** Signing in to GitHub adds an account to use. */
    val canSignIn: Boolean = false,
    /** The provider whose page was opened in the browser and hasn't answered with a connection. */
    val awaiting: String? = null,
    /** A connection that arrived from the browser, which everyone may use until it is restricted. */
    val arrived: EventSetupConnection? = null,
    /** Connecting, adding or minting is in flight: one at a time. */
    val isWorking: Boolean = false,
    /** Connections and sources a write is in flight for. */
    val busyIds: Set<String> = emptySet(),
    /** Why the open token or webhook form was refused. */
    val formError: EventSetupNotice? = null,
    val notice: EventSetupNotice? = null,
    /** Shown until the user says it is saved: the server never sends it again. */
    val secret: EventSourceSecret? = null,
    val removal: EventRemoval? = null,
    /** The page to open in the browser; one-shot. */
    val openUrl: String? = null,
    val signIn: McpOAuthLaunch.InApp? = null,
) {
    fun connectionsOf(provider: String): List<EventSetupConnection> = setup?.connections.orEmpty().filter { it.provider == provider }

    /** GitHub always; Linear once it is set up or used, or for whoever would connect it, to see what is missing. */
    val providers: List<String>
        get() = when {
            setup == null -> emptyList()
            connectionsOf(EventProviders.LINEAR).isNotEmpty() ||
                setup.setupOf(EventProviders.LINEAR)?.let { it.configured || access.manage } == true ->
                listOf(EventProviders.GITHUB, EventProviders.LINEAR)
            else -> listOf(EventProviders.GITHUB)
        }
}

@Immutable
data class GitHubAccount(val id: String, val name: String)

/** What is about to be removed, and what stops with it: [usage] is null while it is counted. */
@Immutable
data class EventRemoval(
    val connection: EventSetupConnection? = null,
    val source: EventSource? = null,
    val usage: EventConnectionUsage? = null,
    val usageFailed: Boolean = false,
) {
    val id: String get() = connection?.id ?: source?.id.orEmpty()
    val name: String get() = connection?.displayName ?: source?.name.orEmpty()
}

/** What a setup request came to, in the screen's words. [name] is the provider or the account it is about. */
@Immutable
data class EventSetupNotice(val kind: Kind, val name: String = "") {
    enum class Kind {
        FAILED,
        FORBIDDEN,
        INVALID,
        GONE,
        NOT_CONFIGURED,
        APP_REFUSED,
        UNREACHABLE,
        NOT_RECORDED,
        SOURCE_LIMIT,
        SOURCE_ROTATING,
        SOURCE_SINGLE,
        KIND_DISABLED,
        TOKEN_REFUSED,
        ACCOUNT_UNUSABLE,

        /** No answer came to a request that may have made a webhook source or a new secret. */
        SECRET_UNCONFIRMED,
        ROTATION_UNCONFIRMED,
        ADDED,
        LETTER_GONE,
        LETTER_NOT_REPEATABLE,
        LETTER_NOT_DISMISSABLE,
        QUEUE_UNAVAILABLE,
        LETTER_REPEATED,
        LETTER_DISMISSED,
    }
}

/** Deliveries the server gave up on, across everyone's automations. */
@Immutable
data class EventDeadLettersUiState(
    val letters: List<EventDeadLetter> = emptyList(),
    val total: Int = 0,
    val canManage: Boolean = false,
    val agentNames: Map<String, String> = emptyMap(),
    val isLoaded: Boolean = false,
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val busyIds: Set<String> = emptySet(),
    val notice: EventSetupNotice? = null,
) {
    val hasMore: Boolean get() = letters.size < total
}
