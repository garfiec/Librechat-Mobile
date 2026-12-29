package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.request.EphemeralAgent
import kotlinx.serialization.json.JsonObject

/**
 * Side chats: questions about a chat answered without adding them to it. LibreChat saves every turn
 * into some conversation, so a side chat asks in a hidden copy of the chat's active path, which the
 * server turns into the same prompt (and so the same prompt cache) as the chat's own next turn.
 *
 * The copy is a temporary chat seeded through `POST /api/messages`: never listed, and expired by the
 * server if the app dies before deleting it. A server without that route gets an archived fork.
 */
interface SideChatRepository {

    /** Copies [sourceConversationId]'s path ending at [tipMessageId] into a new hidden conversation. */
    suspend fun createCopy(
        sourceConversationId: String,
        tipMessageId: String,
        settings: SideChatTurnSettings,
    ): Result<SideChatCopy>

    /**
     * Brings [copy] up to [tipMessageId]: appends the source's newer messages when the tip continues
     * the copied path, else makes a new copy. Side threads already in [copy] keep working either way,
     * so [copy] is never deleted here: [discard] it when the chat is left.
     */
    suspend fun updateCopy(
        copy: SideChatCopy,
        sourceConversationId: String,
        tipMessageId: String,
        settings: SideChatTurnSettings,
    ): Result<SideChatCopy>

    /** Deletes [copy], or leaves it for [sweepLeftovers] when that can't be done now. */
    suspend fun discard(copy: SideChatCopy)

    /** Deletes the active account's copies an earlier run left behind. */
    suspend fun sweepLeftovers()
}

/**
 * What a side chat's turns send, taken from the main chat's next turn: anything that differs (tools,
 * instructions, project) changes the prompt's start, which loses the prompt cache and the context.
 */
data class SideChatTurnSettings(
    val endpoint: String,
    val model: String?,
    val endpointType: String? = null,
    val key: String? = null,
    val modelDisplayLabel: String? = null,
    val agentId: String? = null,
    val spec: String? = null,
    val ephemeralAgent: EphemeralAgent? = null,
    val modelParams: JsonObject? = null,
    /** The provider's built-in search, which adds a tool to the prompt (LibreChat's rides in [ephemeralAgent]). */
    val webSearch: Boolean = false,
    /** The main chat's project: a copy outside it would lose the project's instructions. */
    val chatProjectId: String? = null,
)

/** A copy of a chat's path, hidden unless [saved], belonging to [accountId]'s server. */
data class SideChatCopy(
    val accountId: AccountId,
    val conversationId: String,
    /** The copy's message the next side question attaches to, and "New side chat" returns to. */
    val headMessageId: String,
    /** The source's message that [headMessageId] copies; a grown source is appended from here. */
    val sourceHeadMessageId: String,
    /** An archived fork rather than a seeded temporary chat: nothing can be appended to it. */
    val isFork: Boolean,
    /** An ordinary chat in the user's list (`SideChatStorage.SAVED`): never expired, never discarded. */
    val saved: Boolean = false,
)
