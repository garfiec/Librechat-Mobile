package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.config.ModelSpecSkills
import com.garfiec.librechat.core.model.endpoint.EndpointDispatch
import com.garfiec.librechat.core.model.request.EphemeralAgent
import com.garfiec.librechat.feature.chat.util.WebSearchRoute
import kotlinx.serialization.json.JsonObject

/**
 * Builds the per-send request pieces shared by every chat-send path (new message, edit,
 * regenerate, continue): the endpoint dispatch for the active selection and the optional
 * [EphemeralAgent] derived from the current ephemeral tool/MCP selections.
 *
 * Pure reads over the current [ChatUiState] — no coroutines, no repositories — so it can be
 * unit-tested directly. Extracted so both `ChatViewModel`'s send path and
 * [com.garfiec.librechat.feature.chat.viewmodel.delegate.MessageEditingDelegate] share one
 * implementation instead of duplicating it.
 */
class ChatRequestBuilder(
    private val stateProvider: () -> ChatUiState,
) {

    /**
     * Resolves the chat-send dispatch for the currently-selected endpoint by snapshotting
     * state once. Callers that target a different endpoint (e.g. the comparison-mode
     * secondary) must call [resolveEndpointDispatch] directly with that endpoint name.
     */
    fun currentDispatch(): EndpointDispatch {
        val state = stateProvider()
        return resolveEndpointDispatch(
            endpointName = state.selectedEndpoint,
            endpointConfigs = state.endpointConfigs,
            endpointKeyStates = state.endpointKeyStates,
        )
    }

    /**
     * Builds an [EphemeralAgent] from the tools in use ([ModelSelectionState.effectiveTools] and
     * [ModelSelectionState.effectiveMcpServerNames]). Under a spec that is the spec's own tools,
     * sent explicitly as web does, plus the chat's additions; under `hideBadgeRow`, the spec's alone.
     * A spec tool the user turned off goes out as an explicit off ([ModelSelectionState.specToolsTurnedOff]).
     * Returns null when there is nothing to send.
     */
    @Suppress("CyclomaticComplexMethod")
    fun buildEphemeralAgent(): EphemeralAgent? {
        val state = stateProvider()
        // A saved agent uses its own configured tools; the backend ignores client-supplied
        // ephemeral tools for agent runs. Mirror web's `showEphemeralBadges` (ChatForm.tsx)
        // and never serialize leftover UI selections on the agents endpoint.
        if (!state.showEphemeralTools) return null
        val mcpSelection = state.effectiveMcpServerNames.toList()
        val mcpServers = if (state.selection.sendsSpecMcpSelection) mcpSelection else mcpSelection.ifEmpty { null }
        // Web search rides here only as LibreChat's search; the built-in one is a parameter.
        val webSearchEnabled = state.webSearchRoute == WebSearchRoute.LIBRECHAT
        val inUse = state.selection.effectiveTools
        val turnedOff = state.selection.specToolsTurnedOff
        val tools = inUse - ToolConstants.URL_CONTEXT - ToolConstants.ARTIFACTS
        val enabledTools = if (webSearchEnabled) tools else tools - ToolConstants.WEB_SEARCH
        // The conversation's own toggle, sent only where it is offered: without the capability or
        // role the server ignores it. Off goes out explicitly where the spec would turn it on.
        val skillsOn = state.skillsToggle && state.isSkillsToolAvailable
        val skills = when {
            skillsOn -> true
            state.activeSpecSkills == ModelSpecSkills.On && !state.specGovernsSkills -> false
            else -> null
        }
        // `""` turns the spec's off. A spec's own artifacts go out whatever the gate says, as its tools do.
        val artifacts = when {
            ToolConstants.ARTIFACTS in inUse -> state.selection.effectiveArtifactsMode.wire
                .takeIf { state.activeSpec?.artifactsMode != null || state.toolGateOpen(ToolConstants.ARTIFACTS) }
            ToolConstants.ARTIFACTS in turnedOff -> ""
            else -> null
        }

        val hasAnything = mcpServers != null || enabledTools.isNotEmpty() || skills != null ||
            artifacts != null || turnedOff.isNotEmpty()
        if (!hasAnything) return null

        fun flag(vararg keys: String): Boolean? = when {
            keys.any { it in enabledTools } -> true
            keys.any { it in turnedOff } -> false
            else -> null
        }
        return EphemeralAgent(
            mcp = mcpServers,
            webSearch = if (webSearchEnabled) true else flag(ToolConstants.WEB_SEARCH),
            fileSearch = flag(ToolConstants.FILE_SEARCH),
            executeCode = flag(ToolConstants.CODE_INTERPRETER, ToolConstants.EXECUTE_CODE),
            // Re-check availability rather than trusting the toggle alone: the flag can survive a
            // config/permission change that has since withdrawn memory, and the server would then
            // silently drop the tools from a run the user believes is remembering. A spec's own
            // memory is sent as it is: the server applies it either way.
            memory = if (
                ToolConstants.MEMORY in enabledTools &&
                (state.isMemoryToolAvailable || ToolConstants.MEMORY in state.lockedTools)
            ) {
                true
            } else {
                flag(ToolConstants.MEMORY)?.takeIf { !it }
            },
            skills = skills,
            artifacts = artifacts,
        )
    }

    /**
     * Snapshots the configured model parameters (temperature, top_p, promptCache/promptCacheTtl, …)
     * into the provider-keyed map sent at the top level of the chat payload, mirroring the web
     * client. Returns null when nothing is sent. For the agents endpoint the underlying agent's
     * provider selects the correct parameter set.
     *
     * `web_search` always goes out with ephemeral tools, `false` off the built-in route: left out, an
     * admin's `paramDefinitions` default would turn the built-in search on beside LibreChat's, or with
     * the control off (`getOpenAILLMConfig`). A saved agent runs its own parameters, so none is sent.
     */
    fun buildModelParams(): JsonObject? {
        val state = stateProvider()
        // The same target the options sheet renders from, so a control it shows is a key sent here.
        // Its model is the agent's own on the agents endpoint, never the agent id `selectedModel` holds.
        val target = state.parameterTarget
        return ModelParamPayload.build(
            endpoint = target.endpoint,
            provider = target.provider,
            model = target.model,
            extendedEffortSupported = state.extendedEffortSupported,
            params = state.selection.sendParameters.copy(webSearch = state.webSearchRoute == WebSearchRoute.BUILT_IN),
            dropParamsMap = state.gates.dropParamsMap,
            settingsEndpoint = target.settingsEndpoint,
            settingsProvider = target.settingsProvider,
            alwaysSent = if (state.showEphemeralTools) setOf(ToolConstants.WEB_SEARCH) else emptySet(),
            firstPartyEndpoint = target.firstPartyEndpoint,
        ).takeIf { it.isNotEmpty() }
    }

    /**
     * The top-level `web_search` a send carries: the provider's built-in search, only when that is
     * the search the control runs ([ChatUiState.webSearchRoute]).
     */
    fun builtInWebSearch(): Boolean = stateProvider().webSearchRoute == WebSearchRoute.BUILT_IN
}
