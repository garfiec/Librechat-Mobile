package com.garfiec.librechat.feature.chat.util

import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.media.iconImageUrl
import com.garfiec.librechat.core.model.request.NO_PARENT
import com.garfiec.librechat.feature.chat.viewmodel.HandoffAgentOption

/** The branch a session handoff copies: every row from the first to [anchor], oldest first. */
data class HandoffSelection(val anchor: String, val lineage: List<String>)

/**
 * The visible branch as a handoff selection (upstream `selectLineage`): the chat's own rows from its
 * first to its latest, each id a UUID, at most [MAX_HANDOFF_LINEAGE]. Null while a reply runs (the
 * latest row is not settled) or when the branch is partial or too long; the sheet then says so.
 */
fun handoffSelection(path: List<Message>, conversationId: String, isStreaming: Boolean): HandoffSelection? {
    if (isStreaming || path.isEmpty() || path.size > MAX_HANDOFF_LINEAGE) return null
    val first = path.first().parentMessageId
    if (first != null && first != NO_PARENT) return null
    val ids = path.map { message ->
        if (message.conversationId != conversationId || !UUID.matches(message.messageId)) return null
        message.messageId
    }
    if (ids.toSet().size != ids.size) return null
    return HandoffSelection(anchor = ids.last(), lineage = ids)
}

/** A saved agent a session can be handed to; anything else is ephemeral (upstream `isEphemeralAgentId`). */
fun List<Agent>.handoffTargets(): List<Agent> = filter { it.id.startsWith(SAVED_AGENT_PREFIX) }

/** [handoffTargets] as the picker draws them, by name. */
fun List<Agent>.handoffAgentOptions(serverUrl: String): List<HandoffAgentOption> = handoffTargets().map { agent ->
    HandoffAgentOption(
        id = agent.id,
        name = agent.name?.takeIf { it.isNotBlank() } ?: agent.id,
        avatarUrl = agent.avatarUrl?.takeIf { it.isNotBlank() }?.let { iconImageUrl(it, serverUrl) },
    )
}

const val MAX_HANDOFF_LINEAGE: Int = 64
private const val SAVED_AGENT_PREFIX = "agent_"
private val UUID = Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}")
