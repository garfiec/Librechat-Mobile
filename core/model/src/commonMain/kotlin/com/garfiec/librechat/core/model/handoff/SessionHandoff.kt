package com.garfiec.librechat.core.model.handoff

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Session handoff (0.8.10-rc1, `/api/agents/session-handoff`): the chat's selected branch up to
 * [anchor] is copied into a new chat that [targetAgent] continues from [input]. Strict on the server:
 * [lineage] is the branch from its first row to [anchor] (at most 64 UUIDs, no repeats, ending at the
 * anchor), [targetAgent] a saved agent's id, and [input] at most 64 KiB and not blank.
 */
@Serializable
data class HandoffDraft(
    val conversationId: String,
    val anchor: String,
    val lineage: List<String>,
    val targetAgent: String,
    val input: String,
)

/** One row of the transcript a proposal would copy, as the server read it. */
@Serializable
data class HandoffTranscriptMessage(
    val messageId: String,
    val sender: String? = null,
    val isCreatedByUser: Boolean = false,
    val text: String = "",
    val parts: List<String> = emptyList(),
)

/** `POST …/proposals`: the handle to confirm within five minutes, and the transcript it would copy. */
@Serializable
data class HandoffProposal(
    val id: String,
    val messages: List<HandoffTranscriptMessage> = emptyList(),
)

/** `POST …/confirmations` body. */
@Serializable
data class HandoffConfirmationRequest(val id: String, val input: String)

/**
 * `POST …/confirmations`: `{status: "started", conversationId}` when the target agent's run was
 * admitted (the response is the agents chat start), or `{copied}` when only the copy was made.
 */
@Serializable
data class HandoffConfirmation(
    val status: String? = null,
    val conversationId: String? = null,
    val copied: String? = null,
) {
    val admitted: Boolean get() = status != null
}

/** `GET …/receipts/:id`. */
@Serializable
data class HandoffReceipt(
    val status: String = HandoffReceiptStatus.PENDING,
    val conversationId: String? = null,
)

object HandoffReceiptStatus {
    const val PENDING = "pending"
    const val COPIED = "copied"
    const val SETTLED = "settled"
}

/** The `code` of a refused handoff request. */
object HandoffErrorCode {
    /** 403: not the owner, the target is not one the caller may use, or specs are enforced. */
    const val DENIED = "HANDOFF_DENIED"

    /** 400: the draft or confirmation failed the server's schema. */
    const val INVALID = "HANDOFF_INVALID"

    /** 409: the proposal is not copied yet (already being confirmed, or expired mid-way). */
    const val UNCONFIRMED = "HANDOFF_UNCONFIRMED"

    /** 503: the handoff store failed. */
    const val UNAVAILABLE = "HANDOFF_UNAVAILABLE"
}

/** `GET /api/agents/handoff-targets` (0.8.10-rc1): a model spec offered as an agent's handoff target. */
@Serializable
data class HandoffTarget(
    /** `model_spec__<hash>`, the id an agent's handoff edge names. */
    val id: String,
    val name: String? = null,
    val provider: String? = null,
    val model: String? = null,
    /** `{filepath, source}` from the spec's `iconURL`, else null. */
    val avatar: JsonElement? = null,
) {
    val iconUrl: String?
        get() = ((avatar as? JsonObject)?.get("filepath") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
}
