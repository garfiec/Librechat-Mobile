package com.garfiec.librechat.core.model.exhibits

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** `exhibitsLive` of the startup config (0.9.0-rc1): how long a page may use a result, and how soon it may ask again. */
@Serializable
data class LiveSettings(val cacheSeconds: Int = 0, val minRefreshSeconds: Int = 0)

/** Why a call of a live page has no result (upstream `TLiveCode`). */
object LiveCode {
    const val OFF = "off"
    const val NOT_ALLOWED = "not_allowed"
    const val DECLINED = "declined"
    const val NEEDS_CONNECTION = "needs_connection"
    const val SIGN_IN = "sign_in"
    const val BUSY = "busy"
    const val TOO_LARGE = "too_large"
    const val INVALID_PARAMS = "invalid_params"
    const val FAILED = "failed"

    /** Repeating these brings nothing until the person or the page has changed something. */
    val FINAL = setOf(OFF, DECLINED, NOT_ALLOWED, INVALID_PARAMS, NEEDS_CONNECTION, SIGN_IN, TOO_LARGE)
}

/** A person named in a [LiveQuestion]; [name] is null when it is not known. */
@Serializable
data class LivePerson(val id: String = "", val name: String? = null)

/** `GET|POST /api/artifacts/:id/versions/:n/consent`: what the page wants to read as [user]. */
@Serializable
data class LiveQuestion(
    val user: String,
    val maker: LivePerson = LivePerson(),
    /** Whoever published the version, and so wrote what the page does. */
    val publisher: LivePerson = LivePerson(),
    val isCopy: Boolean = false,
    val publishedAt: String = "",
    val offers: List<LiveOffer> = emptyList(),
    /** Calls the server can't offer now. */
    val missing: List<LiveMissing> = emptyList(),
    val isAnswered: Boolean = false,
    /** Sent back with the answer, which the server refuses when anything has changed since. */
    val stamp: String,
)

/** One call the page may make, complete: consent covers exactly this. */
@Serializable
data class LiveOffer(
    val name: String,
    val server: String,
    val tool: String,
    /** The values the version fixes. */
    val arguments: JsonObject = JsonObject(emptyMap()),
    /** The values the page chooses, by name. */
    val params: Map<String, LiveParam> = emptyMap(),
    /** `deployment`, `viewer` or `other`. */
    val owner: String = OWNER_OTHER,
    val ownerName: String? = null,
    /** One account reads for everybody. */
    val isShared: Boolean = false,
    /** The server is given the person's company sign-in. */
    val getsSignIn: Boolean = false,
    /** `reads`, or `silent` for a tool that does not say whether it changes something. */
    val kind: String = KIND_SILENT,
    val isAllowed: Boolean = false,
) {
    companion object {
        const val OWNER_DEPLOYMENT = "deployment"
        const val OWNER_VIEWER = "viewer"
        const val OWNER_OTHER = "other"
        const val KIND_READS = "reads"
        const val KIND_SILENT = "silent"
    }
}

/** What the page may choose for a value: `enum` has [values], `date` and `integer` have [min] and [max]. */
@Serializable
data class LiveParam(
    val type: String,
    val values: List<JsonPrimitive> = emptyList(),
    val min: JsonPrimitive? = null,
    val max: JsonPrimitive? = null,
)

@Serializable
data class LiveMissing(val name: String, val server: String, val code: String = LiveCode.FAILED)

/** [allow] replaces what was allowed before. */
@Serializable
data class LiveConsentRequest(val stamp: String, val allow: List<String>)

/** `DELETE /api/artifacts/:id/consent`, for the account the person sees. */
@Serializable
data class WithdrawLiveRequest(val user: String)

@Serializable
data class LiveWithdrawal(
    /** Another account is signed in now; nothing was withdrawn. */
    val isForeign: Boolean = false,
)

/** `POST /api/artifacts/:id/versions/:n/calls`: 1 to 10 calls. */
@Serializable
data class LiveCallsRequest(val calls: List<LiveCallRequest>)

@Serializable
data class LiveCallRequest(val name: String, val params: Map<String, JsonPrimitive>)

/** A line of the calls' NDJSON answer: first `{user}`, then one for each call by its [index]. */
@Serializable
data class LiveCallLine(
    val user: String? = null,
    val index: Int? = null,
    val ok: Boolean = false,
    /** Passed on to the page as it came. */
    val result: JsonElement? = null,
    val code: String = LiveCode.FAILED,
    val isFinal: Boolean = false,
)
