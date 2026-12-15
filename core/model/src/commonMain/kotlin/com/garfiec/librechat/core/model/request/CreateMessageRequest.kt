package com.garfiec.librechat.core.model.request

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * Body of `POST /api/messages/:conversationId`, which stores a message as given, with no model call.
 *
 * [conversationId] repeats the path's: v0.8.4 reads it from the body only. [isTemporary] has no
 * default so it is always sent: the server stamps the temporary-chat expiry on the row only when the
 * request says so. [content], [files] and [quotes] are the stored message's own JSON, passed through
 * untouched, so the server rebuilds the same prompt from the copy as from the original.
 */
@Serializable
data class CreateMessageRequest(
    val conversationId: String,
    val messageId: String,
    val parentMessageId: String,
    val isCreatedByUser: Boolean,
    val text: String,
    val isTemporary: Boolean,
    val content: JsonElement? = null,
    val files: JsonElement? = null,
    val quotes: JsonElement? = null,
    val sender: String? = null,
    val endpoint: String? = null,
    val model: String? = null,
    val iconURL: String? = null,
)
