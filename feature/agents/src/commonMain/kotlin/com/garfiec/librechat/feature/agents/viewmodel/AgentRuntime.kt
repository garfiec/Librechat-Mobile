package com.garfiec.librechat.feature.agents.viewmodel

import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.A2aAgentOption
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentSubagentsConfig
import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.request.CreateAgentRequest
import com.garfiec.librechat.core.model.request.UpdateAgentRequest
import com.garfiec.librechat.feature.agents.components.model.AgentArtifactsChoice
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

// What an agent runs on. MIRRORED from upstream `SidePanel/Agents/remote.ts` (scripts/mirrors.json).

private fun AgentEditorUiState.remoteOptions(): List<A2aAgentOption> =
    if (isRemoteRuntimeSupported) endpointConfigs["agents"]?.a2aAgents.orEmpty() else emptyList()

/** The remote agent the form has picked, when it is one this user may pick. */
internal fun AgentEditorUiState.pickedRemoteAgent(): A2aAgentOption? =
    runtimeBinding?.let { binding -> remoteOptions().find { it.id == binding.id } }

private fun AgentEditorUiState.isRuntimeChanged(): Boolean = runtimeBinding?.id != loadedAgent?.sdkRuntime?.id

/** Null when there is nothing to pick and the agent runs on a model set up here. */
internal fun AgentEditorUiState.agentRuntimeView(): AgentRuntimeView? {
    val options = remoteOptions()
    val binding = runtimeBinding
    if (!isRemoteRuntimeSupported || (options.isEmpty() && binding == null)) return null
    val picked = pickedRemoteAgent()
    val isSwitching = picked != null && isRuntimeChanged()
    return AgentRuntimeView(
        options = options,
        picked = picked,
        unlistedId = binding?.id.takeIf { picked == null },
        summary = remoteSummary.takeIf { picked != null },
        isSwitching = isSwitching,
        conflicts = when {
            picked == null -> emptyList()
            isSwitching -> formConflicts()
            else -> loadedAgent.storedConflicts()
        },
        showsLocalSettings = showsLocalSettings(),
    )
}

/** A stored remote agent's refused settings stay in sight, so that they can be removed. */
internal fun AgentEditorUiState.showsLocalSettings(): Boolean =
    pickedRemoteAgent() == null || (!isRuntimeChanged() && loadedAgent.storedConflicts().isNotEmpty())

private fun AgentEditorUiState.formConflicts(): List<RemoteConflict> = buildList {
    if (buildToolsList(this@formConflicts).hasTools()) add(RemoteConflict.TOOLS)
    if (skillsEnabled) add(RemoteConflict.SKILLS)
    if (capabilities.artifactsMode != null) add(RemoteConflict.ARTIFACTS)
    if (subagentsEnabled) add(RemoteConflict.SUBAGENTS)
    if (handoffEdges.isNotEmpty() || unparsedHandoffEdges.isNotEmpty()) add(RemoteConflict.HANDOFFS)
    if (chainAgentIds.isNotEmpty()) add(RemoteConflict.CHAIN)
}

private fun Agent?.storedConflicts(): List<RemoteConflict> = buildList {
    val agent = this@storedConflicts ?: return@buildList
    if (agent.tools.orEmpty().hasTools()) add(RemoteConflict.TOOLS)
    if (agent.subagents?.enabled == true) add(RemoteConflict.SUBAGENTS)
    if (!agent.edges.isNullOrEmpty()) add(RemoteConflict.HANDOFFS)
    if (!agent.agentIds.isNullOrEmpty()) add(RemoteConflict.CHAIN)
}

/** A remote agent asks the user its own questions through the ask tool, so that one may stay. */
private fun List<String>.hasTools(): Boolean = any { it != ToolConstants.ASK_USER_QUESTION }

// What blocks a Save on the Git identity and the linked prompt, neither of them while a remote agent hides its section.

internal fun AgentEditorUiState.isGitIdentityRefused(): Boolean =
    showsLocalSettings() && isCodeGitIdentityShown() && !code.isGitIdentityValid()

internal fun AgentEditorUiState.isInstructionsPromptRefused(): Boolean =
    pickedRemoteAgent() == null && isInstructionsPromptMissing

/** Switched back to a model set up here without one: the server would run the runtime's id as a model. */
internal fun AgentEditorUiState.isModelMissing(): Boolean =
    runtimeBinding == null && loadedAgent?.sdkRuntime != null && model.isBlank()

/**
 * [request] with what the save says about where the agent runs. The binding goes out only when it
 * changed, so an editor whose role may not use it can still save the rest; only a switch to a remote
 * agent clears what that agent can't run with.
 */
internal fun AgentEditorUiState.withRuntime(request: UpdateAgentRequest): UpdateAgentRequest {
    val binding = runtimeBinding ?: return if (isRuntimeChanged()) request.copy(sdkRuntime = JsonNull) else request
    val stored = request.copy(
        provider = request.provider ?: MODEL_LESS_PROVIDER,
        model = request.model ?: binding.id,
    )
    val isRemote = pickedRemoteAgent() != null
    if (!isRuntimeChanged()) {
        // An attached file would switch its tool on again, which the remote agent can't have.
        val kept = loadedAgent?.tools.orEmpty().toSet()
        return if (isRemote) stored.copy(tools = stored.tools?.filter { it in kept }) else stored
    }
    val bound = stored.copy(sdkRuntime = Json.encodeToJsonElement(binding))
    return if (!isRemote) {
        bound
    } else {
        bound.copy(
            tools = emptyList(),
            edges = emptyList(),
            agentIds = emptyList(),
            artifacts = "",
            toolOptions = JsonObject(emptyMap()),
            subagents = AgentSubagentsConfig(enabled = false),
            skillsEnabled = false,
            skillsScope = SKILLS_SCOPE_NONE,
            skillAuthoringEnabled = false,
            memoryScope = MEMORY_SCOPE_USER,
            statefulCodeSessions = false,
        )
    }
}

internal fun AgentEditorUiState.withRuntime(request: CreateAgentRequest): CreateAgentRequest {
    val binding = runtimeBinding ?: return request
    return request.copy(
        sdkRuntime = binding,
        provider = request.provider ?: MODEL_LESS_PROVIDER,
        model = request.model ?: binding.id,
        tools = null,
        edges = null,
        agentIds = null,
        artifacts = null,
        toolOptions = null,
        subagents = AgentSubagentsConfig(enabled = false),
        skills = null,
        skillsEnabled = false,
        skillsScope = SKILLS_SCOPE_NONE,
        skillAuthoringEnabled = false,
        memoryScope = MEMORY_SCOPE_USER,
        statefulCodeSessions = false,
    )
}

/** What an agent without a model is stored under: the server keeps no agent without the pair. */
private const val MODEL_LESS_PROVIDER = "openAI"
private const val SKILLS_SCOPE_NONE = "none"

// --- Memory choice and caller switches: each is sent only when the user changed it. ---

/** The form after the user picks [choice] (upstream `getMemoryFields`). */
internal fun AgentEditorUiState.withMemoryChoice(choice: AgentMemoryChoice): AgentEditorUiState = copy(
    memoryAccess = if (choice == AgentMemoryChoice.NONE) MEMORY_ACCESS_NONE else MEMORY_ACCESS_READ,
    selectedTools = (selectedTools - ToolConstants.MEMORY) +
        if (choice == AgentMemoryChoice.UPDATE) listOf(ToolConstants.MEMORY) else emptyList(),
)

/** The form after the user picks [choice]: the library and the in-chat mode exclude each other, as on web. */
internal fun AgentEditorUiState.withArtifactsChoice(choice: AgentArtifactsChoice): AgentEditorUiState = copy(
    selectedTools = (selectedTools - ToolConstants.ARTIFACT_TOOLS) +
        if (choice == AgentArtifactsChoice.LIBRARY) listOf(ToolConstants.ARTIFACT_TOOLS) else emptyList(),
    capabilities = capabilities.copy(
        artifactsMode = if (choice == AgentArtifactsChoice.IN_CHAT) capabilities.artifactsMode ?: ArtifactsMode.DEFAULT else null,
    ),
)

internal fun AgentEditorUiState.memoryAccessWrite() =
    if (!isMemoryOffered || memoryAccess == loadedAgent?.memoryAccess) {
        null
    } else {
        memoryAccess?.let(::JsonPrimitive) ?: JsonNull
    }

/** An agent that gets no memories has no pool of its own either. */
internal fun AgentEditorUiState.memoryScopeWrite(): String? {
    if (!isMemoryOffered) return null
    val scope = if (memoryChoice == AgentMemoryChoice.NONE) MEMORY_SCOPE_USER else memoryScope ?: MEMORY_SCOPE_USER
    return scope.takeIf { it != (loadedAgent?.memoryScope ?: MEMORY_SCOPE_USER) }
}

internal fun AgentEditorUiState.parameterOverridesWrite(): Boolean? =
    allowParameterOverrides.takeIf { isCallerSettingsSupported && it != loadedAgent?.allowParameterOverrides }

internal fun AgentEditorUiState.callerInstructionsWrite(): Boolean? =
    allowCallerInstructions.takeIf { isCallerSettingsSupported && it != loadedAgent?.allowCallerInstructions }
