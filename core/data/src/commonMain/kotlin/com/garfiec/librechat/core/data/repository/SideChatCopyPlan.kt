package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.model.request.CreateMessageRequest
import com.garfiec.librechat.core.model.request.NO_PARENT
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Turns a conversation's stored messages into the writes that copy one path of it into another
 * conversation.
 */
internal object SideChatCopyPlan {

    /**
     * The messages from the root to [tipMessageId], oldest first, following parent links; null when
     * the tip or any message on the way is missing, or the links loop.
     */
    fun pathTo(messages: List<JsonObject>, tipMessageId: String): List<JsonObject>? {
        val byId = messages.associateBy { it.string(MESSAGE_ID) }
        val path = mutableListOf<JsonObject>()
        val seen = mutableSetOf<String>()
        var id: String? = tipMessageId
        while (id != null && id != NO_PARENT) {
            if (!seen.add(id)) return null
            val message = byId[id] ?: return null
            path += message
            id = message.string(PARENT_MESSAGE_ID)
        }
        return path.reversed()
    }

    /**
     * The writes that copy [path] into [conversationId] as a chain under [parentInCopy]: each
     * message gets a new id from [newId] and the previous copy as its parent. Every write is marked
     * temporary.
     */
    fun requests(
        path: List<JsonObject>,
        conversationId: String,
        parentInCopy: String,
        newId: () -> String,
    ): List<CreateMessageRequest> {
        var parent = parentInCopy
        return path.map { source ->
            val id = newId()
            CreateMessageRequest(
                conversationId = conversationId,
                messageId = id,
                parentMessageId = parent,
                isCreatedByUser = (source[IS_CREATED_BY_USER] as? JsonPrimitive)?.booleanOrNull == true,
                text = source.string(TEXT).orEmpty(),
                isTemporary = true,
                content = source.element(CONTENT),
                files = source.element(FILES),
                quotes = source.element(QUOTES),
                sender = source.string(SENDER),
                endpoint = source.string(ENDPOINT),
                model = source.string(MODEL),
                iconURL = source.string(ICON_URL),
            ).also { parent = id }
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.element(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }

    private const val MESSAGE_ID = "messageId"
    private const val PARENT_MESSAGE_ID = "parentMessageId"
    private const val IS_CREATED_BY_USER = "isCreatedByUser"
    private const val TEXT = "text"
    private const val CONTENT = "content"
    private const val FILES = "files"
    private const val QUOTES = "quotes"
    private const val SENDER = "sender"
    private const val ENDPOINT = "endpoint"
    private const val MODEL = "model"
    private const val ICON_URL = "iconURL"
}
