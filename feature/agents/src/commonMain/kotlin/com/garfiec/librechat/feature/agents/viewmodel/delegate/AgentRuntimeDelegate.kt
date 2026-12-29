package com.garfiec.librechat.feature.agents.viewmodel.delegate

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.model.AgentRuntimeBinding
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorStateHandle
import com.garfiec.librechat.feature.agents.viewmodel.RemoteAgentSummary
import com.garfiec.librechat.feature.agents.viewmodel.pickedRemoteAgent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the agent runs on: the pick itself, and the picked remote agent's description of itself. */
class AgentRuntimeDelegate(
    private val stateHandle: AgentEditorStateHandle,
    private val agentRepository: AgentRepository,
) {
    private val attempt = MutableStateFlow(0)

    fun start() {
        stateHandle.scope.launch {
            combine(
                stateHandle.stateFlow.map { it.pickedRemoteAgent()?.id }.distinctUntilChanged(),
                attempt,
            ) { id, _ -> id }.collectLatest { id ->
                stateHandle.update { copy(remoteSummary = id?.let { RemoteAgentSummary.Loading }) }
                if (id == null) return@collectLatest
                val summary = when (val result = agentRepository.getA2aAgent(id)) {
                    is Result.Success -> with(result.data) { RemoteAgentSummary.Loaded(name, description, host) }
                    else -> RemoteAgentSummary.Failed
                }
                stateHandle.update { copy(remoteSummary = summary) }
            }
        }
    }

    /** [id] null picks a model set up here. */
    fun onRuntimeSelected(id: String?) = stateHandle.update {
        // Picking what the agent already runs on puts its stored binding back.
        val stored = loadedAgent?.sdkRuntime?.takeIf { it.id == id }
        copy(runtimeBinding = stored ?: id?.let { AgentRuntimeBinding(it) }, modelMissingError = false)
    }

    fun retrySummary() = attempt.update { it + 1 }
}
