package com.garfiec.librechat.core.model.events

import com.garfiec.librechat.core.model.PermissionBits
import kotlinx.serialization.Serializable

/**
 * What the caller may do with event connections (0.9.0-rc1, `GET …/events/setup/access`), from system
 * grants and the agent events permission. The server checks each request again.
 */
@Serializable
data class EventSetupAccess(
    /** Sees connections, what uses them and failed deliveries. */
    val read: Boolean = false,
    /** Connects, suspends and removes, manages webhook sources, and sees everyone's activity. */
    val manage: Boolean = false,
    /** Sees the connections shared with them, and shares their own. Null from an older server. */
    val use: Boolean? = null,
) {
    val canList: Boolean get() = read || manage || use == true
}

/** Who owns a connection and what the caller may do with it. */
@Serializable
data class EventConnectionAccess(
    /** Its id for the permissions routes, which isn't the connection's own. */
    val resourceId: String,
    val owner: Owner? = null,
    /** [PermissionBits]. */
    val permissions: Int = 0,
) {
    @Serializable
    data class Owner(val id: String = "", val name: String? = null)
}

/** Shareable by its owner, or by whoever manages events. */
fun EventConnectionAccess?.canShare(access: EventSetupAccess): Boolean =
    this != null && (access.manage || PermissionBits.has(permissions, PermissionBits.SHARE))

/** A connection as its setup lists it (upstream `AdminConnection`). */
@Serializable
data class EventSetupConnection(
    val id: String,
    /** One of [EventProviders]. */
    val provider: String = "",
    val account: Account = Account(),
    val name: String? = null,
    /** `active`, or `suspended` while a manager or the provider holds it. */
    val status: String = ACTIVE,
    /** [EventConnectionKind], where it isn't the provider's own app. */
    val kind: String? = null,
    /** The user's GitHub account it runs on, where it isn't a pasted token. */
    val integration: String? = null,
    val access: EventConnectionAccess? = null,
    /** A manager holds it, whatever the provider does. Null from a server that doesn't tell them apart. */
    val operatorSuspended: Boolean? = null,
    /** Of a personal account: the webhooks made with it. */
    val hooks: List<EventHook>? = null,
) {
    @Serializable
    data class Account(val id: String = "", val name: String = "")

    val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: account.name
    val isActive: Boolean get() = status == ACTIVE

    /** What Resume can lift: one the provider suspended is resumed there. */
    val isHeld: Boolean get() = operatorSuspended ?: !isActive
    val isPersonal: Boolean get() = kind == EventConnectionKind.GITHUB_TOKEN

    /** Suspending stays with managers; its owner may remove a personal one. */
    fun canRemove(access: EventSetupAccess): Boolean =
        access.manage || (isPersonal && PermissionBits.has(this.access?.permissions ?: 0, PermissionBits.DELETE))

    companion object {
        const val ACTIVE = "active"
        const val SUSPENDED = "suspended"
    }
}

/** One webhook of a personal connection; the codes stay strings, so an unknown one still shows. */
@Serializable
data class EventHook(
    /** `owner/name`, or an organization's name alone. */
    val target: String = "",
    /** `active`, `pending` or `failed`. */
    val status: String = "",
    val error: String? = null,
    /** What the token lacks there, where GitHub said. */
    val need: String? = null,
)

/** A provider whose app can be installed. */
@Serializable
data class EventProviderSetup(
    val provider: String = "",
    /** The deployment has the app's settings, so an install can start. */
    val configured: Boolean = false,
    /** Where the provider posts its events. */
    val ingress: String = "",
    /** Null where it is the web app's own page (see [callbackOn]). */
    val callback: String? = null,
) {
    /** The callback URL to register on the provider's app, on the web app at [server]. */
    fun callbackOn(server: String): String = callback ?: "${server.trimEnd('/')}/events/connect/$provider"
}

@Serializable
data class EventSetupConnections(
    val connections: List<EventSetupConnection> = emptyList(),
    val ingress: String = "",
    val configured: Boolean = false,
    val providers: List<EventProviderSetup>? = null,
    /** The caller may add a GitHub account of their own. */
    val tokens: Boolean = false,
    /** A page that signs in with GitHub to add one, where the server offers its own. */
    val tokenSignIn: String? = null,
) {
    /** A server without the list describes GitHub alone. */
    fun setupOf(provider: String): EventProviderSetup? =
        (providers ?: listOf(EventProviderSetup(EventProviders.GITHUB, configured, ingress))).firstOrNull { it.provider == provider }
}

/** Body of `POST …/setup/connections/install`. */
@Serializable
data class InstallEventAppRequest(val provider: String)

/** [url] installs the provider's app; [authorize] connects one that is installed already. */
@Serializable
data class EventAppInstall(val url: String = "", val authorize: String = "")

/** What stops when a connection is suspended or removed, whoever owns it. */
@Serializable
data class EventConnectionUsage(val subscriptions: Int = 0, val watches: Int = 0)

@Serializable
data class MarkEventConnectionRequest(val status: String)

/** Body of `POST …/setup/tokens`: a pasted [token], or the caller's GitHub account by [integration]. */
@Serializable
data class AddEventTokenRequest(val token: String? = null, val integration: String? = null, val name: String? = null) {
    /** Never the token: a request ends up in logs and crash reports by its toString. */
    override fun toString(): String = "AddEventTokenRequest(integration=$integration, name=$name)"

    companion object {
        /** Upstream `CONNECTION_TOKEN_MAX_LENGTH` (scripts/mirrors.json: event-token-length). */
        const val TOKEN_MAX = 512
    }
}

/** A service that posts signed webhooks. */
@Serializable
data class EventSource(
    val id: String,
    val name: String = "",
    val status: String = EventSetupConnection.ACTIVE,
    /** Where the service posts them. */
    val url: String = "",
    /** It takes two secrets while the older one is being replaced. */
    val rotating: Boolean = false,
    val access: EventConnectionAccess? = null,
) {
    companion object {
        /** Upstream `CONNECTION_NAME_MAX_LENGTH` (scripts/mirrors.json: event-connection-name-length). */
        // Not NAME_MAX: that is a macro in Apple's headers, and the exported iOS header would not compile.
        const val MAX_NAME_LENGTH = 64
    }
}

@Serializable
data class EventSources(
    val sources: List<EventSource> = emptyList(),
    /** Events are on, so a source can be added. */
    val configured: Boolean = false,
    /** The most there may be; null while unknown. */
    val limit: Int? = null,
) {
    val isFull: Boolean get() = limit != null && sources.size >= limit
}

@Serializable
data class AddEventSourceRequest(val name: String)

/** A new source, or one given a new secret. The server never sends [secret] again. */
@Serializable
data class EventSourceSecret(val source: EventSource, val secret: String) {
    override fun toString(): String = "EventSourceSecret(source=${source.id})"
}

/** A delivery the server gave up on. Never the event's text. */
@Serializable
data class EventDeadLetter(
    val id: String,
    /** The event's type, where it has one. */
    val event: String? = null,
    val source: String? = null,
    val agentId: String? = null,
    val attempts: Int = 0,
    val code: String = "",
    val requeueable: Boolean = false,
    val dismissable: Boolean = false,
    val createdAt: String = "",
    val diedAt: String? = null,
)

@Serializable
data class EventDeadLetterPage(
    val letters: List<EventDeadLetter> = emptyList(),
    val total: Int = 0,
)

/** The codes the setup routes refuse with that the app words (scripts/mirrors.json: event-setup-errors). */
object EventSetupErrorCode {
    const val INVALID = "CONNECTION_INVALID"
    const val NOT_FOUND = "CONNECTION_NOT_FOUND"
    const val NOT_CONFIGURED = "CONNECTION_NOT_CONFIGURED"
    const val APP_REFUSED = "CONNECTION_APP_REFUSED"
    const val UNAVAILABLE = "CONNECTION_GITHUB_UNAVAILABLE"
    const val AUDIT = "CONNECTION_AUDIT_UNAVAILABLE"
    const val SOURCE_LIMIT = "CONNECTION_SOURCE_LIMIT"
    const val SOURCE_ROTATING = "CONNECTION_SOURCE_ROTATING"
    const val SOURCE_SINGLE = "CONNECTION_SOURCE_SINGLE"
    const val KIND_DISABLED = "CONNECTION_KIND_DISABLED"
    const val TOKEN_INVALID = "CONNECTION_TOKEN_INVALID"
    const val INTEGRATION_UNUSABLE = "CONNECTION_INTEGRATION_UNUSABLE"
    const val FORBIDDEN = "FORBIDDEN"
    const val LETTER_INVALID = "DEAD_LETTER_INVALID"
    const val LETTER_NOT_FOUND = "DEAD_LETTER_NOT_FOUND"
    const val LETTER_NOT_REQUEUEABLE = "DEAD_LETTER_NOT_REQUEUEABLE"
    const val LETTER_NOT_DISMISSABLE = "DEAD_LETTER_NOT_DISMISSABLE"
    const val LETTER_UNAVAILABLE = "DEAD_LETTER_UNAVAILABLE"
    const val LETTER_AUDIT = "DEAD_LETTER_AUDIT_UNAVAILABLE"
}
