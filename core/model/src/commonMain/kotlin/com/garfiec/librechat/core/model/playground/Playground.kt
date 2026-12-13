package com.garfiec.librechat.core.model.playground

import kotlinx.serialization.Serializable

/**
 * `GET /api/messages/playground/:conversationId` (0.8.10-rc1): whether the history can be written
 * now. [revision] is echoed by an insert; [reason] says why nothing can be ([REASON_BUSY] passes
 * once the reply ends); [covered] are messages a saved summary includes, which take no insert below.
 */
@Serializable
data class PlaygroundState(
    val revision: String? = null,
    val reason: String? = null,
    val covered: List<String> = emptyList(),
)

/** Who a written assistant turn is credited to: the chat's endpoint, model (agent id) and spec. */
@Serializable
data class PlaygroundSelection(
    val endpoint: String,
    val model: String,
    val spec: String? = null,
)

/**
 * `POST /api/messages/playground/:conversationId`: a turn written below [parentMessageId]. The
 * network layer writes the body by hand: the schema is strict and requires `revision` even when null.
 * [requestId] is a UUID kept across retries of the same draft, so a repeat is not written twice.
 */
data class PlaygroundInsertRequest(
    val requestId: String,
    val revision: String?,
    val role: String,
    val text: String,
    val parentMessageId: String,
    /** Sent only for an assistant turn. */
    val selection: PlaygroundSelection? = null,
)

/** The written turn's id. A refusal is a 409 `{ code }` instead. */
@Serializable
data class PlaygroundInsertResponse(val messageId: String)

object PlaygroundRole {
    const val USER = "user"
    const val ASSISTANT = "assistant"
}

/** History codes the playground routes and `GET /api/messages` answer with (409 `{ code }`). */
const val REASON_BUSY = "conversation_busy"
const val REASON_STALE = "playground_stale"
const val REASON_COMPACTED = "compaction_history_locked"
const val REASON_AGENT_LOCKED = "agent_history_locked"
const val REASON_ASSISTANTS_LOCKED = "assistants_history_locked"
