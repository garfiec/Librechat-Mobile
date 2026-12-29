package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.ToolConstants
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.LastUsedSelection
import com.garfiec.librechat.core.data.datastore.SpecChatTools
import com.garfiec.librechat.core.model.ArtifactsMode
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.ui.components.ModelParameters
import com.garfiec.librechat.feature.chat.util.SpecTools
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import kotlin.time.Instant

/**
 * A reopened conversation runs on the parameters it was last sent with, as on web. The list route
 * sends none, so a row it cached is asked for once per process. The record is process-wide, so
 * each test opens its own conversation id.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelConversationParametersTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val fixture = ChatViewModelTestFixture()
    private val conversationRepository get() = fixture.conversationRepository
    private val startupConfig = MutableStateFlow<StartupConfig?>(null)

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        fixture.stubDefaults()
        every { fixture.configRepository.startupConfig } returns startupConfig
        // The seeder combines last-used; a relaxed mock's flow never emits.
        every { fixture.settingsDataStore.lastUsedSelection } returns MutableStateFlow(LastUsedSelection.NONE)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun listed(id: String) = Conversation(conversationId = id, endpoint = "openAI", model = "gpt-4.1")

    private fun open(id: String) = fixture.build(
        defaultDispatcher = testDispatcher,
        initialConversationId = id,
        activeAccountProvider = InMemoryActiveAccountProvider(AccountState.Resolved(AccountId("srv:user-1"))),
    )

    @Test
    fun storedParametersAreRestoredWithoutAsking() = runTest(testDispatcher) {
        coEvery { conversationRepository.getConversation("cp-cached", any()) } returns
            Result.Success(listed("cp-cached").copy(temperature = 0.2, reasoningEffort = "high"))

        val vm = open("cp-cached")
        advanceUntilIdle()

        assertEquals(0.2f, vm.uiState.value.modelParameters.temperature)
        assertEquals("high", vm.uiState.value.modelParameters.dynamicValues["reasoning_effort"])
        coVerify(exactly = 0) { conversationRepository.refreshConversation("cp-cached", any()) }
    }

    @Test
    fun aListedRowIsAskedForItsParametersOnce() = runTest(testDispatcher) {
        coEvery { conversationRepository.getConversation("cp-listed", any()) } returns Result.Success(listed("cp-listed"))
        coEvery { conversationRepository.refreshConversation("cp-listed", any()) } returns
            Result.Success(listed("cp-listed").copy(maxContextTokens = 64000))

        val vm = open("cp-listed")
        advanceUntilIdle()
        open("cp-listed")
        advanceUntilIdle()

        assertEquals(64000, vm.uiState.value.modelParameters.maxContextTokens)
        coVerify(exactly = 1) { conversationRepository.refreshConversation("cp-listed", any()) }
    }

    @Test
    fun storedParametersWinOverTheSpecsPreset() = runTest(testDispatcher) {
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(
                    ModelSpec(name = "deep", preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9)),
                ),
            ),
        )
        coEvery { conversationRepository.getConversation("cp-spec", any()) } returns
            Result.Success(listed("cp-spec").copy(spec = "deep", temperature = 0.1))

        val vm = open("cp-spec")
        advanceUntilIdle()

        assertEquals("deep", vm.uiState.value.selectedSpec)
        assertEquals(0.1f, vm.uiState.value.modelParameters.temperature)
    }

    @Test
    fun underEnforceAReopenedSpecChatShowsThePresetTheServerRuns() = runTest(testDispatcher) {
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                enforce = true,
                list = listOf(
                    ModelSpec(name = "deep", preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9)),
                ),
            ),
        )
        coEvery { conversationRepository.getConversation("cp-enforce", any()) } returns
            Result.Success(listed("cp-enforce").copy(spec = "deep", temperature = 0.1))

        val vm = open("cp-enforce")
        advanceUntilIdle()

        assertEquals("deep", vm.uiState.value.selectedSpec)
        assertEquals(0.9f, vm.uiState.value.modelParameters.temperature)
    }

    /** Parameters cached at version 1 of the chat, on a row the list has since moved to version 2. */
    private fun stale(id: String) = listed(id).copy(
        temperature = 0.2,
        parametersAsOf = Instant.fromEpochMilliseconds(1_000),
        updatedAt = Instant.fromEpochMilliseconds(2_000),
    )

    @Test
    fun aChatChangedElsewhereShowsItsCacheThenTheServersParameters() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { conversationRepository.getConversation("cp-stale", any()) } returns Result.Success(stale("cp-stale"))
        coEvery { conversationRepository.refreshConversation("cp-stale", any()) } coAnswers {
            gate.await()
            Result.Success(listed("cp-stale").copy(temperature = 0.7))
        }

        val vm = open("cp-stale")
        advanceUntilIdle()
        assertEquals(0.2f, vm.uiState.value.modelParameters.temperature)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(0.7f, vm.uiState.value.modelParameters.temperature)
    }

    @Test
    fun anOfflineOpenOfAChangedChatKeepsItsCache() = runTest(testDispatcher) {
        coEvery { conversationRepository.getConversation("cp-offline", any()) } returns Result.Success(stale("cp-offline"))
        coEvery { conversationRepository.refreshConversation("cp-offline", any()) } returns
            Result.Error(IllegalStateException("offline"))

        val vm = open("cp-offline")
        advanceUntilIdle()

        assertEquals(0.2f, vm.uiState.value.modelParameters.temperature)
    }

    @Test
    fun aTweakMadeWhileTheFetchIsOutStays() = runTest(testDispatcher) {
        val gate = CompletableDeferred<Unit>()
        coEvery { conversationRepository.getConversation("cp-tweak", any()) } returns Result.Success(stale("cp-tweak"))
        coEvery { conversationRepository.refreshConversation("cp-tweak", any()) } coAnswers {
            gate.await()
            Result.Success(listed("cp-tweak").copy(temperature = 0.7))
        }

        val vm = open("cp-tweak")
        advanceUntilIdle()
        vm.updateModelParameters(vm.uiState.value.modelParameters.copy(temperature = 0.4f))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(0.4f, vm.uiState.value.modelParameters.temperature)
    }

    @Test
    fun aSpecDropDuringTheBackfillFetchStillAppliesTheFetchedParameters() = runTest(testDispatcher) {
        val deep = ModelSpec(name = "deep", preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9))
        startupConfig.value = StartupConfig(modelSpecs = ModelSpecs(list = listOf(deep)))
        val gate = CompletableDeferred<Unit>()
        coEvery { conversationRepository.getConversation("cp-drop", any()) } returns
            Result.Success(stale("cp-drop").copy(spec = "deep"))
        coEvery { conversationRepository.refreshConversation("cp-drop", any()) } coAnswers {
            gate.await()
            Result.Success(listed("cp-drop").copy(spec = "deep", temperature = 0.7))
        }

        val vm = open("cp-drop")
        advanceUntilIdle()
        assertEquals("deep", vm.uiState.value.selectedSpec)
        // Moved to another endpoint, where the server would refuse the name with this model.
        val moved = deep.copy(preset = deep.preset!!.copy(endpoint = "azureOpenAI"))
        startupConfig.value = StartupConfig(modelSpecs = ModelSpecs(list = listOf(moved)))
        advanceUntilIdle()
        assertNull(vm.uiState.value.selectedSpec)
        assertEquals(0.2f, vm.uiState.value.modelParameters.temperature)

        gate.complete(Unit)
        advanceUntilIdle()

        assertNull(vm.uiState.value.selectedSpec)
        assertEquals(0.7f, vm.uiState.value.modelParameters.temperature)
    }

    @Test
    fun anUnchangedChatIsNotAskedAgain() = runTest(testDispatcher) {
        coEvery { conversationRepository.getConversation("cp-fresh", any()) } returns
            Result.Success(stale("cp-fresh").copy(updatedAt = Instant.fromEpochMilliseconds(1_000)))

        open("cp-fresh")
        advanceUntilIdle()

        coVerify(exactly = 0) { conversationRepository.refreshConversation("cp-fresh", any()) }
    }

    @Test
    fun aHandedOffNewChatKeepsWhatItsFirstTurnWasSentWith() = runTest(testDispatcher) {
        val sent = ModelParameters.DEFAULT.copy(temperature = 0.3f)
        fixture.selectionHandoff.put("cp-handoff", ModelChoice.Raw("openAI", "gpt-4.1"), modelParameters = sent)
        coEvery { conversationRepository.getConversation("cp-handoff", any()) } returns
            Result.Success(listed("cp-handoff").copy(temperature = 0.8))

        val vm = open("cp-handoff")
        advanceUntilIdle()

        assertEquals(0.3f, vm.uiState.value.modelParameters.temperature)
        coVerify(exactly = 0) { conversationRepository.refreshConversation("cp-handoff", any()) }
    }

    @Test
    fun aHandedOffSpecChatKeepsTheToolsAddedOnTheLanding() = runTest(testDispatcher) {
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(ModelSpec(name = "search", preset = Preset(endpoint = "openAI", model = "gpt-4.1"), webSearch = true)),
            ),
        )
        fixture.selectionHandoff.put(
            "cp-spec-handoff",
            ModelChoice.Spec("search", "openAI", "gpt-4.1"),
            specTools = SpecTools("search", added = setOf(ToolConstants.FILE_SEARCH)),
        )
        coEvery { conversationRepository.getConversation("cp-spec-handoff", any()) } returns
            Result.Success(listed("cp-spec-handoff").copy(spec = "search"))

        val vm = open("cp-spec-handoff")
        advanceUntilIdle()

        assertEquals(setOf(ToolConstants.WEB_SEARCH, ToolConstants.FILE_SEARCH), vm.uiState.value.effectiveEnabledTools)
    }

    @Test
    fun aReopenedSpecChatStartsFromTheSpecsToolsAndKeepsTheUsersToggles() = runTest(testDispatcher) {
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(list = listOf(ModelSpec(name = "plain", preset = Preset(endpoint = "openAI", model = "gpt-4.1")))),
        )
        // The stored web_search was what the spec chat sent, not the user's own toggle.
        coEvery { conversationRepository.getConversation("cp-spec-reopen", any()) } returns
            Result.Success(listed("cp-spec-reopen").copy(spec = "plain", webSearch = true, temperature = 0.2))

        val vm = open("cp-spec-reopen")
        advanceUntilIdle()

        assertEquals("plain", vm.uiState.value.selectedSpec)
        assertEquals(0.2f, vm.uiState.value.modelParameters.temperature)
        assertEquals(false, vm.uiState.value.modelParameters.webSearch)
        assertEquals(emptySet<String>(), vm.uiState.value.effectiveEnabledTools)
    }

    @Test
    fun aReopenedSpecChatHasTheToolsTheUserTurnedOffStillOff() = runTest(testDispatcher) {
        every { fixture.configRepository.detectedBackend } returns
            MutableStateFlow(DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL))
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(
                    ModelSpec(
                        name = "search",
                        preset = Preset(endpoint = "openAI", model = "gpt-4.1"),
                        webSearch = true,
                        executeCode = true,
                    ),
                ),
            ),
        )
        coEvery { conversationRepository.getConversation("cp-spec-tools", any()) } returns
            Result.Success(listed("cp-spec-tools").copy(spec = "search"))
        // The user turned web search off in this chat; code stayed on.
        coEvery { fixture.conversationWebSearchStore.specTools("cp-spec-tools") } returns
            SpecChatTools("search", tools = setOf(ToolConstants.CODE_INTERPRETER))

        val vm = open("cp-spec-tools")
        advanceUntilIdle()

        assertEquals(setOf(ToolConstants.CODE_INTERPRETER), vm.uiState.value.effectiveEnabledTools)

        vm.toggleTool(ToolConstants.CODE_INTERPRETER)
        advanceUntilIdle()

        coVerify { fixture.conversationWebSearchStore.setSpecTools("cp-spec-tools", SpecChatTools("search")) }
    }

    @Test
    fun aReopenedSpecChatKeepsTheArtifactStylePickedInIt() = runTest(testDispatcher) {
        every { fixture.configRepository.detectedBackend } returns
            MutableStateFlow(DetectedBackend("0.8.9", BackendBuildClass.OFFICIAL))
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(
                    ModelSpec(
                        name = "styled",
                        preset = Preset(endpoint = "openAI", model = "gpt-4.1"),
                        artifacts = JsonPrimitive("shadcnui"),
                    ),
                ),
            ),
        )
        coEvery { conversationRepository.getConversation("cp-spec-style", any()) } returns
            Result.Success(listed("cp-spec-style").copy(spec = "styled"))
        coEvery { fixture.conversationWebSearchStore.specTools("cp-spec-style") } returns
            SpecChatTools("styled", tools = setOf(ToolConstants.ARTIFACTS), artifactsMode = ArtifactsMode.CUSTOM)

        val vm = open("cp-spec-style")
        advanceUntilIdle()
        assertEquals(ArtifactsMode.CUSTOM, vm.uiState.value.selection.effectiveArtifactsMode)

        vm.setArtifactsMode(ArtifactsMode.DEFAULT)
        advanceUntilIdle()

        coVerify {
            fixture.conversationWebSearchStore.setSpecTools(
                "cp-spec-style",
                SpecChatTools("styled", tools = setOf(ToolConstants.ARTIFACTS), artifactsMode = ArtifactsMode.DEFAULT),
            )
        }
        coVerify(exactly = 0) { fixture.settingsDataStore.setArtifactsMode(any()) }
    }

    @Test
    fun toolsStoredUnderAnotherSpecAreNotRestored() = runTest(testDispatcher) {
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(ModelSpec(name = "search", preset = Preset(endpoint = "openAI", model = "gpt-4.1"), webSearch = true)),
            ),
        )
        coEvery { conversationRepository.getConversation("cp-spec-other", any()) } returns
            Result.Success(listed("cp-spec-other").copy(spec = "search"))
        coEvery { fixture.conversationWebSearchStore.specTools("cp-spec-other") } returns
            SpecChatTools("plain", tools = setOf(ToolConstants.FILE_SEARCH))

        val vm = open("cp-spec-other")
        advanceUntilIdle()

        assertEquals(setOf(ToolConstants.WEB_SEARCH), vm.uiState.value.effectiveEnabledTools)
    }

    @Test
    fun aConversationThatStoredNothingOpensOnTheDefaults() = runTest(testDispatcher) {
        coEvery { conversationRepository.getConversation("cp-none", any()) } returns Result.Success(listed("cp-none"))
        coEvery { conversationRepository.refreshConversation("cp-none", any()) } returns Result.Success(listed("cp-none"))

        val vm = open("cp-none")
        advanceUntilIdle()

        assertEquals(ModelParameters.DEFAULT, vm.uiState.value.modelParameters)
        assertNull(vm.uiState.value.selectedSpec)
    }

    @Test
    fun theNextNewChatStartsFromTheCarriedSpecsPresetNotTheLastTweak() = runTest(testDispatcher) {
        every { fixture.configRepository.availableModels } returns MutableStateFlow(mapOf("openAI" to listOf("gpt-4.1")))
        every { fixture.configRepository.endpointConfigs } returns MutableStateFlow(mapOf("openAI" to EndpointConfig()))
        startupConfig.value = StartupConfig(
            modelSpecs = ModelSpecs(
                list = listOf(
                    ModelSpec(name = "deep", preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9)),
                ),
            ),
            interfaceConfig = InterfaceConfig(modelSelect = false),
        )
        val vm = fixture.build(defaultDispatcher = testDispatcher)
        advanceUntilIdle()
        assertEquals("deep", vm.uiState.value.selectedSpec)
        assertEquals(0.9f, vm.uiState.value.modelParameters.temperature)

        vm.updateModelParameters(vm.uiState.value.modelParameters.copy(temperature = 0.1f))
        vm.onPendingNavigationHandled()
        advanceUntilIdle()

        assertEquals("deep", vm.uiState.value.selectedSpec)
        assertEquals(0.9f, vm.uiState.value.modelParameters.temperature)
    }
}
