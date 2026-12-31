package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventGroup
import com.garfiec.librechat.core.model.events.EventManualBlock
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventRunReceipt
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.events.EventSuspension
import com.garfiec.librechat.core.model.events.EventTestResult
import com.garfiec.librechat.core.model.events.manualBlock
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.schedule.RunGrantTools
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentOffer
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventAutomationsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = mockk<EventAutomationRepository>()
    private val agentRepository = mockk<AgentRepository>()
    private val projectRepository = mockk<ProjectRepository>()
    private val configRepository = mockk<ConfigRepository>()
    private val roleRepository = mockk<RoleRepository>()
    private val setupRepository = mockk<EventSetupRepository>()
    private val automation = EventSubscription(
        id = "e1",
        connection = "c1",
        agentId = "a1",
        events = listOf("github.issues.opened"),
        actors = "write",
        enabled = true,
        revision = 3,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        listed(automation)
        coEvery { setupRepository.access() } returns Result.Success(EventSetupAccess(use = true))
        coEvery { repository.connections() } returns Result.Success(listOf(EventConnection("c1", "github", "acme")))
        coEvery { repository.grantStates() } returns Result.Success(mapOf("e1" to "active"))
        coEvery { agentRepository.getAgents(any()) } returns Result.Success(listOf(Agent(id = "a1", name = "Triage")))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun a_server_or_role_without_events_asks_for_nothing() = runTest(dispatcher) {
        assertThat(viewModel(enabledOnServer = null).uiState.value.usable).isFalse()
        assertThat(viewModel(role = mapOf("USE" to false)).uiState.value.usable).isFalse()
        // An older server's role never names the permission.
        assertThat(viewModel(role = emptyMap()).uiState.value.usable).isFalse()
        val clustered = viewModel(clustered = "clustered").uiState.value
        assertThat(clustered.usable).isFalse()
        assertThat(clustered.notOffered).isTrue()

        coVerify(exactly = 0) { repository.list() }
    }

    @Test
    fun a_row_names_its_source_and_agent() = runTest(dispatcher) {
        val row = viewModel().uiState.value.rows.single()

        assertThat(row.connection?.account).isEqualTo("acme")
        assertThat(row.agentName).isEqualTo("Triage")
        assertThat(row.attention).isNull()
    }

    @Test
    fun connections_that_could_not_be_read_do_not_read_as_gone() = runTest(dispatcher) {
        coEvery { repository.connections() } returns Result.Error(message = "boom")
        assertThat(viewModel().uiState.value.rows.single().attention).isNull()

        coEvery { repository.connections() } returns Result.Success(emptyList())
        assertThat(viewModel().uiState.value.rows.single().attention).isEqualTo(EventAttention.CONNECTION_GONE)
    }

    @Test
    fun a_failed_list_keeps_what_was_shown_and_a_clustered_refusal_hides_events() = runTest(dispatcher) {
        val vm = viewModel()
        coEvery { repository.list() } returns refusal(500, "subscription_unavailable")
        vm.refresh()
        assertThat(vm.uiState.value.loadFailed).isTrue()
        assertThat(vm.uiState.value.rows).hasSize(1)

        coEvery { repository.list() } returns refusal(501, "AGENT_EVENTS_NOT_SUPPORTED")
        vm.refresh()
        assertThat(vm.uiState.value.usable).isFalse()
        assertThat(vm.uiState.value.notOffered).isTrue()
    }

    @Test
    fun turning_one_off_while_another_saves_does_both() = runTest(dispatcher) {
        val other = automation.copy(id = "e2")
        listed(automation, other)
        val answer = CompletableDeferred<Result<EventSubscription>>()
        coEvery { repository.setEnabled(automation, false) } coAnswers { answer.await() }
        coEvery { repository.setEnabled(other, false) } returns Result.Success(other.copy(enabled = false))
        val vm = viewModel()

        vm.setEnabled(automation, false)
        vm.setEnabled(other, false)

        coVerify { repository.setEnabled(other, false) }
        assertThat(vm.uiState.value.busyIds).containsExactly("e1")
        answer.complete(Result.Success(automation.copy(enabled = false)))
        assertThat(vm.uiState.value.busyIds).isEmpty()
    }

    @Test
    fun a_conflict_says_so_and_shows_the_current_automation() = runTest(dispatcher) {
        val vm = viewModel()
        coEvery { repository.setEnabled(automation, false) } returns refusal(409, "subscription_conflict")
        listed(automation.copy(revision = 4, prompt = "New"))

        vm.setEnabled(automation, false)

        assertThat(vm.uiState.value.notice).isEqualTo(EventAutomationsNotice.CONFLICT)
        assertThat(vm.uiState.value.rows.single().automation.revision).isEqualTo(4)
        assertThat(vm.uiState.value.busyIds).isEmpty()
    }

    @Test
    fun a_viewer_without_create_can_delete_but_not_turn_off() = runTest(dispatcher) {
        coEvery { repository.delete("e1") } returns Result.Success(Unit)
        val vm = viewModel(role = mapOf("USE" to true, "CREATE" to false))

        vm.setEnabled(automation, false)
        vm.delete(automation)

        coVerify(exactly = 0) { repository.setEnabled(any(), any()) }
        assertThat(vm.uiState.value.notice).isEqualTo(EventAutomationsNotice.DELETED)
    }

    @Test
    fun tool_access_starts_with_nothing_ticked() = runTest(dispatcher) {
        coEvery { repository.grant("e1") } returns Result.Success(
            ScheduleMcpConsentView(
                tools = RunGrantTools(offered = listOf("execute_code")),
                offer = ScheduleMcpConsentOffer(digest = "d", maxLifetimeHours = 168, everything = true),
            ),
        )
        val vm = viewModel()

        vm.openGrant(automation, "An issue is opened")

        val sheet = vm.uiState.value.consent!!
        assertThat(sheet.choice?.allowsSomething).isFalse()
        assertThat(sheet.canSubmitConfirm).isFalse()
        assertThat(sheet.hoursShown).isEqualTo("168")
    }

    @Test
    fun one_automations_page_reads_its_runs_and_links_to_the_web() = runTest(dispatcher) {
        coEvery { repository.runs("e1") } returns Result.Success(listOf(EventRun("k", "success")))
        coEvery { repository.grant("e1") } returns Result.Success(ScheduleMcpConsentView(state = "active"))

        val state = viewModel(automationId = "e1").uiState.value

        assertThat(state.runs).hasSize(1)
        assertThat(state.grant?.state).isEqualTo("active")
        assertThat(state.webUrl).isEqualTo("https://chat.example.com/workspace/automations/activity?subscription=e1")
    }

    @Test
    fun a_test_closed_or_moved_on_while_it_was_read_is_dropped() = runTest(dispatcher) {
        val first = CompletableDeferred<Result<EventTestResult>>()
        coEvery { repository.test("e1", "github.issues.opened") } coAnswers { first.await() }
        coEvery { repository.test("e1", "github.issues.labeled") } returns Result.Success(EventTestResult(input = "second"))
        val vm = viewModel()

        vm.openTest(automation)
        vm.test(automation, "github.issues.labeled")
        first.complete(Result.Success(EventTestResult(input = "first")))
        assertThat(vm.uiState.value.test?.result?.input).isEqualTo("second")

        vm.closeTest()
        assertThat(vm.uiState.value.test).isNull()
    }

    @Test
    fun a_run_by_hand_waits_for_its_chat() = runTest(dispatcher) {
        coEvery { repository.run(automation) } returns Result.Success("k")
        coEvery { repository.runReceipt("e1", "k") } returnsMany listOf(
            Result.Success(EventRunReceipt()),
            Result.Success(EventRunReceipt(EventRunReceipt.ADMITTED, "chat")),
        )
        val vm = viewModel()

        vm.runNow(automation)
        assertThat(vm.uiState.value.manualRun?.isWaiting).isTrue()
        advanceUntilIdle()

        assertThat(vm.uiState.value.manualRun?.chatId).isEqualTo("chat")
    }

    @Test
    fun a_run_by_hand_that_got_no_answer_may_have_started() = runTest(dispatcher) {
        coEvery { repository.run(automation) } returns Result.Error(message = "timeout")
        val vm = viewModel()
        vm.runNow(automation)
        assertThat(vm.uiState.value.manualRun?.status).isEqualTo(EventManualRun.UNCONFIRMED)

        coEvery { repository.run(automation) } returns refusal(409, "subscription_conflict")
        vm.runNow(automation)
        assertThat(vm.uiState.value.manualRun).isNull()
        assertThat(vm.uiState.value.notice).isEqualTo(EventAutomationsNotice.CONFLICT)
    }

    @Test
    fun what_can_be_run_by_hand() {
        assertThat(automation.manualBlock("active")).isNull()
        assertThat(automation.manualBlock("missing")).isEqualTo(EventManualBlock.TOOLS)
        assertThat(automation.copy(enabled = false).manualBlock("active")).isEqualTo(EventManualBlock.OFF)
        assertThat(automation.copy(group = EventGroup(by = "event")).manualBlock("active")).isNull()
        assertThat(automation.copy(group = EventGroup(by = "item")).manualBlock("active")).isEqualTo(EventManualBlock.GROUPED)
        assertThat(automation.copy(prompt = "Look at {{ issue.number }}").manualBlock("active")).isEqualTo(EventManualBlock.FIELDS)
    }

    @Test
    fun an_agent_without_tools_has_nothing_to_allow() {
        val none = ScheduleMcpConsentView(state = "missing")
        assertThat(none.shownState).isEqualTo("unsupported")
        assertThat(none.copy(tools = RunGrantTools(offered = listOf("execute_code"))).shownState).isEqualTo("missing")
        assertThat(none.copy(state = "active").shownState).isEqualTo("active")
    }

    @Test
    fun what_needs_the_owner() {
        fun attention(subject: EventSubscription, grant: String? = "active", decided: List<String>? = null) =
            subject.attention(connected = setOf("c1"), decided = decided, grantState = grant)

        assertThat(attention(automation)).isNull()
        assertThat(attention(automation, grant = null)).isNull()
        // An agent with nothing to allow.
        assertThat(attention(automation, grant = "unsupported")).isNull()
        assertThat(attention(automation, grant = "missing")).isEqualTo(EventAttention.TOOLS_NOT_ALLOWED)
        assertThat(attention(automation, grant = "revoked")).isEqualTo(EventAttention.TOOLS_NOT_ALLOWED)
        assertThat(attention(automation, grant = "expired")).isEqualTo(EventAttention.TOOLS_EXPIRED)
        assertThat(attention(automation, grant = "changed")).isEqualTo(EventAttention.TOOLS_CHANGED)
        assertThat(attention(automation, decided = listOf("any"))).isEqualTo(EventAttention.ACTORS_UNDECIDED)
        assertThat(attention(automation.copy(connection = "c2"))).isEqualTo(EventAttention.CONNECTION_GONE)
        // Turned off by the user: nothing runs, so nothing is missing.
        assertThat(attention(automation.copy(enabled = false), grant = "missing")).isNull()
        val failed = automation.copy(enabled = false, suspended = EventSuspension(reason = "failures", failures = 5))
        assertThat(attention(failed)).isEqualTo(EventAttention.FAILURES)
    }

    private fun listed(vararg automations: EventSubscription) {
        coEvery { repository.list() } returns Result.Success(EventSubscriptionsResponse(automations.toList()))
    }

    private fun refusal(status: Int, code: String) =
        Result.Error(ApiException(status, code, body = """{"code":"$code"}"""), code)

    private fun viewModel(
        enabledOnServer: Boolean? = true,
        role: Map<String, Boolean> = mapOf("USE" to true, "CREATE" to true),
        clustered: String? = null,
        automationId: String? = null,
    ): EventAutomationsViewModel {
        every { configRepository.startupConfig } returns
            MutableStateFlow(StartupConfig(agentEventsEnabled = enabledOnServer, automationsUnavailable = clustered))
        every { configRepository.serverUrl } returns flowOf("https://chat.example.com/")
        every { roleRepository.userPermissions } returns
            MutableStateFlow(UserRolePermissions("user", permissions = mapOf("AGENT_EVENTS" to role)))
        return EventAutomationsViewModel(
            repository, agentRepository, projectRepository, configRepository, roleRepository, setupRepository, automationId,
        )
    }
}
