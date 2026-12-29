package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.ui.components.ModelParameters
import com.garfiec.librechat.feature.chat.util.SpecTools
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The tools a spec chat sends: the spec's own (web sends them) plus what the user added on top, never
 * the user's global toggles; under `hideBadgeRow`, the spec's alone. From v0.8.9 the user may turn
 * the spec's own off, which a send says explicitly.
 */
class ChatRequestBuilderSpecToolsTest {

    private val tools = ModelSpec(
        name = "tools",
        preset = Preset(endpoint = "openAI", model = "gpt-4.1"),
        webSearch = true,
        mcpServers = listOf("docs"),
    )
    private val plain = ModelSpec(name = "plain", preset = Preset(endpoint = "openAI", model = "gpt-4o"))
    private val locked = tools.copy(name = "locked", hideBadgeRow = true, artifacts = JsonPrimitive(true))
    private val shadcn = plain.copy(name = "shadcn", artifacts = JsonPrimitive("shadcnui"))
    private val specs = ModelSpecs(list = listOf(tools, plain, locked, shadcn))

    /**
     * The user's own toggles: code execution, their MCP server, and web search in the parameters.
     * LibreChat search is set up on the server.
     */
    private fun state(
        choice: ModelChoice,
        specTools: SpecTools? = null,
        webSearch: Boolean = false,
        userTools: Set<String> = setOf(ToolConstants.CODE_INTERPRETER),
        artifactsMode: ArtifactsMode = ArtifactsMode.DEFAULT,
        specToolsAreDefaults: Boolean = false,
    ) = ChatUiState(
        selection = ModelSelectionState(
            choice = choice,
            modelSpecs = specs,
            enabledTools = userTools,
            selectedMcpServerNames = setOf("mine"),
            modelParameters = ModelParameters.DEFAULT.copy(webSearch = webSearch),
            specTools = specTools,
            artifactsMode = artifactsMode,
            specToolsAreDefaults = specToolsAreDefaults,
        ),
        gates = FeatureGatesState(librechatSearchReady = true),
    )

    private val onTools = ModelChoice.Spec("tools", "openAI", "gpt-4.1")
    private val onPlain = ModelChoice.Spec("plain", "openAI", "gpt-4o")
    private val onLocked = ModelChoice.Spec("locked", "openAI", "gpt-4.1")

    @Test
    fun `a spec chat sends the spec's tools, not the user's`() {
        val agent = assertNotNull(ChatRequestBuilder { state(onTools) }.buildEphemeralAgent())

        assertEquals(true, agent.webSearch)
        assertEquals(listOf("docs"), agent.mcp)
        assertNull(agent.executeCode)
    }

    @Test
    fun `tools added on top of the spec are sent with its own`() {
        val added = SpecTools("tools", added = setOf(ToolConstants.FILE_SEARCH), addedMcp = setOf("jira"))

        val agent = assertNotNull(ChatRequestBuilder { state(onTools, added) }.buildEphemeralAgent())

        assertEquals(true, agent.fileSearch)
        assertEquals(true, agent.webSearch)
        assertEquals(setOf("docs", "jira"), agent.mcp?.toSet())
    }

    @Test
    fun `another spec's additions are not sent`() {
        val stale = SpecTools("tools", added = setOf(ToolConstants.FILE_SEARCH))

        assertNull(ChatRequestBuilder { state(onPlain, stale) }.buildEphemeralAgent())
    }

    @Test
    fun `the user's web search stays off the wire under a spec that has none`() {
        val state = state(onPlain, webSearch = true)

        assertNull(ChatRequestBuilder { state }.buildEphemeralAgent())
        assertFalse(state.selection.sendParameters.webSearch)
        assertTrue(state.modelParameters.webSearch)
    }

    @Test
    fun `the spec's web search is LibreChat's alone, not the provider's too`() {
        val builder = ChatRequestBuilder { state(onTools) }

        assertFalse(builder.builtInWebSearch())
        assertEquals(JsonPrimitive(false), builder.buildModelParams()?.get(ToolConstants.WEB_SEARCH))
        // The control still shows it on.
        assertTrue(state(onTools).selection.sendParameters.webSearch)
    }

    @Test
    fun `under hideBadgeRow only the spec's own tools and artifacts are sent`() {
        val added = SpecTools("locked", added = setOf(ToolConstants.FILE_SEARCH))
        val state = state(onLocked, added)

        val agent = assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent())

        assertEquals(true, agent.webSearch)
        assertEquals(listOf("docs"), agent.mcp)
        assertEquals("default", agent.artifacts)
        assertNull(agent.fileSearch)
        assertFalse(state.toolbarShown)
        assertFalse(state.chatInputGates.showEphemeralTools)
    }

    @Test
    fun `a raw pick sends the user's own toggles`() {
        val state = state(ModelChoice.Raw("openAI", "gpt-4o"), webSearch = true)

        val agent = assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent())

        assertEquals(true, agent.executeCode)
        assertEquals(true, agent.webSearch)
        assertEquals(listOf("mine"), agent.mcp)
        assertNull(agent.artifacts)
    }

    @Test
    fun `the Artifacts toggle sends the default mode`() {
        val state = state(ModelChoice.Raw("openAI", "gpt-4o"), userTools = setOf(ToolConstants.ARTIFACTS))

        assertEquals("default", assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent()).artifacts)
    }

    @Test
    fun `the Artifacts toggle sends the mode the user chose`() {
        ArtifactsMode.entries.forEach { mode ->
            val state =
                state(ModelChoice.Raw("openAI", "gpt-4o"), userTools = setOf(ToolConstants.ARTIFACTS), artifactsMode = mode)

            assertEquals(mode.wire, assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent()).artifacts)
        }
    }

    @Test
    fun `on an older server a spec's artifacts mode wins and locks the toggle on`() {
        val added = SpecTools("shadcn", added = setOf(ToolConstants.ARTIFACTS))
        val state = state(ModelChoice.Spec("shadcn", "openAI", "gpt-4o"), added, artifactsMode = ArtifactsMode.CUSTOM)

        assertEquals("shadcnui", assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent()).artifacts)
        assertTrue(ToolConstants.ARTIFACTS in state.lockedTools)
    }

    @Test
    fun `the Artifacts toggle off sends no artifacts`() {
        val state = state(ModelChoice.Raw("openAI", "gpt-4o"), userTools = setOf(ToolConstants.FILE_SEARCH))

        assertNull(assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent()).artifacts)
    }

    @Test
    fun `where the server takes them as defaults the spec's tools start on and can be turned off`() {
        val start = state(onTools, specToolsAreDefaults = true)
        assertTrue(start.lockedTools.isEmpty())
        assertTrue(start.lockedMcpServers.isEmpty())
        assertTrue(ToolConstants.WEB_SEARCH in start.selection.effectiveTools)
        assertEquals(setOf("docs"), start.selection.effectiveMcpServerNames)

        val off = start.selection.toggledSpecTool(ToolConstants.WEB_SEARCH)
        val noDocs = start.copy(selection = start.selection.copy(specTools = off)).selection.toggledSpecMcpServer("docs")
        val turnedOff = start.copy(selection = start.selection.copy(specTools = noDocs))

        val agent = assertNotNull(ChatRequestBuilder { turnedOff }.buildEphemeralAgent())
        assertEquals(false, agent.webSearch)
        assertEquals(emptyList(), agent.mcp)
    }

    @Test
    fun `a spec's artifacts turned off go out as an empty mode`() {
        val onShadcn = ModelChoice.Spec("shadcn", "openAI", "gpt-4o")
        val state = state(onShadcn, SpecTools("shadcn"), specToolsAreDefaults = true)

        assertEquals("", assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent()).artifacts)
        val on = state(onShadcn, specToolsAreDefaults = true)
        assertEquals("shadcnui", assertNotNull(ChatRequestBuilder { on }.buildEphemeralAgent()).artifacts)
    }

    @Test
    fun `the style picked in a spec chat is shown and sent instead of the spec's`() {
        val onShadcn = ModelChoice.Spec("shadcn", "openAI", "gpt-4o")
        val start = state(onShadcn, specToolsAreDefaults = true)
        assertEquals(ArtifactsMode.SHADCN_UI, start.selection.effectiveArtifactsMode)
        assertEquals("shadcnui", assertNotNull(ChatRequestBuilder { start }.buildEphemeralAgent()).artifacts)

        val picked = start.copy(selection = start.selection.withArtifactsMode(ArtifactsMode.CUSTOM))
        assertEquals(ArtifactsMode.CUSTOM, picked.selection.effectiveArtifactsMode)
        assertEquals("custom", assertNotNull(ChatRequestBuilder { picked }.buildEphemeralAgent()).artifacts)
        // The user's own style, for chats without one from a spec, stays as it was.
        assertEquals(ArtifactsMode.DEFAULT, picked.selection.artifactsMode)

        val off = picked.copy(
            selection = picked.selection.copy(specTools = picked.selection.toggledSpecTool(ToolConstants.ARTIFACTS)),
        )
        assertEquals("", assertNotNull(ChatRequestBuilder { off }.buildEphemeralAgent()).artifacts)

        val otherSpec = picked.copy(selection = picked.selection.copy(choice = onLocked))
        assertEquals("default", assertNotNull(ChatRequestBuilder { otherSpec }.buildEphemeralAgent()).artifacts)
        assertEquals(ArtifactsMode.DEFAULT, otherSpec.selection.effectiveArtifactsMode)
    }

    @Test
    fun `picking a style turns a spec's artifacts back on`() {
        val off =
            state(ModelChoice.Spec("shadcn", "openAI", "gpt-4o"), SpecTools("shadcn"), specToolsAreDefaults = true)

        val picked = off.copy(selection = off.selection.withArtifactsMode(ArtifactsMode.CUSTOM))

        assertEquals("custom", assertNotNull(ChatRequestBuilder { picked }.buildEphemeralAgent()).artifacts)
    }

    @Test
    fun `under hideBadgeRow the spec's tools stay locked where the server takes them as defaults`() {
        val state = state(onLocked, specToolsAreDefaults = true)

        assertTrue(ToolConstants.WEB_SEARCH in state.lockedTools)
        assertEquals(setOf("docs"), state.lockedMcpServers)
        val agent = assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent())
        assertEquals(true, agent.webSearch)
        assertEquals("default", agent.artifacts)
    }

    @Test
    fun `a spec that starts skills on sends an explicit off once the user turns them off`() {
        val skilled = plain.copy(name = "skilled", skills = JsonPrimitive(true))
        val base = state(ModelChoice.Spec("skilled", "openAI", "gpt-4o"))
        val state = base.copy(selection = base.selection.copy(modelSpecs = ModelSpecs(list = listOf(skilled))))

        assertEquals(false, assertNotNull(ChatRequestBuilder { state }.buildEphemeralAgent()).skills)
    }
}
