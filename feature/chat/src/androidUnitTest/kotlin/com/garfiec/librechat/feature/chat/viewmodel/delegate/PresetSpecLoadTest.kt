package com.garfiec.librechat.feature.chat.viewmodel.delegate

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.PresetRepository
import com.garfiec.librechat.core.data.repository.PromptRepository
import com.garfiec.librechat.core.model.Preset
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.ui.components.ModelParameters
import com.garfiec.librechat.feature.chat.model.PresetDisplayData
import com.garfiec.librechat.feature.chat.util.SpecTools
import com.garfiec.librechat.feature.chat.viewmodel.ChatStateHandle
import com.garfiec.librechat.feature.chat.viewmodel.ChatUiState
import com.garfiec.librechat.feature.chat.viewmodel.ModelChoice
import com.garfiec.librechat.feature.chat.viewmodel.ModelSelectionState
import com.garfiec.librechat.feature.chat.viewmodel.PresetPromptHandle
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** A preset's stored spec is kept only while the server offers it on the pair the preset opens on. */
class PresetSpecLoadTest {

    private val fast = ModelSpec(name = "fast", preset = Preset(endpoint = "openAI", model = "gpt-4.1"))

    private fun TestScope.loadPreset(
        preset: Preset,
        specs: ModelSpecs?,
        state: ModelSelectionState = ModelSelectionState(choice = ModelChoice.Raw("anthropic", "claude-3")),
    ): ModelSelectionState {
        val presetRepository = mockk<PresetRepository>()
        coEvery { presetRepository.getAll() } returns Result.Success(listOf(preset))
        val flow = MutableStateFlow(ChatUiState(selection = state.copy(modelSpecs = specs)))
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val delegate = PresetPromptDelegate(
            handle = PresetPromptHandle(ChatStateHandle(flow, scope), persistDraft = {}),
            presetRepository = presetRepository,
            promptRepository = mockk<PromptRepository>(relaxed = true),
        )
        delegate.loadPresets()
        advanceUntilIdle()
        delegate.loadPreset(PresetDisplayData(presetId = preset.presetId, title = "p", endpointLabel = null, model = null))
        return flow.value.selection
    }

    @Test
    fun `a preset naming only a spec opens on the spec's pair`() = runTest {
        val selection = loadPreset(Preset(presetId = "p1", spec = "fast"), ModelSpecs(list = listOf(fast)))

        assertThat(selection.selectedEndpoint).isEqualTo("openAI")
        assertThat(selection.selectedModel).isEqualTo("gpt-4.1")
        assertThat(selection.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun `a spec the server moved to another model on its endpoint is kept on the preset's own pair`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = "openAI", model = "gpt-4o", spec = "fast")

        val selection = loadPreset(preset, ModelSpecs(list = listOf(fast)))

        assertThat(selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4o"))
    }

    @Test
    fun `under enforce a spec moved to another model opens on the spec's pair`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = "openAI", model = "gpt-4o", spec = "fast")

        val selection = loadPreset(preset, ModelSpecs(list = listOf(fast), enforce = true))

        assertThat(selection.choice).isEqualTo(ModelChoice.Spec("fast", "openAI", "gpt-4.1"))
    }

    @Test
    fun `a spec the server does not serve is kept, since it may be hidden`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = "openAI", model = "gpt-4.1", spec = "fast")

        val selection = loadPreset(preset, ModelSpecs(list = emptyList()))

        assertThat(selection.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun `a spec the server moved to another endpoint is dropped`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = "azureOpenAI", model = "gpt-4.1", spec = "fast")

        val selection = loadPreset(preset, ModelSpecs(list = listOf(fast)))

        assertThat(selection.choice).isEqualTo(ModelChoice.Raw("azureOpenAI", "gpt-4.1"))
    }

    @Test
    fun `before the spec config loads the stored spec is kept unchecked`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = "openAI", model = "gpt-4o", spec = "fast")

        val selection = loadPreset(preset, specs = null)

        assertThat(selection.selectedSpec).isEqualTo("fast")
    }

    @Test
    fun `before the spec config loads a spec with no model to pair it with is raw`() = runTest {
        val selection = loadPreset(
            Preset(presetId = "p1", spec = "fast"),
            specs = null,
            state = ModelSelectionState(choice = ModelChoice.Raw(EndpointConstants.AGENTS, null)),
        )

        assertThat(selection.choice).isEqualTo(ModelChoice.Raw(EndpointConstants.AGENTS, null))
    }

    @Test
    fun `a web agent preset opens on its agent, not the current model`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = EndpointConstants.AGENTS, agentId = "agent_a")

        val selection = loadPreset(preset, specs = null)

        assertThat(selection.choice).isEqualTo(ModelChoice.Raw(EndpointConstants.AGENTS, "agent_a"))
    }

    @Test
    fun `an agent preset opens on its agent_id over the model it carries`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = EndpointConstants.AGENTS, agentId = "agent_a", model = "gpt-4o")

        val selection = loadPreset(preset, specs = null)

        assertThat(selection.choice).isEqualTo(ModelChoice.Raw(EndpointConstants.AGENTS, "agent_a"))
    }

    @Test
    fun `an agent preset saved by older builds, with the agent in model, still opens it`() = runTest {
        val preset = Preset(presetId = "p1", endpoint = EndpointConstants.AGENTS, model = "agent_a")

        val selection = loadPreset(preset, specs = null)

        assertThat(selection.choice).isEqualTo(ModelChoice.Raw(EndpointConstants.AGENTS, "agent_a"))
    }

    @Test
    fun `a preset opening another spec drops the tools added on the first`() = runTest {
        val other = ModelSpec(name = "other", preset = Preset(endpoint = "openAI", model = "gpt-4o"))

        val selection = loadPreset(
            Preset(presetId = "p1", spec = "other"),
            ModelSpecs(list = listOf(fast, other)),
            state = ModelSelectionState(
                choice = ModelChoice.Spec("fast", "openAI", "gpt-4.1"),
                specTools = SpecTools("fast", added = setOf("file_search")),
            ),
        )

        assertThat(selection.selectedSpec).isEqualTo("other")
        assertThat(selection.specTools).isNull()
    }

    @Test
    fun `a preset keeping the spec keeps the tools added on it`() = runTest {
        val added = SpecTools("fast", added = setOf("file_search"))

        val selection = loadPreset(
            Preset(presetId = "p1", temperature = 0.4),
            ModelSpecs(list = listOf(fast)),
            state = ModelSelectionState(choice = ModelChoice.Spec("fast", "openAI", "gpt-4.1"), specTools = added),
        )

        assertThat(selection.specTools).isEqualTo(added)
    }

    @Test
    fun `a preset carrying only parameters keeps the selected spec`() = runTest {
        val spec = ModelChoice.Spec("fast", "openAI", "gpt-4.1")

        val selection = loadPreset(
            Preset(presetId = "p1"),
            ModelSpecs(list = listOf(fast), enforce = true),
            state = ModelSelectionState(choice = spec),
        )

        assertThat(selection.choice).isEqualTo(spec)
    }

    @Test
    fun `a preset over an active spec replaces the spec's parameters`() = runTest {
        val deep = ModelSpec(
            name = "deep",
            preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9, topPSnake = 0.5),
        )
        val spec = ModelChoice.Spec("deep", "openAI", "gpt-4.1")

        val selection = loadPreset(
            Preset(presetId = "p1", endpoint = "openAI", model = "gpt-4o", temperature = 0.2),
            ModelSpecs(list = listOf(deep)),
            state = ModelSelectionState(choice = spec, modelParameters = ModelParameters.DEFAULT.copy(temperature = 0.9f, topP = 0.5f)),
        )

        assertThat(selection.modelParameters).isEqualTo(ModelParameters.DEFAULT.copy(temperature = 0.2f))
    }

    @Test
    fun `a preset opening a spec layers its own values over the spec's preset`() = runTest {
        val deep = ModelSpec(
            name = "deep",
            preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9, reasoningEffort = "high"),
        )

        val selection = loadPreset(
            Preset(presetId = "p1", spec = "deep", temperature = 0.2, verbosity = "low"),
            ModelSpecs(list = listOf(deep)),
        )

        assertThat(selection.selectedSpec).isEqualTo("deep")
        assertThat(selection.modelParameters).isEqualTo(
            ModelParameters.DEFAULT.copy(
                temperature = 0.2f,
                dynamicValues = mapOf("reasoning_effort" to "high", "verbosity" to "low"),
            ),
        )
    }

    @Test
    fun `under enforce a parameter-only preset keeps the spec's parameters`() = runTest {
        val deep = ModelSpec(name = "deep", preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9))
        val shown = ModelParameters.DEFAULT.copy(temperature = 0.9f, webSearch = true)

        val selection = loadPreset(
            Preset(presetId = "p1", temperature = 0.2, topPSnake = 0.3),
            ModelSpecs(list = listOf(deep), enforce = true),
            state = ModelSelectionState(choice = ModelChoice.Spec("deep", "openAI", "gpt-4.1"), modelParameters = shown),
        )

        assertThat(selection.selectedSpec).isEqualTo("deep")
        assertThat(selection.modelParameters).isEqualTo(shown)
    }

    @Test
    fun `under enforce a preset naming a spec opens on that spec's parameters alone`() = runTest {
        val deep = ModelSpec(
            name = "deep",
            preset = Preset(endpoint = "openAI", model = "gpt-4.1", temperature = 0.9, reasoningEffort = "high"),
        )
        val quick = ModelSpec(name = "quick", preset = Preset(endpoint = "openAI", model = "gpt-4o", temperature = 0.2))

        val selection = loadPreset(
            Preset(presetId = "p1", spec = "deep", temperature = 0.2, verbosity = "low"),
            ModelSpecs(list = listOf(deep, quick), enforce = true),
            state = ModelSelectionState(choice = ModelChoice.Spec("quick", "openAI", "gpt-4o")),
        )

        assertThat(selection.selectedSpec).isEqualTo("deep")
        assertThat(selection.modelParameters).isEqualTo(
            ModelParameters.DEFAULT.copy(temperature = 0.9f, dynamicValues = mapOf("reasoning_effort" to "high")),
        )
    }

    @Test
    fun `under enforce a preset that leaves the spec loads its own values`() = runTest {
        val selection = loadPreset(
            Preset(presetId = "p1", endpoint = "openAI", model = "gpt-4o", temperature = 0.2),
            ModelSpecs(list = listOf(fast), enforce = true),
            state = ModelSelectionState(choice = ModelChoice.Spec("fast", "openAI", "gpt-4.1")),
        )

        assertThat(selection.selectedSpec).isNull()
        assertThat(selection.modelParameters.temperature).isEqualTo(0.2f)
    }

    @Test
    fun `loading the presets publishes the one pinned as default`() = runTest {
        val pinned = Preset(presetId = "p2", defaultPreset = true, endpoint = "openAI", model = "gpt-4o")
        val presetRepository = mockk<PresetRepository>()
        coEvery { presetRepository.getAll() } returns Result.Success(listOf(Preset(presetId = "p1"), pinned))
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val delegate = PresetPromptDelegate(
            handle = PresetPromptHandle(ChatStateHandle(MutableStateFlow(ChatUiState()), scope), persistDraft = {}),
            presetRepository = presetRepository,
            promptRepository = mockk<PromptRepository>(relaxed = true),
        )

        delegate.loadPresets()
        advanceUntilIdle()

        assertThat(delegate.pinnedPreset.value).isEqualTo(pinned)
    }
}
