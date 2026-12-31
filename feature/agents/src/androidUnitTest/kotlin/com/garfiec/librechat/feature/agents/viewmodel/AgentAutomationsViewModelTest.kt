package com.garfiec.librechat.feature.agents.viewmodel

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentAutomationsViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val events = mockk<EventAutomationRepository>()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun counts_only_this_agents_and_only_what_the_server_offers() = runTest(dispatcher) {
        coEvery { events.list() } returns
            Result.Success(EventSubscriptionsResponse(listOf("a1", "a2", "a1").mapIndexed { i, agent -> automation("e$i", agent) }))

        // The strict schedules mock would fail the test if it were asked.
        assertThat(viewModel(enabled = true).uiState.value).isEqualTo(AgentAutomationsUiState(offersEvents = true, events = 2))
        assertThat(viewModel(enabled = false).uiState.value).isEqualTo(AgentAutomationsUiState())
    }

    private fun automation(id: String, agentId: String) = EventSubscription(
        id = id, connection = "c1", agentId = agentId, events = emptyList(), prompt = "", actors = "write", enabled = true, revision = 1,
    )

    private fun viewModel(enabled: Boolean) = AgentAutomationsViewModel(
        scheduleRepository = mockk<ScheduleRepository>(),
        eventRepository = events,
        configRepository = mockk<ConfigRepository> {
            every { startupConfig } returns MutableStateFlow(StartupConfig(agentEventsEnabled = enabled))
        },
        roleRepository = mockk<RoleRepository> {
            every { userPermissions } returns
                MutableStateFlow(UserRolePermissions("user", permissions = mapOf("AGENT_EVENTS" to mapOf("USE" to true))))
        },
        agentId = "a1",
    )
}
