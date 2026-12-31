package com.garfiec.librechat.core.model.schedule

import com.garfiec.librechat.core.model.code.CodeWorkspaceSelection
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * `GET|POST /api/schedules/:id/mcp-consent` (v0.8.9-rc1, upstream `ScheduleMCPConsentView` in
 * `packages/data-provider/src/types/scheduleConsent.ts`): whether the owner has authorized the MCP
 * servers a schedule calls to run unattended, and the offer to (re)authorize them.
 *
 * [state] and [ScheduledMcpResource.credentialMode] are wire enums kept as strings: a value a newer
 * server adds degrades to a generic status or the raw text, never a decode failure. Mirrored by
 * hand (scripts/mirrors.json: schedule-mcp-consent-view).
 */
@Serializable
data class ScheduleMcpConsentView(
    /** One of [ScheduleMcpConsentState]. */
    val state: String = ScheduleMcpConsentState.MISSING,
    /** The current enrollment's revision; null when none was ever recorded. Revoke needs it. */
    val revision: String? = null,
    /** Epoch MILLISECONDS, not ISO: the absolute deadline of the current authorization. */
    val expiresAtMs: Long? = null,
    val targets: List<ScheduledMcpTarget> = emptyList(),
    /** What Confirm would authorize; null when there is nothing this deployment can offer. */
    val offer: ScheduleMcpConsentOffer? = null,
    /** The tools the stored grant allows, by server (0.9.0-rc1; absent before). */
    val allowed: Map<String, List<String>> = emptyMap(),
    /** Allowed tools whose definition changed since first use, by server: refused until confirmed again. */
    val changed: Map<String, List<String>> = emptyMap(),
    /** Allowed tools the stored grant asks the owner about before each use, by server. */
    val asking: Map<String, List<String>> = emptyMap(),
    /** The agents' tools that are not MCP tools: on offer, and allowed by the stored grant. */
    val tools: RunGrantTools = RunGrantTools(),
    /** The stored grant is for the whole agent, including what is added to it later. */
    val everything: Boolean = false,
    /** A scheduled run can pause for the owner's approval on this deployment. */
    val approval: Boolean = false,
    /** With no grant: the schedule's MCP tools are refused until the owner confirms. */
    val required: Boolean = false,
    /** With no grant and not yet [required]: when the operator's deadline makes it so (epoch ms). */
    val requireAfterMs: Long? = null,
    /** What saving the subject can renew; null where a save renews nothing. */
    val renewal: RunGrantRenewal? = null,
    /** A schedule's workspaces: its grant is refused without code execution. An event automation's never is, and sends none. */
    val codeWorkspaces: List<CodeWorkspaceSelection>? = null,
) {
    /**
     * [state], except that an agent with nothing to allow is missing no grant. The server's own list of
     * states says so already (upstream `shownState`); this one automation's view doesn't.
     */
    val shownState: String
        get() {
            val hasNothing = targets.isEmpty() && tools.offered.isEmpty() && tools.servers.isEmpty()
            val lacksGrant = state == ScheduleMcpConsentState.MISSING || state == ScheduleMcpConsentState.EXPIRED ||
                state == ScheduleMcpConsentState.REVOKED
            return if (hasNothing && lacksGrant) ScheduleMcpConsentState.UNSUPPORTED else state
        }
}

/** Never more than the stored grant allows, nor for longer. */
@Serializable
data class RunGrantRenewal(
    val lifetimeHours: Int = 0,
    /** The whole agent, which names no [tools]. */
    val everything: Boolean = false,
    /** Spelled as [RunGrantTools.allowed]. */
    val tools: List<String> = emptyList(),
)

@Serializable
data class RunGrantTools(
    val offered: List<String> = emptyList(),
    val allowed: List<String> = emptyList(),
    /** The MCP servers the agents use: where an MCP key in [offered] splits into tool and server. */
    val servers: List<String> = emptyList(),
)

/** Upstream `Constants`: an MCP tool key is `<tool>_mcp_<server>`; [MCP_ALL] stands for every tool on a server. */
const val MCP_DELIMITER = "_mcp_"
const val MCP_ALL = "sys__all__sys"

/** The `state` values of [ScheduleMcpConsentView]. */
object ScheduleMcpConsentState {
    const val MISSING = "missing"
    const val ACTIVE = "active"
    const val EXPIRED = "expired"
    const val REVOKED = "revoked"
    const val CHANGED = "changed"
    const val UNSUPPORTED = "unsupported"
}

@Serializable
data class ScheduleMcpConsentOffer(
    /** Sent back unchanged as `offerDigest`, binding the confirmation to what was shown. */
    val digest: String = "",
    val maxLifetimeHours: Int = 1,
    /** The grant may be made for the whole agent, not only tool by tool. Only ever `true`. */
    val everything: Boolean? = null,
    /** Sent back unchanged with the choice when present. */
    val workspaceDigest: String? = null,
)

@Serializable
data class ScheduledMcpTarget(
    val resource: ScheduledMcpResource = ScheduledMcpResource(),
    val permittedTools: List<ScheduledMcpToolSelection> = emptyList(),
)

@Serializable
data class ScheduledMcpResource(
    val serverName: String = "",
    val url: String = "",
    /** One of [ScheduledMcpCredentialMode]. */
    val credentialMode: String = "",
    val issuer: String? = null,
    val audience: String? = null,
    val scopes: List<String> = emptyList(),
)

/** The `credentialMode` values of [ScheduledMcpResource]. */
object ScheduledMcpCredentialMode {
    const val STORED_OAUTH = "stored_oauth"
    const val BROWSER_BEARER = "browser_bearer"
    const val RENEWABLE_OBO = "renewable_obo"
    const val RESOURCE_BEARER = "resource_bearer"
    const val STATIC = "static"
    const val ANONYMOUS = "anonymous"
}

@Serializable
data class ScheduledMcpToolSelection(
    val agentId: String = "",
    val tools: List<String> = emptyList(),
)

/**
 * Body of `POST /api/schedules/:id/mcp-consent`. The route's schema is `.strict()` and
 * `expectedRevision` is nullable but NOT optional: a first confirmation must send
 * `"expectedRevision": null`, and the network module's `explicitNulls = false` would drop a null
 * property. Hence a [JsonObject] built here rather than a data class.
 */
fun confirmScheduleMcpConsentBody(offerDigest: String, expectedRevision: String?, lifetimeHours: Int): JsonObject =
    JsonObject(
        mapOf(
            "offerDigest" to JsonPrimitive(offerDigest),
            "expectedRevision" to (expectedRevision?.let(::JsonPrimitive) ?: JsonNull),
            "lifetimeHours" to JsonPrimitive(lifetimeHours),
        ),
    )

/**
 * The owner's choice from an offer (0.9.0-rc1, upstream `consentChoice` in `runGrant.ts`): sent as
 * `authorization` with a create or an edit, or as the body of the consent confirm route through
 * [confirmRunGrantBody]. `allow` is always sent; with [everything] it is empty and [tools] is left
 * out. [ask] left out keeps what the stored grant asks about.
 */
@Serializable
data class ScheduleAuthorization(
    val offerDigest: String,
    val workspaceDigest: String? = null,
    /** The stored grant an edit of the same agent replaces; left out for a create or another agent. */
    val expectedRevision: String? = null,
    val lifetimeHours: Int,
    val allow: Map<String, List<String>>,
    val ask: Map<String, List<String>>? = null,
    val tools: List<String>? = null,
    val everything: Boolean? = null,
)

/** Body of `POST /api/schedules/mcp-consent/offer`: what a schedule of this agent could be allowed. */
@Serializable
data class ScheduleMcpOfferRequest(@SerialName("agent_id") val agentId: String)

/**
 * Body of `POST /api/schedules/:id/mcp-consent` on 0.9.0-rc1+: the route's strict schema requires
 * `expectedRevision`, null for a first grant, which `explicitNulls = false` would drop.
 */
fun confirmRunGrantBody(authorization: ScheduleAuthorization): JsonObject {
    val encoded = choiceJson.encodeToJsonElement(ScheduleAuthorization.serializer(), authorization).jsonObject
    return JsonObject(encoded + ("expectedRevision" to (authorization.expectedRevision?.let(::JsonPrimitive) ?: JsonNull)))
}

private val choiceJson = Json {
    encodeDefaults = false
    explicitNulls = false
}

/** Body of `DELETE /api/schedules/:id/mcp-consent`: the revision being revoked. */
@Serializable
data class RevokeScheduleMcpConsentRequest(val expectedRevision: String)
