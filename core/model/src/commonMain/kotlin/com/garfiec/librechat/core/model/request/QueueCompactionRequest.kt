package com.garfiec.librechat.core.model.request

import kotlinx.serialization.Serializable

/** `POST /api/agents/chat/compact` (0.8.10-rc1): compact at the live run's next safe point. */
@Serializable
data class QueueCompactionRequest(
    val conversationId: String,
    /** The live run's epoch; a newer run under the same id answers 409 `RUN_REPLACED`. */
    val generationCreatedAt: Long,
)
