package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.compositionLocalOf
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.handoff.HandoffTarget
import com.garfiec.librechat.core.model.media.iconImageUrl
import kotlin.jvm.JvmName

/**
 * Agent id to name, provided by [ChatRootContent] from the agents the chat loaded. Empty where the reader
 * has no agents list (the shared-chat viewer): an agent then reads as the generic "Agent".
 */
val LocalAgentNames = compositionLocalOf<Map<String, String>> { emptyMap() }

/** Agent id to its avatar's absolute URL, beside [LocalAgentNames]; an agent without one is absent. */
val LocalAgentAvatars = compositionLocalOf<Map<String, String>> { emptyMap() }

fun List<Agent>.namesById(): Map<String, String> =
    mapNotNull { agent -> agent.name?.takeIf { it.isNotBlank() }?.let { agent.id to it } }.toMap()

fun List<Agent>.avatarsById(serverUrl: String): Map<String, String> =
    mapNotNull { agent ->
        agent.avatarUrl?.takeIf { it.isNotBlank() }?.let { iconImageUrl(it, serverUrl) }?.let { agent.id to it }
    }.toMap()

/** Model specs offered as handoff targets, by their `model_spec__…` id. */
@JvmName("specTargetNamesById")
fun List<HandoffTarget>.namesById(): Map<String, String> =
    mapNotNull { target -> target.name?.takeIf { it.isNotBlank() }?.let { target.id to it } }.toMap()

@JvmName("specTargetAvatarsById")
fun List<HandoffTarget>.avatarsById(serverUrl: String): Map<String, String> =
    mapNotNull { target -> target.iconUrl?.let { iconImageUrl(it, serverUrl) }?.let { target.id to it } }.toMap()
