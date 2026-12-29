package com.garfiec.librechat.feature.agents.viewmodel

import com.garfiec.librechat.core.model.A2aAgentOption
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.AgentRuntimeBinding
import com.garfiec.librechat.core.model.AgentSubagentsConfig
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.feature.agents.components.model.AgentArtifactsChoice
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test

/** What a save says about where the agent runs, what it does with memories and what its callers may change. */
class AgentRuntimeTest {

    private val travel = AgentRuntimeBinding("travel")
    private val local = Agent(
        id = "agent_1",
        name = "Planner",
        provider = "openAI",
        model = "gpt-5",
        instructions = "Plan trips",
        tools = listOf("wolfram", "execute_code"),
        skillsEnabled = true,
        artifacts = "default",
        subagents = AgentSubagentsConfig(enabled = true),
        agentIds = listOf("agent_2"),
        toolOptions = JsonObject(mapOf("wolfram" to JsonObject(mapOf("defer_loading" to JsonPrimitive(true))))),
    )
    private val remote =
        Agent(id = "agent_1", name = "Planner", provider = "openAI", model = "travel", sdkRuntime = travel)

    private fun editing(agent: Agent) = AgentEditorUiState(
        isEditMode = true,
        agentId = agent.id,
        isRemoteRuntimeSupported = true,
        isCallerSettingsSupported = true,
        isMemoryOffered = true,
        endpointConfigs = mapOf("agents" to EndpointConfig(a2aAgents = listOf(A2aAgentOption("travel", "Travel desk")))),
    ).applyAgentData(agent)

    @Test
    fun `an untouched agent sends none of the new fields`() {
        val request = editing(remote.copy(memoryAccess = "none", allowCallerInstructions = false)).toUpdateAgentRequest()

        assertThat(request.sdkRuntime).isNull()
        assertThat(request.memoryAccess).isNull()
        assertThat(request.memoryScope).isNull()
        assertThat(request.allowParameterOverrides).isNull()
        assertThat(request.allowCallerInstructions).isNull()
        assertThat(request.model).isEqualTo("travel")
    }

    @Test
    fun `switching to a remote agent names what it removes and clears it in the save`() {
        val state = editing(local).copy(runtimeBinding = travel)

        val view = state.agentRuntimeView()!!
        assertThat(view.isSwitching).isTrue()
        assertThat(view.showsLocalSettings).isFalse()
        assertThat(view.conflicts).containsExactly(
            RemoteConflict.TOOLS,
            RemoteConflict.SKILLS,
            RemoteConflict.ARTIFACTS,
            RemoteConflict.SUBAGENTS,
            RemoteConflict.CHAIN,
        ).inOrder()
        val request = state.toUpdateAgentRequest()
        assertThat(request.sdkRuntime.toString()).isEqualTo("""{"id":"travel","protocolVersion":1}""")
        assertThat(request.tools).isEmpty()
        assertThat(request.edges).isEmpty()
        assertThat(request.agentIds).isEmpty()
        assertThat(request.artifacts).isEmpty()
        assertThat(request.toolOptions).isEmpty()
        assertThat(request.subagents).isEqualTo(AgentSubagentsConfig(enabled = false))
        assertThat(request.skillsEnabled).isFalse()
        assertThat(request.skillsScope).isEqualTo("none")
        assertThat(request.memoryScope).isEqualTo("user")
        assertThat(request.instructions).isEqualTo("Plan trips")
        assertThat(request.model).isEqualTo("gpt-5")
        assertThat(state.hasUnsavedChanges()).isTrue()
        assertThat(state.copy(runtimeBinding = null).hasUnsavedChanges()).isFalse()
    }

    @Test
    fun `a new remote agent is stored under its runtime's id`() {
        val request = editing(remote).copy(isEditMode = false, agentId = null, loadedAgent = null, selectedTools = listOf("wolfram"))
            .toCreateAgentRequest()

        assertThat(request.sdkRuntime).isEqualTo(travel)
        assertThat(request.provider).isEqualTo("openAI")
        assertThat(request.model).isEqualTo("travel")
        assertThat(request.tools).isNull()
    }

    @Test
    fun `switching back sends an explicit null and needs a model`() {
        val state = editing(remote).copy(runtimeBinding = null)

        assertThat(state.model).isEmpty()
        assertThat(state.isModelMissing()).isTrue()
        val picked = state.copy(model = "gpt-5", provider = "openAI")
        assertThat(picked.isModelMissing()).isFalse()
        assertThat(picked.toUpdateAgentRequest().sdkRuntime).isEqualTo(JsonNull)
    }

    @Test
    fun `a stored remote agent with tools keeps them in sight, to be removed`() {
        val state = editing(remote.copy(tools = listOf("wolfram", "ask_user_question")))

        assertThat(state.agentRuntimeView()?.conflicts).containsExactly(RemoteConflict.TOOLS)
        assertThat(state.showsLocalSettings()).isTrue()
        val request = state.copy(selectedTools = listOf("ask_user_question"), fileSearchEnabled = true).toUpdateAgentRequest()
        assertThat(request.tools).containsExactly("ask_user_question")
    }

    @Test
    fun `a runtime this user may not pick stays as it is`() {
        val state = editing(remote.copy(sdkRuntime = AgentRuntimeBinding("legal"), model = "legal"))

        assertThat(state.agentRuntimeView()?.unlistedId).isEqualTo("legal")
        assertThat(state.showsLocalSettings()).isTrue()
        assertThat(state.toUpdateAgentRequest().sdkRuntime).isNull()
        assertThat(state.toUpdateAgentRequest().model).isEqualTo("legal")
    }

    @Test
    fun `nothing is offered on an older server or without remote agents`() {
        assertThat(editing(local).copy(isRemoteRuntimeSupported = false).agentRuntimeView()).isNull()
        assertThat(editing(local).copy(endpointConfigs = emptyMap()).agentRuntimeView()).isNull()
    }

    @Test
    fun `the memory choice splits into the tool and the access field`() {
        val unset = editing(local)
        assertThat(unset.memoryChoice).isNull()

        val update = unset.withMemoryChoice(AgentMemoryChoice.UPDATE)
        assertThat(update.memoryChoice).isEqualTo(AgentMemoryChoice.UPDATE)
        assertThat(update.listedTools).containsExactly("wolfram")
        assertThat(update.toUpdateAgentRequest().tools).contains("memory")
        assertThat(update.toUpdateAgentRequest().memoryAccess).isEqualTo(JsonPrimitive("read"))

        val never = update.withMemoryChoice(AgentMemoryChoice.NONE)
        assertThat(never.toUpdateAgentRequest().tools).doesNotContain("memory")
        assertThat(never.toUpdateAgentRequest().memoryAccess).isEqualTo(JsonPrimitive("none"))
    }

    @Test
    fun `the library and the in-chat mode exclude each other`() {
        val library = editing(local).withArtifactsChoice(AgentArtifactsChoice.LIBRARY)
        assertThat(library.artifactsChoice).isEqualTo(AgentArtifactsChoice.LIBRARY)
        assertThat(library.listedTools).containsExactly("wolfram")
        assertThat(library.toUpdateAgentRequest().tools).contains("artifact_tools")
        assertThat(library.toUpdateAgentRequest().artifacts).isEmpty()

        val inChat = library.withArtifactsChoice(AgentArtifactsChoice.IN_CHAT)
        assertThat(inChat.toUpdateAgentRequest().tools).doesNotContain("artifact_tools")
        assertThat(inChat.toUpdateAgentRequest().artifacts).isEqualTo("default")
    }

    @Test
    fun `turning artifacts off clears the stored mode`() {
        val off = editing(local.copy(artifacts = "custom")).withArtifactsChoice(AgentArtifactsChoice.OFF)

        assertThat(off.hasUnsavedChanges()).isTrue()
        assertThat(off.toUpdateAgentRequest().artifacts).isEmpty()
        assertThat(off.copy(isEditMode = false, agentId = null).toCreateAgentRequest().artifacts).isNull()
        assertThat(editing(local.copy(artifacts = null)).toUpdateAgentRequest().artifacts).isNull()
    }

    @Test
    fun `a library that is not offered shows only on the agent that has it and survives a save`() {
        assertThat(editing(local).artifactsChoices).doesNotContain(AgentArtifactsChoice.LIBRARY)

        val has = editing(local.copy(artifacts = null, tools = listOf("artifact_tools")))
        assertThat(has.artifactsChoices).contains(AgentArtifactsChoice.LIBRARY)
        assertThat(has.copy(name = "Renamed").toUpdateAgentRequest().tools).containsExactly("artifact_tools")
    }

    @Test
    fun `an agent stored with the library and a mode shows the mode where the library is not offered`() {
        val both = local.copy(artifacts = "default", tools = listOf("artifact_tools"))
        assertThat(editing(both).copy(isArtifactLibraryOffered = true).artifactsChoice).isEqualTo(AgentArtifactsChoice.LIBRARY)

        val notOffered = editing(both)
        assertThat(notOffered.artifactsChoice).isEqualTo(AgentArtifactsChoice.IN_CHAT)
        assertThat(notOffered.artifactsChoices).doesNotContain(AgentArtifactsChoice.LIBRARY)
        assertThat(notOffered.hasUnsavedChanges()).isFalse()
        assertThat(notOffered.toUpdateAgentRequest().tools).containsExactly("artifact_tools")
        assertThat(notOffered.toUpdateAgentRequest().artifacts).isEqualTo("default")
    }

    @Test
    fun `an agent that gets no memories goes back to the shared pool`() {
        val state = editing(local.copy(memoryScope = "agent", memoryAccess = "read"))
        assertThat(state.toUpdateAgentRequest().memoryScope).isNull()

        assertThat(state.withMemoryChoice(AgentMemoryChoice.NONE).toUpdateAgentRequest().memoryScope).isEqualTo("user")
    }

    @Test
    fun `a server without the new fields is sent none of them`() {
        val state = editing(local).withMemoryChoice(AgentMemoryChoice.READ)
            .copy(allowParameterOverrides = false, isMemoryOffered = false, isCallerSettingsSupported = false)

        assertThat(state.toUpdateAgentRequest().memoryAccess).isNull()
        assertThat(state.toUpdateAgentRequest().allowParameterOverrides).isNull()
    }

    @Test
    fun `only the caller switch that changed is sent`() {
        val request = editing(local).copy(allowParameterOverrides = false).toUpdateAgentRequest()

        assertThat(request.allowParameterOverrides).isFalse()
        assertThat(request.allowCallerInstructions).isNull()
    }

    @Test
    fun `the A2A address shows for a saved agent that runs here on a serving server`() {
        val serving = editing(local).copy(
            endpointConfigs = mapOf("agents" to EndpointConfig(a2aServing = true)),
            serverDomain = "https://chat.example.com/",
        )

        assertThat(serving.a2aAddress).isEqualTo("https://chat.example.com/api/agents/a2a/v1/agent_1/agent-card.json")
        assertThat(serving.copy(endpointConfigs = emptyMap()).a2aAddress).isNull()
        assertThat(serving.copy(loadedAgent = remote).a2aAddress).isNull()
        assertThat(serving.copy(loadedAgent = null).a2aAddress).isNull()
    }
}
