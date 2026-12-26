package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.network.ConnectivityObserver
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.LastUsedSelection
import com.garfiec.librechat.core.data.datastore.SettingsDataStore
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.util.PermissionGate
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ConversationMetaState
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import com.garfiec.librechat.feature.chat.viewmodel.ModelSelectionHandle
import com.garfiec.librechat.feature.chat.viewmodel.ModelSelectionState
import com.garfiec.librechat.feature.chat.viewmodel.hasNotice
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Behavior tests for new-chat model-selection seeding and validation.
 *
 * These lock in three previously-fixed bugs against regression (issue #71):
 * - PR #108: first-agent flash/clobber — [loadAgents] must not auto-select for
 *   saved conversations, and no fallback path may persist last-used.
 * - PR #110: retained-landing staleness — [ModelSelectionDelegate.seedInitialSelection]
 *   re-applies a changed last-used while on the blank landing.
 * - The initial multi-writer race — [ModelSelectionDelegate.seedInitialSelection] is
 *   the single deterministic authority, with precedence
 *   last-used → first agent (AGENTS default) → first config model, and WAIT-on-
 *   unresolved so arrival order can't change the outcome.
 *
 * Mirrors [EndpointKeyStatusDelegateTest]: standalone [ChatStateHandle] over a
 * [TestScope], MockK fakes, `advanceUntilIdle()` to drain, `CompletableDeferred` in
 * `coAnswers {}` to control ordering. The seeder collects a never-completing combine
 * on the delegate's [TestScope] (not the runTest scope), so leftover collectors don't
 * fail the test — same as the template's init-block collector.
 */
@Suppress("LargeClass") // debt: 1275-line file
@OptIn(ExperimentalCoroutinesApi::class)
class ModelSelectionDelegateTest {

    private val lastUsedEndpoint = MutableStateFlow<String?>(null)
    private val lastUsedModel = MutableStateFlow<String?>(null)
    private val lastUsedSpec = MutableStateFlow<String?>(null)
    private val availableModels = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private val endpointConfigs = MutableStateFlow<Map<String, EndpointConfig>>(emptyMap())
    private val startupConfig = MutableStateFlow<StartupConfig?>(null)
    private val preferLastUsed = MutableStateFlow(false)
    private val pinnedPreset = MutableStateFlow<Preset?>(null)

    private val configRepository = mockk<ConfigRepository>(relaxed = true).also {
        every { it.availableModels } returns availableModels
        every { it.endpointConfigs } returns endpointConfigs
        every { it.startupConfig } returns startupConfig
    }
    private val agentRevision = MutableStateFlow(0L)
    private val agentRepository = mockk<AgentRepository>(relaxed = true).also {
        // StateFlow.collect returns Nothing, so a relaxed mock throws inside the delegate's
        // invalidation collector rather than returning a no-op flow.
        every { it.revision } returns agentRevision
    }
    private val settingsDataStore = mockk<SettingsDataStore>(relaxed = true).also {
        // The tests set the three keys one at a time; production reads them as one snapshot.
        every { it.lastUsedSelection } returns
            combine(lastUsedEndpoint, lastUsedModel, lastUsedSpec, ::LastUsedSelection)
    }
    private val permissionGate = mockk<PermissionGate>(relaxed = true)

    // Fake connectivity: tests drive offline→online transitions via [isConnected].value.
    // Starts connected so the observer's initial current-state emission is never a
    // transition (mirrors the real observer, which emits the current state on collect).
    private val isConnected = MutableStateFlow(true)
    private val connectivityObserver = mockk<ConnectivityObserver>(relaxed = true).also {
        every { it.isConnected } returns isConnected
    }

    private fun newHandle(scope: CoroutineScope, state: ChatUiState = uiState()) =
        ChatStateHandle(stateFlow = MutableStateFlow(state), scope = scope)

    /** Builds a [ChatUiState] from the flat selection fields these tests set, wrapping them into
     *  the [ModelSelectionState] slice. */
    private fun uiState(
        conversationId: String? = null,
        selectedEndpoint: String = EndpointConstants.AGENTS,
        selectedModel: String? = null,
        agents: List<Agent> = emptyList(),
        error: String? = null,
    ) = ChatUiState(
        conversation = ConversationMetaState(conversationId = conversationId),
        error = error,
        selection = ModelSelectionState(
            choice = ModelChoice.Raw(selectedEndpoint, selectedModel),
            agents = agents,
        ),
    )

    private fun newDelegate(
        handle: ChatStateHandle,
        initialAgentId: String? = null,
        initialEndpoint: String? = null,
        initialModel: String? = null,
        initialSpec: String? = null,
    ) = ModelSelectionDelegate(
        handle = ModelSelectionHandle(handle),
        configRepository = configRepository,
        agentRepository = agentRepository,
        settingsDataStore = settingsDataStore,
        permissionGate = permissionGate,
        connectivityObserver = connectivityObserver,
        preferLastUsedModel = preferLastUsed,
        pinnedPreset = pinnedPreset,
        initialAgentId = initialAgentId,
        initialEndpoint = initialEndpoint,
        initialModel = initialModel,
        initialSpec = initialSpec,
    )

    private fun specConfig(
        vararg specs: ModelSpec,
        prioritize: Boolean? = true,
        modelSelect: Boolean = true,
    ) = StartupConfig(
        modelSpecs = ModelSpecs(list = specs.toList(), prioritize = prioritize),
        interfaceConfig = InterfaceConfig(modelSelect = modelSelect),
    )

    private fun agentSpec(agentId: String, isDefault: Boolean = false, softDefault: Boolean = false) =
        ModelSpec(name = agentId, preset = Preset(endpoint = "agents", agentId = agentId), isDefault = isDefault, softDefault = softDefault)

    private fun allowAgents() {
        coEvery { permissionGate.awaitRole() } returns UserRolePermissions(name = "user")
    }

    private fun denyAgents() {
        coEvery { permissionGate.awaitRole() } returns
            UserRolePermissions(name = "user", permissions = mapOf("AGENTS" to mapOf("USE" to false)))
    }

    // ── Group A: refilterModels validation (existing conversations) ──────────
    // refilterModels owns selection correction ONLY for existing conversations
    // (new-chat seeding moved to seedInitialSelection). Each test drives the
    // existing-conversation path: isNewConversation = false, conversationModelLoaded = true.

    @Test
    fun refilterValidSelectionIsNoOp() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "openAI", selectedModel = "gpt-4o"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        assertThat(handle.state.availableModels).containsExactly("openAI", listOf("gpt-4o"))
    }

    @Test
    fun refilterInvalidSelectionWithValidLastUsedRestoresLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "removed", selectedModel = "ghost"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.cachedLastUsed = LastUsedSelection("anthropic", "claude-3", spec = null)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"), "anthropic" to listOf("claude-3"))
        // The selection's endpoint is gone from the config; the others are live.
        endpointConfigs.value = availableModels.value.keys.associateWith { EndpointConfig() }

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
    }

    @Test
    fun refilterKeepsAModelItsLiveEndpointDoesNotList() = runTest {
        // As on web: the model list is not a whitelist. A chat that ran on a model the fetched list
        // leaves out (a dated id) opens on that model, not on the list's first.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "xAI", selectedModel = "grok-4-0709"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.cachedLastUsed = LastUsedSelection("openAI", "gpt-4o", spec = null)
        availableModels.value = linkedMapOf("openAI" to listOf("gpt-4o"), "xAI" to listOf("grok-4"))
        endpointConfigs.value = mapOf("openAI" to EndpointConfig(), "xAI" to EndpointConfig())

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("xAI")
        assertThat(handle.state.selectedModel).isEqualTo("grok-4-0709")
    }

    @Test
    fun refilterInvalidSelectionNoLastUsedPicksFirstConfigModel() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "removed", selectedModel = "ghost"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        availableModels.value = linkedMapOf("openAI" to listOf("gpt-4o"), "anthropic" to listOf("claude-3"))
        // The selection's endpoint is gone from the config; the others are live.
        endpointConfigs.value = availableModels.value.keys.associateWith { EndpointConfig() }

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun refilterKeepsAnAgentsSelectionMissingFromTheAgentsList() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = EndpointConstants.AGENTS, selectedModel = "gpt-4o"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_abc")))) }
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        // Kept: the agents list leaves out agents the user can't view and ones created since it was
        // cached, so absence from it does not prove the id is stale, and refilter must not swap the
        // chat onto another model.
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun refilterKeepsALoadedAgentWithNoAgentsKeyInModels() = runTest {
        // /api/models never lists agents; the agents list alone validates the selection.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = EndpointConstants.AGENTS, selectedModel = "agent_abc"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_abc")))) }
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_abc")
    }

    @Test
    fun filterModelsByEndpointNeverYieldsAnAgentsGroup() {
        val raw = mapOf(
            EndpointConstants.AGENTS to listOf("agent_1"),
            "openAI" to listOf("gpt-4o"),
            "google" to emptyList(),
        )

        assertThat(filterModelsByEndpoint(raw, emptyMap())).containsExactly("openAI", listOf("gpt-4o"))
        assertThat(
            filterModelsByEndpoint(
                raw,
                mapOf(EndpointConstants.AGENTS to EndpointConfig(), "openAI" to EndpointConfig()),
            ),
        ).containsExactly("openAI", listOf("gpt-4o"))
    }

    @Test
    fun filterModelsByEndpointNeverYieldsAnAssistantsGroup() {
        val raw = mapOf(
            "assistants" to listOf("gpt-5.2"),
            "azureAssistants" to listOf("gpt-4o"),
            "openAI" to listOf("gpt-4o"),
        )

        assertThat(filterModelsByEndpoint(raw, emptyMap())).containsExactly("openAI", listOf("gpt-4o"))
        assertThat(
            filterModelsByEndpoint(
                raw,
                mapOf(
                    "assistants" to EndpointConfig(),
                    "azureAssistants" to EndpointConfig(),
                    "openAI" to EndpointConfig(),
                ),
            ),
        ).containsExactly("openAI", listOf("gpt-4o"))
    }

    @Test
    fun refilterOnAnAgentsOnlyServerCorrectsAVanishedEndpoint() = runTest {
        // An agents-only server lists no models, so filtered is empty. The endpoint configs alone
        // must still let refilter move a chat off an endpoint the server no longer offers.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(
                conversationId = "c1",
                selectedEndpoint = "openAI",
                selectedModel = "gpt-4o",
                agents = listOf(Agent(id = "agent_1")),
            ),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.agentsLoaded.value = true
        delegate.cachedLastUsed = LastUsedSelection(EndpointConstants.AGENTS, "agent_1", spec = null)
        availableModels.value = emptyMap()
        endpointConfigs.value = mapOf(EndpointConstants.AGENTS to EndpointConfig())

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_1")
    }

    @Test
    fun refilterMovesAnAgentsChatOffADisabledAgentsEndpoint() = runTest {
        // The agents selection skips the agents-list check, not the endpoint check: with no
        // `agents` entry in the config it falls back like any other vanished endpoint.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(
                conversationId = "c1",
                selectedEndpoint = EndpointConstants.AGENTS,
                selectedModel = "agent_1",
                agents = listOf(Agent(id = "agent_1")),
            ),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.agentsLoaded.value = true
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        endpointConfigs.value = mapOf("openAI" to EndpointConfig())

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun refilterAgentsModelsNotLoadedSkipsValidationNoClobber() = runTest {
        // The agents list hasn't loaded → don't clobber.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = EndpointConstants.AGENTS, selectedModel = "agent_abc"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_abc")
    }

    @Test
    fun refilterExistingConversationNoFallbackUntilConversationModelLoaded() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "openAI", selectedModel = null),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = false
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        // Gate held: no fallback ran.
        assertThat(handle.state.selectedModel).isNull()

        // Release the gate → fallback now corrects.
        delegate.conversationModelLoaded = true
        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun refilterFallbackDoesNotPersistLastUsed() = runTest {
        // Locks PR #108's removal of fallback persistence — refilter must never
        // write last-used. Only an explicit onChoiceSelected may.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "removed", selectedModel = "ghost"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        // The selection's endpoint is gone from the config; the others are live.
        endpointConfigs.value = availableModels.value.keys.associateWith { EndpointConfig() }

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o") // fallback fired
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any()) }
    }

    @Test
    fun refilterEmptyModelsIsNoOpNoFallback() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "openAI", selectedModel = "ghost"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        availableModels.value = emptyMap()

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("ghost")
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any()) }
    }

    @Test
    fun refilterNewConversationDoesNotApplyFallback() = runTest {
        // For new chats, refilter is validation-only: it never seeds/fallbacks —
        // seedInitialSelection owns the selection. An invalid selection is left as-is.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedEndpoint = "openAI", selectedModel = "ghost"))
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true // even so, new-chat path must not fallback
        delegate.cachedLastUsed = LastUsedSelection("anthropic", "claude-3", spec = null)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"), "anthropic" to listOf("claude-3"))

        delegate.refilterModels(isNewConversation = true)
        advanceUntilIdle()

        // Untouched by refilter (the seeder would handle it, but it isn't running here).
        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("ghost")
        // availableModels still gets filtered/published.
        assertThat(handle.state.availableModels).containsKey("openAI")
    }

    // ── Group B: loadAgents (no auto-select; sets agentsLoaded everywhere) ────

    @Test
    fun loadAgentsSuccessPopulatesAgentsSetsFlagNoSelection() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns
            Result.Success(listOf(Agent(id = "agent_1"), Agent(id = "agent_2")))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.agents).hasSize(2)
        assertThat(delegate.agentsLoaded.value).isTrue()
        // loadAgents no longer auto-selects — the seeder owns selection.
        assertThat(handle.state.selectedModel).isNull()
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any()) }
    }

    @Test
    fun loadAgentsPermissionDeniedSkipsFetchButSetsFlag() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        denyAgents()

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        coVerify(exactly = 0) { agentRepository.getAgents() }
        assertThat(handle.state.agents).isEmpty()
        assertThat(handle.state.selectedModel).isNull()
        assertThat(handle.state.error).isNull()
        // Must still flip so the seeder doesn't wait forever on the agents tier.
        assertThat(delegate.agentsLoaded.value).isTrue()
    }

    @Test
    fun loadAgentsErrorSurfacesErrorSetsFlagNoSelection() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.error).isEqualTo("Could not load available agents")
        assertThat(handle.state.selectedModel).isNull()
        assertThat(handle.state.agents).isEmpty()
        assertThat(delegate.agentsLoaded.value).isTrue()
        // The picker must not read the empty list as "no agents" and hide every agent spec.
        assertThat(handle.state.agentsLoaded).isFalse()
    }

    @Test
    fun retryAgentsIfFailedRefetchesAfterErrorThenPopulates() = runTest {
        // The cold-start-failure fix: a transient getAgents() error leaves the list empty.
        // retryAgentsIfFailed (wired to opening the selector) must re-fetch and fill it.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()
        assertThat(handle.state.agents).isEmpty()

        // Network recovers; the retry re-hits it (the error was never cached) and populates.
        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))
        delegate.retryAgentsIfFailed(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.agents).hasSize(1)
        coVerify(exactly = 2) { agentRepository.getAgents() }
    }

    @Test
    fun retryAgentsSuccessClearsFailureBanner() = runTest {
        // A successful retry must clear the "Could not load available agents" banner
        // the failed attempt published — otherwise the sheet shows the populated list
        // alongside a stale error.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()
        assertThat(handle.state.error).isEqualTo("Could not load available agents")

        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))
        delegate.retryAgentsIfFailed(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.error).isNull()
        assertThat(handle.state.agents).hasSize(1)
    }

    @Test
    fun agentsRetrySuccessKeepsNoticeQueuedBehindItsFailure() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(error = "other notice"))
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))
        delegate.retryAgentsIfFailed(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.error).isEqualTo("other notice")
        assertThat(handle.state.hasNotice("Could not load available agents")).isFalse()
    }

    @Test
    fun loadAgentsSuccessPreservesUnrelatedError() = runTest {
        // The error slot is shared with other delegates — a successful agent load must
        // clear only its own failure banner, never someone else's message.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(error = "Failed to rename conversation"))
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.error).isEqualTo("Failed to rename conversation")
    }

    @Test
    fun retryAgentsIfFailedIsNoOpAfterSuccess() = runTest {
        // A successful load must not be re-fetched on selector open (no needless network).
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()
        delegate.retryAgentsIfFailed(isNewConversation = false)
        advanceUntilIdle()

        coVerify(exactly = 1) { agentRepository.getAgents() }
    }

    @Test
    fun retryAgentsIfFailedIsNoOpForCleanEmptyAccount() = runTest {
        // A cleanly-resolved zero-agent account (success, empty list) must not re-fetch —
        // only genuine errors are retried.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Success(emptyList())

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()
        delegate.retryAgentsIfFailed(isNewConversation = false)
        advanceUntilIdle()

        coVerify(exactly = 1) { agentRepository.getAgents() }
    }

    @Test
    fun agentsLoadFailedRetriesOnConnectivityRegained() = runTest {
        // The cold-start-failure fix: a failed load auto-retries on an offline→online
        // transition, so the user doesn't have to open the selector to recover.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        isConnected.value = true
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()
        assertThat(handle.state.agents).isEmpty()

        // Network drops then recovers; the offline→online transition re-fetches.
        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))
        isConnected.value = false
        advanceUntilIdle()
        isConnected.value = true
        advanceUntilIdle()

        assertThat(handle.state.agents).hasSize(1)
        assertThat(handle.state.error).isNull()
        coVerify(exactly = 2) { agentRepository.getAgents() }
    }

    @Test
    fun agentsLoadFailedDoesNotRetryWhileStayingConnected() = runTest {
        // Transition-detection guard: a failure while already online (server unreachable /
        // DNS broken) must NOT retry without an offline→online transition — otherwise a
        // persistently-connected-but-failing device would spin a tight retry loop.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        isConnected.value = true
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        // Stays connected the whole time — no transition, so no auto-retry.
        isConnected.value = true
        advanceUntilIdle()

        coVerify(exactly = 1) { agentRepository.getAgents() }
    }

    @Test
    fun successfulLoadDoesNotRetryOnLaterReconnect() = runTest {
        // A successful load must not leave a reconnect observer running — a later
        // offline→online transition must not trigger a needless re-fetch.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        allowAgents()
        isConnected.value = true
        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        isConnected.value = false
        advanceUntilIdle()
        isConnected.value = true
        advanceUntilIdle()

        coVerify(exactly = 1) { agentRepository.getAgents() }
    }

    // ── Group C: seedInitialSelection precedence + race determinism ──────────

    @Test
    fun seedModelOverrideWinsOverLastUsed() = runTest {
        // A home-screen model shortcut passes an explicit (endpoint, model) that must win over a
        // stored last-used, mirroring the agent override's tier-0 precedence.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4o")
        lastUsedEndpoint.value = "anthropic"
        lastUsedModel.value = "claude-3.5-sonnet"
        availableModels.value = mapOf(
            "openAI" to listOf("gpt-4o"),
            "anthropic" to listOf("claude-3.5-sonnet"),
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        // A later agents-loaded emission must not clobber the explicitly-launched model.
        delegate.agentsLoaded.value = true
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedLastUsedValidSeededWhenModelsArriveFirst() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"), EndpointConstants.AGENTS to listOf("agent_1"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        // Models present, agents arrive later — last-used must win and stay.
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_1")))) }
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedLastUsedValidWaitsForModelsWhenAgentsArriveFirst() = runTest {
        // The determinism proof: even if agents load first, a config-endpoint
        // last-used wins once its models arrive — tier 1 WAITs rather than letting
        // tier 2 grab the first agent.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        // Agents arrive first, models still pending → must NOT pick the first agent.
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_1")))) }
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isNull()

        // Now models arrive → last-used resolves and wins.
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedNoLastUsedAgentsDefaultPrefersFirstAgentOverConfigModel() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope) // default endpoint = AGENTS
        val delegate = newDelegate(handle)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        // Config model present but agents pending → tier 2 WAITs, no config model grabbed.
        assertThat(handle.state.selectedModel).isNull()

        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_1")))) }
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_1")
    }

    @Test
    fun seedNoLastUsedAgentsEmptyFallsToFirstConfigModelNoDeadlock() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope) // default endpoint = AGENTS
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true // agents loaded and empty (e.g. denied / none configured)
        availableModels.value = linkedMapOf("openAI" to listOf("gpt-4o"), "anthropic" to listOf("claude-3"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedLastUsedInvalidDoesNotSeedStaleFallsThroughPrecedence() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope) // default endpoint = AGENTS
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-OLD" // no longer offered
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_1")))) }

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isNotEqualTo("gpt-OLD")
        // AGENTS is the active default → falls through to the first-agent tier.
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_1")
    }

    @Test
    fun landingOnAnAgentTheServerDroppedFallsBackWhenTheAgentListIsInvalidated() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope) // default endpoint = AGENTS
        val delegate = newDelegate(handle)
        lastUsedEndpoint.value = EndpointConstants.AGENTS
        lastUsedModel.value = "agent_gone"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        agentsReturn("agent_gone", "agent_2")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.observeSelectedAgentProvider()
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_gone")

        // A start refused with agent_not_found invalidates the list; the re-read lacks the agent.
        agentsReturn("agent_2")
        agentRevision.value += 1
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_2")
    }

    @Test
    fun seedRetainedLandingReappliesLastUsedWhenConversationIdNull() = runTest {
        // Locks PR #110: a changed last-used re-applies on the retained blank landing.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4o-mini"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        // User picked a different model elsewhere → last-used changes.
        lastUsedModel.value = "gpt-4o-mini"
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o-mini")
    }

    @Test
    fun seedStartedConversationDoesNotOverrideOnLastUsedChange() = runTest {
        // Locks the #110 gate: once a conversation has started (conversationId != null),
        // a later last-used change must not override the in-conversation selection.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4o-mini"), "anthropic" to listOf("claude-3"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        // Conversation starts with its own model.
        handle.update {
            copy(
                conversation = conversation.copy(conversationId = "conv_new"),
                selection = selection.copy(choice = ModelChoice.Raw("anthropic", "claude-3")),
            )
        }
        advanceUntilIdle()

        // Last-used changes afterwards → must NOT override the started conversation.
        lastUsedModel.value = "gpt-4o-mini"
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
    }

    @Test
    fun seedDoesNotPersistLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any()) }
    }

    @Test
    fun seedNoOpForExistingConversation() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle =
            newHandle(scope, uiState(conversationId = "c1", selectedModel = "claude-3", selectedEndpoint = "anthropic"))
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = false)
        advanceUntilIdle()

        // Existing conversation: loadConversationModel owns the model; seeder no-ops.
        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
    }

    @Test
    fun seedAgentsDeniedFallsThroughToFirstConfigModel() = runTest {
        // Regression guard: with AGENTS denied, loadAgents flips agentsLoaded with an
        // empty agent list (no published state change). Because agentsLoaded is a
        // combine arm, the seeder re-fires and falls through the agents tier to the
        // first config model instead of waiting on it forever (no model on landing).
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope) // default endpoint = AGENTS
        val delegate = newDelegate(handle)
        denyAgents()
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedAgentsErrorFallsThroughToFirstConfigModel() = runTest {
        // Regression guard: a failed getAgents() flips agentsLoaded but only changes
        // state.error (agents stays empty). The seeder must still re-fire (agentsLoaded
        // is a combine arm, not filtered out by the agents distinctUntilChanged) and
        // fall through to the first config model.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope) // default endpoint = AGENTS
        val delegate = newDelegate(handle)
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Error(RuntimeException("boom"))
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedRemovedEndpointSelectionFallsThroughToConfigModel() = runTest {
        // An endpoint absent from a loaded endpointConfigs is treated as removed
        // (INVALID), not still-loading (PENDING), so the seeder corrects a stale
        // selection instead of pinning a non-functional one forever.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedEndpoint = "openAI", selectedModel = "gpt-4o"))
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        endpointConfigs.value = mapOf("anthropic" to EndpointConfig())
        availableModels.value = mapOf("anthropic" to listOf("claude-3"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
    }

    @Test
    fun seedExistingConversationCachesLastUsedForFallback() = runTest {
        // The seeder's collector runs for existing conversations too — only to keep
        // cachedLastUsed fresh for refilterModels' corrective fallback. It must not
        // touch the selection (loadConversationModel owns that), but must populate the
        // cache the old eager read used to fill for every conversation.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "anthropic", selectedModel = "claude-3"),
        )
        val delegate = newDelegate(handle)
        delegate.agentsLoaded.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
        assertThat(delegate.cachedLastUsed?.endpoint).isEqualTo("openAI")
        assertThat(delegate.cachedLastUsed?.model).isEqualTo("gpt-4o")
    }

    // ── Group D: onChoiceSelected (the one legitimate writer) ─────────────────

    @Test
    fun onChoiceSelectedUpdatesStatePersistsAndSyncsCache() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)

        delegate.onChoiceSelected(ModelChoice.Raw("anthropic", "claude-3"))
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
        assertThat(delegate.cachedLastUsed?.endpoint).isEqualTo("anthropic")
        assertThat(delegate.cachedLastUsed?.model).isEqualTo("claude-3")
        coVerify(exactly = 1) { settingsDataStore.setLastUsedModel("anthropic", "claude-3") }
    }

    // ── Group D: Tier-0 explicit agent override (start chat from an agent) ──

    @Test
    fun seedTier0AgentOverrideBeatsLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_X")
        // A NON-agents last-used (the precondition that caused the original clobber bug).
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"), EndpointConstants.AGENTS to listOf("agent_X"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        // First emission: the explicit agent override wins over the valid last-used.
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")
    }

    @Test
    fun seedTier0AgentOverrideNotClobberedWhenAgentsListLoadsLater() = runTest {
        // Regression for the override-clobber defect: after the override applies the
        // agent, the agents list finishing loading re-emits the seeder; the last-used
        // re-sync must NOT swap the agent back to the (non-agent) last-used model.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_X")
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"), EndpointConstants.AGENTS to listOf("agent_X"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        // SECOND emission: agents list loads (post-create refetch surfaces the agent).
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_X")))) }
        advanceUntilIdle()

        // The override must STILL hold — not clobbered back to last-used gpt-4o.
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")
    }

    @Test
    fun seedTier0OverrideIsOneShotThenFollowsNewLastUsed() = runTest {
        // The override pins the CURRENT last-used so the re-sync no-ops; but a genuinely
        // NEW last-used picked later (different value) must still re-sync (retained-landing).
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_X")
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1"), EndpointConstants.AGENTS to listOf("agent_X"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")

        // User picks a DIFFERENT model elsewhere → last-used changes → re-sync follows it.
        lastUsedModel.value = "gpt-4.1"
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun seedTier0AgentSurvivesTransientEmptyAgentsListEmission() = runTest {
        // The transient-empty-list bug: Tier-0 applies the agent, the one-shot override
        // clears, then the agents flow emits (agentsLoaded=true, count=0) BEFORE the
        // real list. A loaded-but-empty list must NOT be treated as "agent deleted" and
        // clobber the selection down to a default model — it's "not ready" (PENDING).
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_X")
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        // Config models present; agents endpoint key present but NOT yet populated in state.
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"), EndpointConstants.AGENTS to listOf("agent_X"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        // Tier-0 applied the agent.
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")

        // TRANSIENT empty-list emission: agentsLoaded flips true with an EMPTY agents list.
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = emptyList())) }
        advanceUntilIdle()
        // Must STILL be the agent (today's bug flipped it to openAI/gpt-4o via Tier-3/last-used).
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")

        // Real list arrives (contains the agent) → selection holds.
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_X"), Agent(id = "agent_Y")))) }
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")
    }

    @Test
    fun seedZeroAgentLandingResolvesToConfigModelNotModelLess() = runTest {
        // Regression guard: the empty-but-loaded agents list is now PENDING (hold),
        // but a GENUINELY zero-agent account (NO Tier-0 override, stale last-used pointed
        // at AGENTS) must NOT hold forever and sit model-less — it must fall through to a
        // config model. Distinguished from the hold case by holdAgentForPopulate being false.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        // Start already on the agents endpoint with a stale agent id (as a retained landing
        // whose last-used resolved to agents before the account's agents were all removed).
        val handle = newHandle(
            scope,
            uiState(selectedEndpoint = EndpointConstants.AGENTS, selectedModel = "agent_stale"),
        )
        val delegate = newDelegate(handle) // NO initialAgentId → no hold
        lastUsedEndpoint.value = EndpointConstants.AGENTS
        lastUsedModel.value = "agent_stale"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        // Agents finish loading and the list is genuinely empty.
        delegate.agentsLoaded.value = true
        handle.update { copy(selection = selection.copy(agents = emptyList())) }
        advanceUntilIdle()

        // Must NOT be stranded on the (nonexistent) agent — resolve to a config model.
        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    // ── Group E: conversation-model resolution + agents corrective fallback ───
    // Covers the new-chat-display-race fix (the handoff applies via
    // applyResolvedConversationModel) and the agents hole in the existing-
    // conversation corrective fallback.

    @Test
    fun applyResolvedConversationModelSetsSelectionAndFlagsAndRefilterDoesNotClobber() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(conversationId = "c1"))
        val delegate = newDelegate(handle)

        delegate.applyResolvedConversationModel("anthropic", "claude-3")

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
        assertThat(delegate.conversationModelLoaded).isTrue()
        assertThat(delegate.conversationModelResolved).isTrue()

        // A subsequent existing-conversation refilter must leave the resolved selection alone.
        availableModels.value = mapOf("anthropic" to listOf("claude-3"), "openAI" to listOf("gpt-4o"))
        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("anthropic")
        assertThat(handle.state.selectedModel).isEqualTo("claude-3")
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any()) }
    }

    @Test
    fun refilterCorrectiveFallbackRestoresAgentsLastUsedWhenPresent() = runTest {
        // Regression for the dead agents branch: an agents last-used was validated against
        // filtered["agents"] (always null) and silently skipped to a config model. It must
        // now validate against the loaded agents list and be restored.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(
                conversationId = "c1",
                selectedEndpoint = "removed",
                selectedModel = "ghost",
                agents = listOf(Agent(id = "agent_1")),
            ),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.agentsLoaded.value = true
        delegate.cachedLastUsed = LastUsedSelection(EndpointConstants.AGENTS, "agent_1", spec = null)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        // The selection's endpoint is gone from the config; the others are live.
        endpointConfigs.value = availableModels.value.keys.associateWith { EndpointConfig() }

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_1")
    }

    @Test
    fun refilterCorrectiveFallbackAgentsLastUsedAbsentPicksFirstConfigModel() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(
                conversationId = "c1",
                selectedEndpoint = "removed",
                selectedModel = "ghost",
                agents = listOf(Agent(id = "agent_1")),
            ),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.agentsLoaded.value = true
        delegate.cachedLastUsed = LastUsedSelection(EndpointConstants.AGENTS, "agent_missing", spec = null) // not in the loaded list
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        // The selection's endpoint is gone from the config; the others are live.
        endpointConfigs.value = availableModels.value.keys.associateWith { EndpointConfig() }

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun refilterCorrectiveFallbackHoldsUntilAgentsLoadedThenRestores() = runTest {
        // Agents not loaded → the corrective fallback must HOLD (not pick a config model),
        // then loadAgents' re-run of refilter restores the agents last-used.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(
            scope,
            uiState(conversationId = "c1", selectedEndpoint = "removed", selectedModel = "ghost"),
        )
        val delegate = newDelegate(handle)
        delegate.conversationModelLoaded = true
        delegate.cachedLastUsed = LastUsedSelection(EndpointConstants.AGENTS, "agent_1", spec = null)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        // The selection's endpoint is gone from the config; the others are live.
        endpointConfigs.value = availableModels.value.keys.associateWith { EndpointConfig() }
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Success(listOf(Agent(id = "agent_1")))

        delegate.refilterModels(isNewConversation = false)
        advanceUntilIdle()
        // Held: agents unloaded, so neither last-used nor first-model was applied.
        assertThat(handle.state.selectedEndpoint).isEqualTo("removed")
        assertThat(handle.state.selectedModel).isEqualTo("ghost")

        delegate.loadAgents(isNewConversation = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_1")
    }

    // ── Group D: agent provider resolution ───────────────────────────────────
    // Upload routing decides against the agent's LLM provider, which the agent LIST
    // response omits — so it has to be fetched per agent. Everything downstream reads
    // null as "unknown", which is the pre-routing behaviour, so these tests are about
    // not *stranding* a wrong or stale value on the selection.

    @Test
    fun selectingAnAgentResolvesItsProvider() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("anthropic")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentProvider).isEqualTo("anthropic")
    }

    @Test
    fun switchingAgentsClearsTheOldProviderBeforeTheFetchLands() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        val secondFetch = CompletableDeferred<Result<Agent>>()
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("anthropic")
        coEvery { agentRepository.getAgentForViewing("agent_2") } coAnswers { secondFetch.await() }

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()
        assertThat(handle.state.selectedAgentProvider).isEqualTo("anthropic")

        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw(selection.selectedEndpoint, "agent_2"))) }
        advanceUntilIdle()

        // The previous agent's provider must not linger over the new selection: routing an
        // attachment against it for a network round-trip is exactly the wrong-answer window.
        assertThat(handle.state.selectedAgentProvider).isNull()

        secondFetch.complete(viewed("ollama"))
        advanceUntilIdle()
        assertThat(handle.state.selectedAgentProvider).isEqualTo("ollama")
    }

    @Test
    fun aProviderIsFetchedOncePerAgent() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing(any()) } returns viewed("anthropic")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()
        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw(selection.selectedEndpoint, "agent_2"))) }
        advanceUntilIdle()
        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw(selection.selectedEndpoint, "agent_1"))) }
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentProvider).isEqualTo("anthropic")
        coVerify(exactly = 1) { agentRepository.getAgentForViewing("agent_1") }
    }

    @Test
    fun leavingTheAgentsEndpointDropsTheProvider() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("anthropic")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()

        handle.update {
            copy(selection = selection.copy(choice = ModelChoice.Raw("openAI", "gpt-4o")))
        }
        advanceUntilIdle()

        // On a non-agents endpoint the endpoint name IS the provider; a stale agent provider
        // here would silently outrank it.
        assertThat(handle.state.selectedAgentProvider).isNull()
        coVerify(exactly = 0) { agentRepository.getAgentForViewing("gpt-4o") }
    }

    @Test
    fun aFailedProviderFetchLeavesTheProviderUnknown() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns Result.Error(message = "boom")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentProvider).isNull()
    }

    @Test
    fun aFailedProviderFetchIsRetriedRatherThanRememberedAsUnknown() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns Result.Error(message = "boom")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()
        assertThat(handle.state.selectedAgentProvider).isNull()

        // The observer is driven by `distinctUntilChanged` on the agent id, so a still-selected
        // agent never re-triggers it. Without a retry at the point of use, one transient error
        // routes every attachment to the provider for the rest of the ViewModel's life.
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("ollama")
        val resolved = scope.async { delegate.awaitSelectedAgentProvider() }
        advanceUntilIdle()

        assertThat(resolved.await()).isEqualTo("ollama")
        assertThat(handle.state.selectedAgentProvider).isEqualTo("ollama")
    }

    @Test
    fun anAgentMutationInvalidatesTheMemoizedProvider() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("bedrock")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()
        assertThat(handle.state.selectedAgentProvider).isEqualTo("bedrock")

        // Editing an agent doesn't change its id, so the memo would otherwise serve the pre-edit
        // provider for as long as the chat screen lives — and Bedrock vs openAI is precisely the
        // difference between a .docx going natively and going as text.
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("openAI")
        agentRevision.value += 1
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentProvider).isEqualTo("openAI")
    }

    @Test
    fun theSameFetchPublishesTheAgentsStarters() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns viewed("anthropic", listOf("Plan my week"))

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentStarters).containsExactly("Plan my week")
        coVerify(exactly = 1) { agentRepository.getAgentForViewing("agent_1") }
    }

    @Test
    fun startersAreUnresolvedWhileTheFetchRunsAndClearedOffTheAgentsEndpoint() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        val fetch = CompletableDeferred<Result<Agent>>()
        coEvery { agentRepository.getAgentForViewing("agent_1") } coAnswers { fetch.await() }

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()
        // Null, not empty: the landing must not fall back to a spec's starters for one round trip.
        assertThat(handle.state.selectedAgentStarters).isNull()

        fetch.complete(viewed("anthropic", listOf("Plan my week")))
        advanceUntilIdle()
        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw("openAI", "gpt-4o"))) }
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentStarters).isNull()
    }

    @Test
    fun aFailedFetchResolvesToNoStartersSoTheSpecFallbackShows() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedModel = "agent_1"))
        val delegate = newDelegate(handle)
        coEvery { agentRepository.getAgentForViewing("agent_1") } returns Result.Error(message = "boom")

        delegate.observeSelectedAgentProvider()
        advanceUntilIdle()

        assertThat(handle.state.selectedAgentStarters).isEmpty()
    }

    @Test
    fun awaitingAProviderOnANonAgentSelectionResolvesToNullWithoutAFetch() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedEndpoint = "openAI", selectedModel = "gpt-4o"))
        val delegate = newDelegate(handle)

        val resolved = scope.async { delegate.awaitSelectedAgentProvider() }
        advanceUntilIdle()

        assertThat(resolved.await()).isNull()
        coVerify(exactly = 0) { agentRepository.getAgentForViewing(any()) }
    }

    // ── Group G: server model specs (#538) ─────────────────────────────────

    /** A landing with a valid raw last-used, which the spec must beat. */
    private fun rawLastUsed() {
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1"))
    }

    private fun agentsReturn(vararg ids: String) {
        allowAgents()
        coEvery { agentRepository.getAgents() } returns Result.Success(ids.map { Agent(id = it) })
    }

    @Test
    fun seedPrioritizedSpecAgentBeatsLastUsedAndHoldsThroughAgentLoad() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        agentsReturn("agent_other", "agent_spec")

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")

        // An unrelated emission while the agents are still loading must not hand the landing to the
        // (valid) last-used.
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1", "gpt-5"))
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")

        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any()) }
    }

    @Test
    fun seedPrioritizedSpecAgentNeverFlickersToLastUsedInTheEmptyListWindow() = runTest {
        // loadAgents flips agentsLoaded before it publishes the list. Under this dispatcher the two
        // writes land before the seeder runs, so the window is driven by hand, as in
        // seedTier0AgentSurvivesTransientEmptyAgentsListEmission.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        agentsReturn("agent_spec")
        val history = mutableListOf<Pair<String?, String?>>()
        scope.launch {
            handle.stateFlow.map { it.selectedEndpoint to it.selectedModel }.distinctUntilChanged().toList(history)
        }

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        handle.update { copy(selection = selection.copy(agents = emptyList())) }
        advanceUntilIdle()
        handle.update { copy(selection = selection.copy(agents = listOf(Agent(id = "agent_spec")))) }
        advanceUntilIdle()

        assertThat(history).doesNotContain("openAI" to "gpt-4o")
        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")
    }

    /**
     * A `default: true` spec with `prioritize: false`: web opens every new chat on it (`ChatRoute`'s
     * first load and the `defaultPreset` later ones start from), so "Server's choice" does too, while
     * "My last-used model" keeps a usable last-used ahead of it.
     */
    private fun TestScope.assertUnprioritizedDefault(preferLastUsedModel: Boolean, configFirst: Boolean) {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        preferLastUsed.value = preferLastUsedModel
        rawLastUsed()
        val config =
            specConfig(modelSpec("other", "gpt-4o"), modelSpec("marked", "gpt-4.1", isDefault = true), prioritize = false)
        if (configFirst) startupConfig.value = config

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        startupConfig.value = config
        advanceUntilIdle()

        if (preferLastUsedModel) {
            assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4o"))
        } else {
            assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("marked", "openAI", "gpt-4.1"))
        }
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any(), any()) }
    }

    @Test
    fun anUnprioritizedDefaultSpecOpensNewChatsUnderServersChoice() = runTest {
        assertUnprioritizedDefault(preferLastUsedModel = false, configFirst = true)
    }

    @Test
    fun anUnprioritizedDefaultSpecArrivingAfterTheLandingOpensItUnderServersChoice() = runTest {
        assertUnprioritizedDefault(preferLastUsedModel = false, configFirst = false)
    }

    @Test
    fun anUnprioritizedDefaultSpecYieldsToLastUsedUnderMyLastUsedModel() = runTest {
        assertUnprioritizedDefault(preferLastUsedModel = true, configFirst = true)
    }

    @Test
    fun anUnprioritizedDefaultSpecArrivingAfterTheLandingYieldsToLastUsedUnderMyLastUsedModel() = runTest {
        assertUnprioritizedDefault(preferLastUsedModel = true, configFirst = false)
    }

    @Test
    fun anUnprioritizedDefaultSpecOpensWhenThereIsNoLastUsedUnderMyLastUsedModel() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1"))
        startupConfig.value =
            specConfig(modelSpec("other", "gpt-4o"), modelSpec("marked", "gpt-4.1", isDefault = true), prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun seedSpecWithModelSelectOffAppliesFirstSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(
            ModelSpec(name = "fast", preset = Preset(endpoint = "openAI", model = "gpt-4.1")),
            agentSpec("agent_spec"),
            prioritize = null,
            modelSelect = false,
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun seedSpecHoldsWhenLastUsedChangesInAnotherConversation() = runTest {
        // A pick inside some other conversation rewrites last-used; the landing stays on the spec.
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        agentsReturn("agent_spec")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        lastUsedModel.value = "gpt-4.1"
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")
    }

    @Test
    fun seedLandingPickYieldsSpecUntilTheChatIsHandedOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        agentsReturn("agent_spec")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        // The user picks a model on the landing (the DataStore write echoes back as last-used).
        delegate.onChoiceSelected(ModelChoice.Raw("openAI", "gpt-4.1"))
        lastUsedModel.value = "gpt-4.1"
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        // The chat starts (Created sets the id), then the landing is reset for the next new chat.
        handle.update { copy(conversation = conversation.copy(conversationId = "c1")) }
        advanceUntilIdle()
        delegate.rearmModelSpecDefault()
        handle.update { copy(conversation = conversation.copy(conversationId = null)) }
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")
    }

    @Test
    fun seedSpecAgentMissingFromLoadedListFallsBackToLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(agentSpec("agent_gone", isDefault = true))
        agentsReturn("agent_other")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedSpecAgentWithAgentsDeniedFallsToConfigModel() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        denyAgents()

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedTier0OverrideBeatsSpecIncludingAfterAgentsLoad() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_X")
        rawLastUsed()
        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        agentsReturn("agent_spec", "agent_X")

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")

        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_X")
    }

    @Test
    fun seedNullConfigDoesNotBlockAndALateConfigSwitchesToSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        agentsReturn("agent_spec")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        startupConfig.value = specConfig(agentSpec("agent_spec", isDefault = true))
        advanceUntilIdle()
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_spec")
    }

    @Test
    fun seedSoftSpecAppliesWithoutLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        startupConfig.value = specConfig(agentSpec("agent_soft", softDefault = true), prioritize = false)
        agentsReturn("agent_first", "agent_soft")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        // Not the first agent (Tier 2): the soft spec sits above it.
        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_soft")
    }

    @Test
    fun seedSoftSpecYieldsToValidLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        // prioritize does not upgrade a soft default.
        startupConfig.value = specConfig(agentSpec("agent_soft", softDefault = true), prioritize = true)
        agentsReturn("agent_soft")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun seedSoftSpecAppliesOverStaleAgentLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        lastUsedEndpoint.value = EndpointConstants.AGENTS
        lastUsedModel.value = "agent_gone"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o"))
        startupConfig.value = specConfig(agentSpec("agent_soft", softDefault = true), prioritize = false)
        agentsReturn("agent_first", "agent_soft")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_soft")
    }

    @Test
    fun namedSpecsSharingAModelRemainDistinctAndRawSelectionClearsSpec() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        val first = ModelSpec(name = "first", preset = Preset(endpoint = "custom", model = "same"))
        delegate.onSpecSelected(first)
        assertThat(handle.state.selectedSpec).isEqualTo("first")
        delegate.onSpecSelected(first.copy(name = "second"))
        assertThat(handle.state.selectedModel).isEqualTo("same")
        assertThat(handle.state.selectedSpec).isEqualTo("second")
        delegate.onChoiceSelected(ModelChoice.Raw("custom", "same"))
        assertThat(handle.state.selectedSpec).isNull()
    }

    private fun modelSpec(name: String, model: String, isDefault: Boolean = false, softDefault: Boolean = false) =
        ModelSpec(
            name = name,
            preset = Preset(endpoint = "openAI", model = model),
            isDefault = isDefault,
            softDefault = softDefault,
        )

    /** The stored last-used after the user picked [spec]: its pair plus its name. */
    private fun specLastUsed(spec: ModelSpec) {
        lastUsedEndpoint.value = spec.preset?.endpoint
        lastUsedModel.value = spec.preset?.model
        lastUsedSpec.value = spec.name
    }

    @Test
    fun specPickPersistsItsNameAndRawPickClearsIt() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)

        delegate.onSpecSelected(modelSpec("fast", "gpt-4.1"))
        advanceUntilIdle()
        coVerify(exactly = 1) { settingsDataStore.setLastUsedModel("openAI", "gpt-4.1", "fast") }
        assertThat(delegate.cachedLastUsed?.spec).isEqualTo("fast")

        delegate.onChoiceSelected(ModelChoice.Raw("openAI", "gpt-4o"))
        advanceUntilIdle()
        coVerify(exactly = 1) { settingsDataStore.setLastUsedModel("openAI", "gpt-4o", null) }
        assertThat(delegate.cachedLastUsed?.spec).isNull()
    }

    @Test
    fun seedLastSpecBeatsFirstSpecUnderPrioritize() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        val first = modelSpec("first", "gpt-4o")
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = specConfig(first, picked, prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    @Test
    fun seedDefaultSpecBeatsLastSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        val marked = modelSpec("marked", "gpt-4o", isDefault = true)
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = specConfig(marked, picked, prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun seedLastSpecBeatsSoftDefault() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        val soft = modelSpec("soft", "gpt-4o", softDefault = true)
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = specConfig(soft, picked, prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    @Test
    fun seedLastUsedReopensARetargetedSpecOnItsNewPair() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        lastUsedSpec.value = "picked"
        // `picked` now runs gpt-4.1, not the stored gpt-4o; with nothing marked `default` the
        // last pick decides, and it was the spec, so the spec opens on its new pair.
        startupConfig.value = specConfig(
            modelSpec("other", "gpt-4o"),
            modelSpec("picked", "gpt-4.1"),
            prioritize = false,
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    /** Specs `[S → gpt-4.1]` (it was gpt-4o), no `default`, prioritized; the user's last pick was S. */
    private fun TestScope.assertRetargetedLastSpecReopens(preferLastUsedModel: Boolean) {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        preferLastUsed.value = preferLastUsedModel
        rawLastUsed()
        lastUsedSpec.value = "S"
        startupConfig.value = specConfig(modelSpec("S", "gpt-4.1"), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isEqualTo("S")
    }

    @Test
    fun retargetedLastSpecReopensOnItsNewPairUnderServersChoice() = runTest {
        assertRetargetedLastSpecReopens(preferLastUsedModel = false)
    }

    @Test
    fun retargetedLastSpecReopensOnItsNewPairUnderMyLastUsedModel() = runTest {
        assertRetargetedLastSpecReopens(preferLastUsedModel = true)
    }

    @Test
    fun aLandingOnALastSpecFollowsItWhenTheConfigRetargetsIt() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        lastUsedSpec.value = "S"
        startupConfig.value = specConfig(modelSpec("S", "gpt-4o"), prioritize = true)
        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        assertThat(handle.state.selectedSpec).isEqualTo("S")
        val seen = mutableListOf<ModelChoice>()
        val watcher = scope.launch { handle.stateFlow.map { it.selection.choice }.distinctUntilChanged().toList(seen) }

        startupConfig.value = specConfig(modelSpec("S", "gpt-4.1"), prioritize = true)
        advanceUntilIdle()
        watcher.cancel()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("S", "openAI", "gpt-4.1"))
        // Dropped to the raw pair at most once on the way, never back to S on gpt-4o.
        assertThat(seen.drop(1)).doesNotContain(ModelChoice.Spec("S", "openAI", "gpt-4o"))
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any(), any()) }
    }

    @Test
    fun anUnprioritizedDefaultSpecBeatsALastSpecAsOnWeb() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), picked, prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun specPickOnLandingSurvivesLaterSeederEmissions() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(
            agentSpec("agent_soft", softDefault = true),
            modelSpec("picked", "gpt-4.1"),
            prioritize = false,
        )
        agentsReturn("agent_soft")

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        delegate.onSpecSelected(modelSpec("picked", "gpt-4.1"))
        // The stored write is mocked, so drive the emission it would cause, then the agent load.
        specLastUsed(modelSpec("picked", "gpt-4.1"))
        delegate.loadAgents(isNewConversation = true)
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1", "gpt-5"))
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    // --- Entry points under enforce, stale stored specs ---

    private fun enforced(vararg specs: ModelSpec) =
        StartupConfig(modelSpecs = ModelSpecs(list = specs.toList(), enforce = true, prioritize = false))

    /** [enforced], with `openAI` listed in `addedEndpoints`, so a raw openAI last-used is shown. */
    private fun enforcedWithAddedOpenAi(vararg specs: ModelSpec) = StartupConfig(
        modelSpecs = ModelSpecs(list = specs.toList(), enforce = true, prioritize = false, addedEndpoints = listOf("openAI")),
    )

    private fun TestScope.assertSoftSpecBeatsRawLastUsedUnderEnforce(preferLastUsedModel: Boolean) {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        preferLastUsed.value = preferLastUsedModel
        rawLastUsed()
        startupConfig.value = enforcedWithAddedOpenAi(modelSpec("soft", "gpt-4.1", softDefault = true))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("soft")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun underEnforceASoftSpecBeatsARawLastUsedOnAnAddedEndpoint() = runTest {
        assertSoftSpecBeatsRawLastUsedUnderEnforce(preferLastUsedModel = false)
    }

    @Test
    fun underEnforceASoftSpecBeatsARawLastUsedOnAnAddedEndpointWithPreferLastUsed() = runTest {
        assertSoftSpecBeatsRawLastUsedUnderEnforce(preferLastUsedModel = true)
    }

    @Test
    fun underEnforceWithNoResolvedSpecTheDefaultSpecOpensBeforeTheFirst() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = enforcedWithAddedOpenAi(modelSpec("first", "gpt-4.1"), modelSpec("marked", "gpt-4o", isDefault = true))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun underEnforceALastSpecThatCannotOpenFallsBackToASpecThatCan() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        rawLastUsed()
        val gone = ModelSpec(name = "gone", preset = Preset(endpoint = "openAI", model = "gpt-retired"))
        specLastUsed(gone)
        startupConfig.value = enforcedWithAddedOpenAi(gone, modelSpec("open", "gpt-4.1"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("open")
    }

    @Test
    fun underEnforceASpecWhoseAgentIsMissingGivesWayToTheNextSpec() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = enforcedWithAddedOpenAi(agentSpec("agent_hidden"), modelSpec("open", "gpt-4.1"))
        agentsReturn("agent_other")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("open")
    }

    @Test
    fun underEnforceARawModelSeededBeforeTheConfigGivesWayToASpec() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        rawLastUsed()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        startupConfig.value = enforcedWithAddedOpenAi(modelSpec("open", "gpt-4.1"))
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("open")
    }

    @Test
    fun underEnforceARawPickOnTheLandingStays() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        startupConfig.value = enforcedWithAddedOpenAi(modelSpec("open", "gpt-4.1"))
        val delegate = newDelegate(handle)
        rawLastUsed()
        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        delegate.onChoiceSelected(ModelChoice.Raw("openAI", "gpt-4o"))
        lastUsedSpec.value = null
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isNull()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun underEnforceWithNoResolvedSpecTheFirstSpecOpens() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = enforcedWithAddedOpenAi(modelSpec("first", "gpt-4.1"), modelSpec("second", "gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("first")
    }

    @Test
    fun tier0AgentCardAdoptsTheSpecForItsAgentUnderEnforce() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_w")
        rawLastUsed()
        startupConfig.value = enforced(ModelSpec(name = "writer", preset = Preset(endpoint = "agents", agentId = "agent_w")))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("agent_w")
        assertThat(handle.state.selectedSpec).isEqualTo("writer")
    }

    @Test
    fun tier0ShortcutAdoptsTheOnlySpecOnItsPairUnderEnforce() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = enforced(modelSpec("fast", "gpt-4.1"), modelSpec("other", "gpt-4o"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun tier0ShortcutAdoptsItsSpecWhenTheConfigArrivesAfterTheLaunch() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedSpec).isNull()

        startupConfig.value = enforced(modelSpec("fast", "gpt-4.1"))
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun tier0ShortcutSurvivesALastUsedSpecResolvingWhenTheConfigArrives() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        lastUsedSpec.value = "other"

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        startupConfig.value = enforced(modelSpec("fast", "gpt-4.1"), modelSpec("other", "gpt-4o"))
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun tier0ShortcutWithTwoSpecsOnItsPairStaysRaw() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = enforced(modelSpec("fast", "gpt-4.1"), modelSpec("careful", "gpt-4.1"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun tier0ShortcutStaysRawWithoutEnforce() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("fast", "gpt-4.1"), prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun conversationSpecIsHeldAsTheServerHoldsIt() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        startupConfig.value = specConfig(modelSpec("fast", "gpt-4.1"), prioritize = false)

        // Retargeted on the same endpoint: the server applies it on the stored model.
        delegate.applyResolvedConversationModel("openAI", "gpt-4o", spec = "fast")
        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4o"))

        // Not served: hidden (`showInMenu: false`) specs never are, and the server still applies them.
        delegate.applyResolvedConversationModel("openAI", "gpt-4o", spec = "hidden")
        assertThat(handle.state.selectedSpec).isEqualTo("hidden")

        // On another endpoint: the server refuses the name ("Model spec mismatch").
        delegate.applyResolvedConversationModel("azureOpenAI", "gpt-4.1", spec = "fast")
        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("azureOpenAI", "gpt-4.1"))
    }

    @Test
    fun underEnforceAConversationOnARetargetedSpecMovesToTheModelTheServerRuns() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        startupConfig.value = enforced(modelSpec("fast", "gpt-4.1"))

        delegate.applyResolvedConversationModel("openAI", "gpt-4o", spec = "fast")

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4.1"))
    }

    @Test
    fun conversationSpecAppliedBeforeTheConfigIsCheckedOnceItArrives() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(conversationId = "c1"))
        val delegate = newDelegate(handle)
        rawLastUsed()

        delegate.applyResolvedConversationModel("openAI", "gpt-4o", spec = "fast")
        assertThat(handle.state.selectedSpec).isEqualTo("fast")

        delegate.seedInitialSelection(isNewConversation = false)
        startupConfig.value = specConfig(
            ModelSpec(name = "fast", preset = Preset(endpoint = "azureOpenAI", model = "gpt-4o")),
            prioritize = false,
        )
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4o"))
    }

    @Test
    fun aHiddenConversationSpecSurvivesTheConfigArriving() = runTest {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)), uiState(conversationId = "c1"))
        val delegate = newDelegate(handle)
        rawLastUsed()
        delegate.applyResolvedConversationModel("openAI", "gpt-4o", spec = "hidden")

        delegate.seedInitialSelection(isNewConversation = false)
        startupConfig.value = enforced(modelSpec("fast", "gpt-4.1"))
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("hidden", "openAI", "gpt-4o"))
    }

    @Test
    fun specPickGoesThroughTheModelPickPath() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)

        delegate.onSpecSelected(ModelSpec(name = "writer", preset = Preset(endpoint = "agents", agentId = "agent_w")))
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_w")
        assertThat(handle.state.selectedSpec).isEqualTo("writer")
        coVerify(exactly = 1) { settingsDataStore.setLastUsedModel(EndpointConstants.AGENTS, "agent_w", "writer") }
    }

    // ── Group H: "Start new chats on: My last-used model" (#552) ─────────────

    @Test
    fun preferLastUsedOpensOnRawLastUsedUnderPrioritize() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4.1", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun preferLastUsedReopensLastSpecOverADefaultSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        val marked = modelSpec("marked", "gpt-4o", isDefault = true)
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = specConfig(marked, picked, prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    @Test
    fun preferLastUsedFallsBackToTheSpecWhenLastUsedIsStale() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        lastUsedModel.value = "gpt-3"
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4.1", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun preferLastUsedIsIgnoredWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4.1"), prioritize = null, modelSelect = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun preferLastUsedSkipsARawLastUsedUnderEnforce() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(modelSpec("marked", "gpt-4.1", isDefault = true)),
                enforce = true,
                addedEndpoints = listOf("openAI"),
                prioritize = true,
            ),
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun preferLastUsedKeepsALastSpecUnderEnforce() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        val marked = modelSpec("marked", "gpt-4o", isDefault = true)
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(list = listOf(marked, picked), enforce = true, prioritize = true),
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    @Test
    fun togglingPreferLastUsedMovesTheOpenLanding() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4.1", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedSpec).isEqualTo("marked")

        preferLastUsed.value = true
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        assertThat(handle.state.selectedSpec).isNull()

        preferLastUsed.value = false
        advanceUntilIdle()
        assertThat(handle.state.selectedSpec).isEqualTo("marked")
        coVerify(exactly = 0) { settingsDataStore.setLastUsedModel(any(), any(), any()) }
    }

    @Test
    fun togglingPreferLastUsedKeepsAStartChatOverride() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        preferLastUsed.value = true
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        preferLastUsed.value = false
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun togglingPreferLastUsedWithoutSpecsLeavesTheLanding() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = StartupConfig()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        preferLastUsed.value = true
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    /** Starts the landing's chat, then resets the landing for the next new chat, as the handoff does. */
    private fun TestScope.handOff(handle: ChatStateHandle, delegate: ModelSelectionDelegate) {
        handle.update { copy(conversation = conversation.copy(conversationId = "c1")) }
        advanceUntilIdle()
        delegate.rearmModelSpecDefault()
        handle.update { copy(conversation = conversation.copy(conversationId = null)) }
        advanceUntilIdle()
    }

    @Test
    fun startChatOverrideLastsOneChatUnderPreferLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        preferLastUsed.value = true
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        handOff(handle, delegate)

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun startChatOverrideLastsOneChatWithoutSpecs() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = StartupConfig()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        handOff(handle, delegate)

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    /** Last-used on anthropic, which the spec config's `addedEndpoints` no longer lists. */
    private fun hiddenLastUsed() {
        lastUsedEndpoint.value = "anthropic"
        lastUsedModel.value = "claude"
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1"), "anthropic" to listOf("claude"))
    }

    @Test
    fun preferLastUsedSkipsALastUsedOnAHiddenEndpoint() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        hiddenLastUsed()
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(modelSpec("marked", "gpt-4.1", isDefault = true)),
                addedEndpoints = listOf("openAI"),
                prioritize = true,
            ),
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun softSpecBeatsALastUsedOnAHiddenEndpoint() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        hiddenLastUsed()
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(modelSpec("soft", "gpt-4.1", softDefault = true)),
                addedEndpoints = listOf("openAI"),
                prioritize = false,
            ),
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("soft")
    }

    @Test
    fun presetLoadedOnTheLandingKeepsOverThePrioritizedSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedSpec).isEqualTo("marked")

        // PresetPromptDelegate writes the preset's choice straight to state.
        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw("openAI", "gpt-4.1"))) }
        // A models refresh re-runs the seeder.
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1", "gpt-5"))
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun preferLastUsedFallsBackToTheSpecWhenLastUsedEndpointListsNoModels() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        lastUsedEndpoint.value = "openAI"
        lastUsedModel.value = "gpt-4o"
        // openAI is still configured, but its model list came back empty (a revoked key).
        endpointConfigs.value = mapOf("openAI" to EndpointConfig(), "google" to EndpointConfig())
        availableModels.value = mapOf("openAI" to emptyList(), "google" to listOf("gemini"))
        val marked = ModelSpec(
            name = "marked",
            preset = Preset(endpoint = "google", model = "gemini"),
            isDefault = true,
        )
        startupConfig.value = specConfig(marked, prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun startChatOverrideWithStaleLastUsedHandsTheNextChatToTheSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        preferLastUsed.value = true
        rawLastUsed()
        lastUsedModel.value = "gpt-3"
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), prioritize = true)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        handOff(handle, delegate)

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun startChatOverrideWithNoLastUsedHandsTheNextChatToTheFirstModel() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1"))
        startupConfig.value = StartupConfig()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        handOff(handle, delegate)

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun rawShortcutOnAHiddenEndpointYieldsToTheSpecWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o"), prioritize = null, modelSelect = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun rawShortcutBeforeTheConfigHandsBackToTheSpecWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o"), prioritize = null, modelSelect = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun rawShortcutOnAHiddenEndpointOpensTheOnlySpecOnItsPairWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1")
        rawLastUsed()
        startupConfig.value = specConfig(
            modelSpec("marked", "gpt-4o"),
            modelSpec("fast", "gpt-4.1"),
            prioritize = null,
            modelSelect = false,
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun agentCardWinsOverTheSpecWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_w")
        rawLastUsed()
        agentsReturn("agent_w")
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o"), prioritize = null, modelSelect = false)

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("agent_w")
        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun agentCardBeforeTheConfigKeepsTheLandingWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_w")
        rawLastUsed()
        agentsReturn("agent_w")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_w")

        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o"), prioritize = null, modelSelect = false)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("agent_w")
        assertThat(handle.state.selectedSpec).isNull()
    }

    @Test
    fun agentCardLastsOneChatWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialAgentId = "agent_w")
        rawLastUsed()
        agentsReturn("agent_w")
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o"), prioritize = null, modelSelect = false)
        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_w")

        handOff(handle, delegate)

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    // --- The preset the user pinned as default ---

    private val pinnedRaw =
        Preset(presetId = "p1", defaultPreset = true, endpoint = "openAI", model = "gpt-4.1", temperature = 0.3)

    @Test
    fun aPinnedPresetStartsTheLandingWithItsParametersAheadOfAnUnprioritizedDefaultSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), prioritize = false)
        pinnedPreset.value = pinnedRaw

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4.1"))
        assertThat(handle.state.modelParameters.temperature).isEqualTo(0.3f)
    }

    @Test
    fun aPinnedPresetArrivingAfterTheLandingSeededReplacesTheSeedersChoice() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = StartupConfig()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        pinnedPreset.value = pinnedRaw
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun aPickOnTheLandingOutlastsAPinnedPresetAndTheNextNewChatStartsFromThePinAgain() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = StartupConfig()
        pinnedPreset.value = pinnedRaw

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        delegate.onChoiceSelected(ModelChoice.Raw("openAI", "gpt-4o"))
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1", "gpt-5"))
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        handOff(handle, delegate)

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun aPinnedPresetKeepsItsServedSpecAndBeatsThePrioritizedDefault() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), modelSpec("fast", "gpt-4.1"))
        pinnedPreset.value = pinnedRaw.copy(spec = "fast")

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4.1"))
    }

    @Test
    fun underPrioritizeAPinnedPresetWithoutASpecLeavesTheSpecDefault() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true))
        pinnedPreset.value = pinnedRaw

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun aPinnedPresetIsIgnoredWhereThePresetsMenuIsOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = StartupConfig(interfaceConfig = InterfaceConfig(presets = false))
        pinnedPreset.value = pinnedRaw

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun aPinnedAgentMissingFromTheLoadedListGivesWayToLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = StartupConfig()
        agentsReturn("agent_other")
        pinnedPreset.value = Preset(presetId = "p1", defaultPreset = true, endpoint = "agents", agentId = "agent_gone")

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun aStartChatShortcutBeatsAPinnedPreset() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4o")
        rawLastUsed()
        startupConfig.value = StartupConfig()
        pinnedPreset.value = pinnedRaw

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    @Test
    fun myLastUsedModelStartsOnLastUsedOverAPinnedPreset() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        startupConfig.value = StartupConfig()
        pinnedPreset.value = pinnedRaw

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")
    }

    // --- Model shortcuts recorded from a spec ---

    @Test
    fun specShortcutOpensItsSpecOverThePrioritizedDefault() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1", initialSpec = "fast")
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), modelSpec("fast", "gpt-4.1"))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4.1"))
    }

    @Test
    fun specShortcutFollowsItsSpecToANewPair() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4o", initialSpec = "fast")
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("fast", "gpt-4.1"), prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4.1"))
    }

    @Test
    fun specShortcutWhoseSpecIsGoneOpensItsRawPair() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4.1", initialSpec = "gone")
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true))

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4.1"))
    }

    @Test
    fun specShortcutBeforeTheConfigOpensItsSpecWhenTheConfigArrives() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle, initialEndpoint = "openAI", initialModel = "gpt-4o", initialSpec = "fast")
        rawLastUsed()

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4o")

        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true), modelSpec("fast", "gpt-4.1"))
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4.1"))
    }

    // --- Seeding-table rows (feature/chat/CLAUDE.md "New-chat model seeding") ---

    @Test
    fun myLastUsedModelBeatsASoftDefaultWithoutPrioritize() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        preferLastUsed.value = true
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("soft", "gpt-4.1", softDefault = true), prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4o"))
    }

    private fun TestScope.assertNoSoftDefaultActsAsNoSpecs(preferLastUsedModel: Boolean) {
        val handle = newHandle(TestScope(StandardTestDispatcher(testScheduler)))
        val delegate = newDelegate(handle)
        preferLastUsed.value = preferLastUsedModel
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("first", "gpt-4.1"), prioritize = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4o"))
    }

    @Test
    fun withoutPrioritizeOrASoftDefaultLastUsedDecidesUnderServersChoice() = runTest {
        assertNoSoftDefaultActsAsNoSpecs(preferLastUsedModel = false)
    }

    @Test
    fun withoutPrioritizeOrASoftDefaultLastUsedDecidesUnderMyLastUsedModel() = runTest {
        assertNoSoftDefaultActsAsNoSpecs(preferLastUsedModel = true)
    }

    @Test
    fun aStoredLastSpecReopensWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        val picked = modelSpec("picked", "gpt-4.1")
        rawLastUsed()
        specLastUsed(picked)
        startupConfig.value = specConfig(modelSpec("first", "gpt-4o"), picked, prioritize = null, modelSelect = false)

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("picked")
    }

    @Test
    fun serversChoiceOpensTheSpecOverARawLastUsedUnderEnforce() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(modelSpec("marked", "gpt-4.1", isDefault = true)),
                enforce = true,
                addedEndpoints = listOf("openAI"),
                prioritize = true,
            ),
        )

        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedSpec).isEqualTo("marked")
    }

    @Test
    fun aComposerSwapOnTheLandingDisplacesTheSpec() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        rawLastUsed()
        startupConfig.value = specConfig(modelSpec("marked", "gpt-4o", isDefault = true))
        delegate.seedInitialSelection(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedSpec).isEqualTo("marked")

        // The queued-edit composer swap writes the selection directly, not through the delegate.
        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw("openAI", "gpt-4.1"))) }
        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1", "gpt-5"))
        advanceUntilIdle()

        assertThat(handle.state.selection.choice).isEqualTo(ModelChoice.Raw("openAI", "gpt-4.1"))
    }

    @Test
    fun rawLastUsedStillBacksAnUnusableSpecWithModelSelectOff() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope, uiState(selectedEndpoint = "openAI"))
        val delegate = newDelegate(handle)
        rawLastUsed()
        lastUsedModel.value = "gpt-4.1"
        // The only spec can't apply (its agent is gone): web falls back to the last setup, not the
        // first model.
        agentsReturn("agent_other")
        startupConfig.value = specConfig(agentSpec("agent_gone", isDefault = true), modelSelect = false)

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    @Test
    fun presetLoadedWhileItsModelsLoadIsNotReplacedByLastUsed() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val delegate = newDelegate(handle)
        lastUsedEndpoint.value = EndpointConstants.AGENTS
        lastUsedModel.value = "agent_1"
        agentsReturn("agent_1")
        startupConfig.value = StartupConfig()

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("agent_1")

        // A preset on openAI, whose models haven't arrived; then the endpoint configs land.
        handle.update { copy(selection = selection.copy(choice = ModelChoice.Raw("openAI", "gpt-4.1"))) }
        endpointConfigs.value = mapOf("openAI" to EndpointConfig())
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")

        availableModels.value = mapOf("openAI" to listOf("gpt-4o", "gpt-4.1"))
        advanceUntilIdle()
        assertThat(handle.state.selectedModel).isEqualTo("gpt-4.1")
    }

    /** `GET /api/agents/:id`'s answer, as the delegate reads it: the provider and the starters. */
    private fun viewed(provider: String?, starters: List<String> = emptyList()): Result<Agent> =
        Result.Success(Agent(id = "agent", provider = provider, conversationStarters = starters))

    @Test
    fun defaultStartupAgent_winsOverLastUsedOnBareNewChat() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val defaultAgentFlow = MutableStateFlow<String?>("agent_default")
        val delegate = ModelSelectionDelegate(
            handle = ModelSelectionHandle(handle),
            configRepository = configRepository,
            agentRepository = agentRepository,
            settingsDataStore = settingsDataStore,
            permissionGate = permissionGate,
            connectivityObserver = connectivityObserver,
            preferLastUsedModel = preferLastUsed,
            pinnedPreset = pinnedPreset,
            defaultAgentId = defaultAgentFlow,
        )
        rawLastUsed()
        lastUsedModel.value = "gpt-4.1"
        agentsReturn("agent_other", "agent_default")
        startupConfig.value = StartupConfig()

        delegate.seedInitialSelection(isNewConversation = true)
        delegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(handle.state.selectedModel).isEqualTo("agent_default")
    }

    @Test
    fun defaultStartupAgent_yieldsToExplicitInitialAgentAndFallsThroughWhenMissing() = runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val handle = newHandle(scope)
        val defaultAgentFlow = MutableStateFlow<String?>("agent_default")
        val explicitDelegate = ModelSelectionDelegate(
            handle = ModelSelectionHandle(handle),
            configRepository = configRepository,
            agentRepository = agentRepository,
            settingsDataStore = settingsDataStore,
            permissionGate = permissionGate,
            connectivityObserver = connectivityObserver,
            preferLastUsedModel = preferLastUsed,
            pinnedPreset = pinnedPreset,
            defaultAgentId = defaultAgentFlow,
            initialAgentId = "agent_explicit",
        )
        agentsReturn("agent_default", "agent_explicit")
        startupConfig.value = StartupConfig()

        explicitDelegate.seedInitialSelection(isNewConversation = true)
        explicitDelegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(handle.state.selectedModel).isEqualTo("agent_explicit")

        // When the configured default agent no longer exists, fall through to last-used.
        val missingHandle = newHandle(scope)
        val missingDelegate = ModelSelectionDelegate(
            handle = ModelSelectionHandle(missingHandle),
            configRepository = configRepository,
            agentRepository = agentRepository,
            settingsDataStore = settingsDataStore,
            permissionGate = permissionGate,
            connectivityObserver = connectivityObserver,
            preferLastUsedModel = preferLastUsed,
            pinnedPreset = pinnedPreset,
            defaultAgentId = MutableStateFlow("agent_deleted"),
        )
        rawLastUsed()
        lastUsedModel.value = "gpt-4.1"

        missingDelegate.seedInitialSelection(isNewConversation = true)
        missingDelegate.loadAgents(isNewConversation = true)
        advanceUntilIdle()

        assertThat(missingHandle.state.selectedEndpoint).isEqualTo("openAI")
        assertThat(missingHandle.state.selectedModel).isEqualTo("gpt-4.1")
    }
}
