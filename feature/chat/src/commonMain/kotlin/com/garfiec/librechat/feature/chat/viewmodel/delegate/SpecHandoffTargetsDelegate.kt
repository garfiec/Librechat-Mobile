package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.handoff.HandoffTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The model specs an agent can hand a chat to (`GET /api/agents/handoff-targets`, 0.8.10-rc1), read
 * once and only when a shown message hands off to one (`lc_transfer_to_model_spec__…`), so such a
 * card names the spec instead of the generic "Agent" (upstream `useTranscriptAgent`). A spec's graph
 * id is a server-side hash of its name, which the client cannot derive. A failed read is asked again
 * on the next change of messages, at most [MAX_ATTEMPTS] times.
 */
class SpecHandoffTargetsDelegate(
    private val scope: CoroutineScope,
    private val agentRepository: AgentRepository,
) {
    private val _targets = MutableStateFlow<List<HandoffTarget>>(emptyList())
    val targets: StateFlow<List<HandoffTarget>> = _targets.asStateFlow()

    private var loaded = false
    private var attempts = 0

    fun start(messages: Flow<List<Message>>) {
        scope.launch {
            messages.collect { current ->
                if (loaded || attempts >= MAX_ATTEMPTS || !current.handsOffToSpec()) return@collect
                attempts++
                val result = agentRepository.getHandoffTargets()
                if (result is Result.Success) {
                    loaded = true
                    _targets.value = result.data
                }
            }
        }
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}

private val SPEC_TRANSFER_PREFIX = ToolConstants.LC_TRANSFER_TO_PREFIX + ToolConstants.MODEL_SPEC_AGENT_PREFIX

/** A reply here hands off to a model spec. */
internal fun List<Message>.handsOffToSpec(): Boolean = any { message ->
    message.content?.any { part ->
        part.type == ContentType.TOOL_CALL &&
            (part.toolCall?.name ?: part.toolCall?.function?.name)?.startsWith(SPEC_TRANSFER_PREFIX) == true
    } == true
}
