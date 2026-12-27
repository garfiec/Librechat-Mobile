package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.config.ModelSpec
import com.garfiec.librechat.core.model.config.ModelSpecs
import com.garfiec.librechat.core.model.response.EndpointFileConfig
import com.garfiec.librechat.core.model.response.FileUploadConfig
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** [ChatUiState.fileConfigEndpoint], the [ChatUiState.fileUploadEnabled] gate built on it, and the vision gate. */
class ChatUiStateFileConfigTest {

    private fun state(
        config: FileUploadConfig?,
        endpoint: String,
        agentProvider: String? = null,
        providerScoped: Boolean = true,
        defaultCoversAll: Boolean = false,
    ) = ChatUiState(
        selection = ModelSelectionState(choice = ModelChoice.Raw(endpoint, null), selectedAgentProvider = agentProvider),
        account = AccountConfigState(fileUploadConfig = config),
        gates = FeatureGatesState(
            providerScopedUploadsSupported = providerScoped,
            defaultFileLimitsCoverAll = defaultCoversAll,
        ),
    )

    private val defaultDisabled = FileUploadConfig(
        endpoints = mapOf("default" to EndpointFileConfig(disabled = true)),
    )

    @Test
    fun `a saved agent resolves under its provider`() {
        assertThat(state(null, EndpointConstants.AGENTS, agentProvider = "openAI").fileConfigEndpoint)
            .isEqualTo("openAI")
        assertThat(state(null, EndpointConstants.AGENTS).fileConfigEndpoint).isEqualTo(EndpointConstants.AGENTS)
        // A provider left over from an agent the selection has moved off is ignored.
        assertThat(state(null, "google", agentProvider = "openAI").fileConfigEndpoint).isEqualTo("google")
    }

    @Test
    fun `a server before provider-scoped validation resolves a saved agent as agents`() {
        val pre = state(defaultDisabled, EndpointConstants.AGENTS, agentProvider = "openAI", providerScoped = false)
        assertThat(pre.fileConfigEndpoint).isEqualTo(EndpointConstants.AGENTS)
        assertThat(pre.fileUploadEnabled).isTrue()
    }

    @Test
    fun `default disabled hides attach for an endpoint without its own entry`() {
        assertThat(state(defaultDisabled, "openAI").fileUploadEnabled).isFalse()
        assertThat(state(defaultDisabled, EndpointConstants.AGENTS, agentProvider = "google").fileUploadEnabled)
            .isFalse()
    }

    @Test
    fun `default disabled leaves base-entry endpoints enabled`() {
        assertThat(state(defaultDisabled, EndpointConstants.AGENTS).fileUploadEnabled).isTrue()
        assertThat(state(defaultDisabled, "anthropic").fileUploadEnabled).isTrue()
    }

    @Test
    fun `default disabled hides attach everywhere once the default covers every endpoint`() {
        for (endpoint in listOf(EndpointConstants.AGENTS, "anthropic", "groq")) {
            assertThat(state(defaultDisabled, endpoint, defaultCoversAll = true).fileUploadEnabled).isFalse()
        }
    }

    @Test
    fun `an endpoint's own flag beats default`() {
        val config = FileUploadConfig(
            endpoints = mapOf(
                "default" to EndpointFileConfig(disabled = true),
                "openAI" to EndpointFileConfig(disabled = false),
                "agents" to EndpointFileConfig(disabled = true),
            ),
        )
        assertThat(state(config, "openAI").fileUploadEnabled).isTrue()
        assertThat(state(config, EndpointConstants.AGENTS).fileUploadEnabled).isFalse()
    }

    @Test
    fun `no config fails open`() {
        assertThat(state(null, "openAI").fileUploadEnabled).isTrue()
    }

    private fun visionState(
        specVision: Boolean? = null,
        endpointVision: Boolean? = null,
        endpoint: String = "groq",
        agentTextOnly: Boolean = false,
    ) = ChatUiState(
        selection = ModelSelectionState(
            choice = if (specVision != null) ModelChoice.Spec("s", endpoint, "m") else ModelChoice.Raw(endpoint, "m"),
            modelSpecs = ModelSpecs(list = listOf(ModelSpec(name = "s", vision = specVision))),
            endpointConfigs = mapOf(endpoint to EndpointConfig(vision = endpointVision)),
            selectedAgentTextOnly = agentTextOnly,
        ),
    )

    @Test
    fun `a model declared without vision drops Camera and Photos`() {
        assertThat(visionState(specVision = false).chatInputGates.imageAttachEnabled).isFalse()
        assertThat(visionState(endpointVision = false).chatInputGates.imageAttachEnabled).isFalse()
        assertThat(visionState().chatInputGates.imageAttachEnabled).isTrue()
    }

    @Test
    fun `a spec's vision outranks its endpoint's`() {
        assertThat(visionState(specVision = true, endpointVision = false).modelDeclaresNoVision).isFalse()
    }

    @Test
    fun `a text-only agent keeps the attach tiles and notes its pictures`() {
        val agent = visionState(endpoint = EndpointConstants.AGENTS, agentTextOnly = true)
        assertThat(agent.chatInputGates.imageAttachEnabled).isTrue()
        assertThat(agent.imagesReplacedByNote).isTrue()
        // A flag left over from an agent the selection has moved off is ignored.
        assertThat(visionState(agentTextOnly = true).imagesReplacedByNote).isFalse()
    }
}
