package com.garfiec.librechat.feature.agents.viewmodel.delegate

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.model.A2aAgentOption
import com.garfiec.librechat.core.model.A2aAgentSummary
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorStateHandle
import com.garfiec.librechat.feature.agents.viewmodel.AgentEditorUiState
import com.garfiec.librechat.feature.agents.viewmodel.RemoteAgentSummary
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentRuntimeDelegateTest {

    private val repository = mockk<AgentRepository>()
    private val flow = MutableStateFlow(
        AgentEditorUiState(
            isRemoteRuntimeSupported = true,
            endpointConfigs = mapOf("agents" to EndpointConfig(a2aAgents = listOf(A2aAgentOption("travel", "Travel desk")))),
        ),
    )

    @Test
    fun `a pick is described, a failed read can be retried, and going back drops it`() = runTest(UnconfinedTestDispatcher()) {
        coEvery { repository.getA2aAgent("travel") } returns Result.Error(IllegalStateException())
        val delegate = AgentRuntimeDelegate(AgentEditorStateHandle(flow, backgroundScope), repository)
        delegate.start()
        assertThat(flow.value.remoteSummary).isNull()

        delegate.onRuntimeSelected("travel")
        assertThat(flow.value.remoteSummary).isEqualTo(RemoteAgentSummary.Failed)

        coEvery { repository.getA2aAgent("travel") } returns
            Result.Success(A2aAgentSummary(name = "Travel", host = "travel.example.com"))
        delegate.retrySummary()
        assertThat(flow.value.remoteSummary).isEqualTo(RemoteAgentSummary.Loaded("Travel", null, "travel.example.com"))

        delegate.onRuntimeSelected(null)
        assertThat(flow.value.runtimeBinding).isNull()
        assertThat(flow.value.remoteSummary).isNull()
        coVerify(exactly = 2) { repository.getA2aAgent(any()) }
    }
}
