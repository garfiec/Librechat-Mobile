package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.EndpointConstants
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.AllProjects
import com.garfiec.librechat.core.data.repository.CodeEnvironmentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.ChatProject
import com.garfiec.librechat.core.model.EndpointConfig
import com.garfiec.librechat.core.model.code.CodeEnvironmentStatus
import com.garfiec.librechat.core.model.code.CodeWorkspaceDescriptor
import com.garfiec.librechat.core.model.code.PublicCodeEnvironment
import com.garfiec.librechat.core.model.code.StatefulCodeSessionsConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.events.EventAutomationEdit
import com.garfiec.librechat.core.model.events.EventConnection
import com.garfiec.librechat.core.model.events.EventShape
import com.garfiec.librechat.core.model.events.EventSubscription
import com.garfiec.librechat.core.model.events.EventSubscriptionsResponse
import com.garfiec.librechat.core.model.events.RenewEventGrant
import com.garfiec.librechat.core.model.schedule.RunGrantRenewal
import com.garfiec.librechat.core.model.schedule.RunGrantTools
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentOffer
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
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
class EventEditorViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val repository = mockk<EventAutomationRepository>()
    private val agentRepository = mockk<AgentRepository>()
    private val projectRepository = mockk<ProjectRepository>()
    private val environments = mockk<CodeEnvironmentRepository>()
    private val machine = PublicCodeEnvironment(id = "m1", name = "Mac", type = "attached")
    private val roleRepository = mockk<RoleRepository> {
        every { userPermissions } returns MutableStateFlow(null)
    }
    private val configRepository = mockk<ConfigRepository> {
        every { startupConfig } returns MutableStateFlow(StartupConfig(codeEnvironmentDecisionVersion = 1))
        every { endpointConfigs } returns MutableStateFlow(
            mapOf(
                EndpointConstants.AGENTS to EndpointConfig(
                    capabilities = listOf("execute_code", "stateful_code_sessions"),
                    statefulCodeSessions = StatefulCodeSessionsConfig(environments = listOf(machine)),
                ),
            ),
        )
    }
    private val automation = EventSubscription(
        id = "e1",
        connection = "c1",
        agentId = "a1",
        events = listOf("github.issues.opened"),
        prompt = "Triage it",
        actors = "write",
        enabled = true,
        revision = 3,
    )
    private val allowed = ScheduleMcpConsentView(
        state = "active",
        revision = "r1",
        tools = RunGrantTools(offered = listOf("execute_code"), allowed = listOf("execute_code")),
        offer = ScheduleMcpConsentOffer(digest = "d", maxLifetimeHours = 168),
        renewal = RunGrantRenewal(lifetimeHours = 24, tools = listOf("execute_code")),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        listed(automation)
        coEvery { repository.connections() } returns
            Result.Success(listOf(EventConnection("c1", "github", "acme"), EventConnection("c2", "webhook", "Billing")))
        coEvery { repository.grant("e1") } returns Result.Success(allowed)
        coEvery { agentRepository.getAgents(any()) } returns
            Result.Success(listOf(Agent(id = "a1", name = "Triage"), Agent(id = "a2", name = "Other")))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun a_new_one_is_filled_in_then_asks_for_tools() = runTest(dispatcher) {
        coEvery { repository.create(any()) } returns Result.Success(automation)
        val vm = viewModel(EventEditorOpening(provider = "webhook"))
        assertThat(vm.uiState.value.draft.connectionId).isEqualTo("c2")
        assertThat(vm.uiState.value.draft.events).containsExactly("webhook.received")

        vm.save("Title")
        assertThat(vm.uiState.value.refusedSaves).isEqualTo(1)
        coVerify(exactly = 0) { repository.create(any()) }

        vm.update { it.copy(agentId = "a1", prompt = "Do it") }
        vm.save("Title")
        assertThat(vm.uiState.value.consent?.subjectName).isEqualTo("Title")
        assertThat(vm.uiState.value.isDone).isFalse()

        // Skipping the tools leaves the saved automation as it is.
        vm.consentActions.onDismiss()
        assertThat(vm.uiState.value.isDone).isTrue()
    }

    @Test
    fun an_edit_that_lets_nothing_more_in_keeps_tool_access() = runTest(dispatcher) {
        coEvery { repository.update(any(), any(), any()) } returns Result.Success(automation)
        val vm = viewModel()
        vm.update { it.copy(prompt = "New") }
        vm.save("")

        coVerify { repository.update(automation, EventAutomationEdit(prompt = "New"), RenewEventGrant("d", "r1")) }
        assertThat(vm.uiState.value.isDone).isTrue()
    }

    @Test
    fun an_edit_that_lets_more_in_asks_again() = runTest(dispatcher) {
        coEvery { repository.update(any(), any(), any()) } returns Result.Success(automation)
        val vm = viewModel()
        vm.update { it.copy(bots = true) }
        assertThat(vm.uiState.value.access).isEqualTo(EventAccessOnSave.AsksAgain)
        vm.save("")

        coVerify { repository.update(automation, EventAutomationEdit(bots = true), null) }
        assertThat(vm.uiState.value.consent).isNotNull()
    }

    @Test
    fun a_newer_version_takes_the_edits_and_waits_for_another_save() = runTest(dispatcher) {
        coEvery { repository.update(automation, any(), any()) } returns refusal(409, "subscription_conflict")
        val vm = viewModel()
        vm.update { it.copy(prompt = "Mine") }

        val newer = automation.copy(revision = 4, prompt = "Theirs", bots = true)
        listed(newer)
        vm.save("")

        val merge = vm.uiState.value.merge!!
        assertThat(merge.clashes).containsExactly(EventDraftPart.PROMPT)
        vm.resolveMerge(theirs = emptySet())
        assertThat(vm.uiState.value.notice).isEqualTo(EventEditorNotice.MERGED)
        assertThat(vm.uiState.value.draft.prompt).isEqualTo("Mine")
        assertThat(vm.uiState.value.draft.bots).isTrue()

        coEvery { repository.update(newer, any(), any()) } returns Result.Success(newer)
        vm.save("")
        coVerify { repository.update(newer, EventAutomationEdit(prompt = "Mine"), any()) }
    }

    @Test
    fun taking_all_of_the_other_change_leaves_nothing_to_save() = runTest(dispatcher) {
        coEvery { repository.update(automation, any(), any()) } returns refusal(409, "subscription_conflict")
        val vm = viewModel()
        vm.update { it.copy(prompt = "Mine") }
        listed(automation.copy(revision = 4, prompt = "Theirs"))
        vm.save("")
        vm.resolveMerge(theirs = setOf(EventDraftPart.PROMPT))

        assertThat(vm.uiState.value.canSave).isFalse()
        assertThat(vm.uiState.value.notice).isNull()
    }

    @Test
    fun a_retry_after_a_lost_answer_ends_like_the_save_it_repeats() = runTest(dispatcher) {
        coEvery { repository.update(any(), any(), any()) } returns refusal(409, "subscription_conflict")
        val vm = viewModel()
        vm.update { it.copy(bots = true) }
        listed(automation.copy(revision = 4, bots = true))
        vm.save("")

        assertThat(vm.uiState.value.consent).isNotNull()
    }

    @Test
    fun an_edit_never_brings_back_access_that_ended() = runTest(dispatcher) {
        coEvery { repository.grant("e1") } returns Result.Success(allowed.copy(state = "changed"))
        coEvery { repository.update(any(), any(), any()) } returns Result.Success(automation)
        val vm = viewModel()
        vm.update { it.copy(prompt = "New") }
        vm.save("")

        coVerify { repository.update(automation, EventAutomationEdit(prompt = "New"), null) }
        assertThat(vm.uiState.value.consent).isNotNull()
    }

    @Test
    fun a_refusal_says_why_and_keeps_the_draft() = runTest(dispatcher) {
        coEvery { repository.update(any(), any(), any()) } returns Result.Error(
            ApiException(422, "x", body = """{"code":"subscription_hooks","detail":{"target":"acme/app","need":"repository_hooks"}}"""),
            "x",
        )
        val vm = viewModel()
        vm.update { it.copy(prompt = "New") }
        vm.save("")

        assertThat(vm.uiState.value.error)
            .isEqualTo(EventEditorError(EventEditorError.Reason.HOOKS, target = "acme/app", need = "repository_hooks"))
        assertThat(vm.uiState.value.canSave).isTrue()
    }

    @Test
    fun a_create_without_an_answer_may_have_gone_through() = runTest(dispatcher) {
        coEvery { repository.create(any()) } returns Result.Error(message = "timeout")
        val vm = viewModel(EventEditorOpening(provider = "webhook"))
        vm.update { it.copy(agentId = "a1", prompt = "Do it") }
        vm.save("")

        assertThat(vm.uiState.value.error?.reason).isEqualTo(EventEditorError.Reason.UNCONFIRMED)
    }

    @Test
    fun leaving_asks_only_with_unsaved_changes() = runTest(dispatcher) {
        val vm = viewModel()
        vm.update { it.copy(prompt = "New") }
        vm.onBackRequested()
        assertThat(vm.uiState.value.showDiscardConfirm).isTrue()
        assertThat(vm.uiState.value.exitRequested).isFalse()

        val clean = viewModel()
        clean.onBackRequested()
        assertThat(clean.uiState.value.exitRequested).isTrue()
    }

    @Test
    fun a_deleted_automation_and_a_failed_read_are_told_apart() = runTest(dispatcher) {
        assertThat(viewModel(EventEditorOpening("gone")).uiState.value.isGone).isTrue()

        coEvery { repository.connections() } returns Result.Error(message = "boom")
        assertThat(viewModel().uiState.value.loadFailed).isTrue()
    }

    @Test
    fun opened_from_an_agent_it_starts_on_it() = runTest(dispatcher) {
        val vm = viewModel(EventEditorOpening(provider = "webhook", agentId = "a2"))
        assertThat(vm.uiState.value.draft.agentId).isEqualTo("a2")
        assertThat(viewModel(EventEditorOpening(provider = "webhook", agentId = "gone")).uiState.value.draft.agentId).isEmpty()
    }

    @Test
    fun projects_are_read_only_where_a_connection_takes_one() = runTest(dispatcher) {
        coEvery { projectRepository.listAllProjectsInCustomOrder(any()) } returns
            Result.Success(AllProjects(listOf(ChatProject(id = "p1", name = "Home")), isComplete = true))
        assertThat(viewModel().uiState.value.offersProject).isFalse()

        coEvery { repository.connections() } returns
            Result.Success(listOf(EventConnection("c1", "github", "acme", shape = EventShape(projectSelection = true))))
        val state = viewModel().uiState.value
        assertThat(state.canPickProject).isTrue()
        assertThat(state.projects).containsExactly(ProjectChoice("p1", "Home"))
    }

    @Test
    fun workspaces_are_taken_over_from_the_picker_and_end_kept_access() = runTest(dispatcher) {
        coEvery { repository.connections() } returns
            Result.Success(listOf(EventConnection("c1", "github", "acme", shape = EventShape(codeWorkspaces = true))))
        coEvery { agentRepository.getAgents(any()) } returns Result.Success(
            listOf(Agent(id = "a1", name = "Dev", tools = listOf("execute_code"), statefulCodeSessions = true, codeEnvironmentId = "m1")),
        )
        coEvery { environments.status("m1") } returns Result.Success(
            CodeEnvironmentStatus("m1", "ready", listOf(CodeWorkspaceDescriptor(id = "w1"), CodeWorkspaceDescriptor(id = "w2"))),
        )
        val vm = viewModel()
        assertThat(vm.uiState.value.workspaces.isOffered).isTrue()

        vm.chooseWorkspaces()
        vm.workspacePicker.select("m1", "w2")
        assertThat(vm.uiState.value.draft.workspaces).isEmpty()
        vm.useWorkspaces()

        assertThat(vm.uiState.value.workspaces.sheet).isNull()
        assertThat(vm.uiState.value.draft.workspaces.map { it.workspaceId }).containsExactly("w2")
        assertThat(vm.uiState.value.access).isEqualTo(EventAccessOnSave.AsksAgain)
    }

    private fun listed(vararg automations: EventSubscription) {
        coEvery { repository.list() } returns Result.Success(EventSubscriptionsResponse(automations.toList()))
    }

    private fun refusal(status: Int, code: String) =
        Result.Error(ApiException(status, code, body = """{"code":"$code"}"""), code)

    private fun viewModel(opening: EventEditorOpening = EventEditorOpening("e1")): EventEditorViewModel {
        coEvery { repository.grant("gone") } returns Result.Error(message = "404")
        return EventEditorViewModel(
            repository, agentRepository, projectRepository, roleRepository, configRepository, environments, opening,
        )
    }
}
