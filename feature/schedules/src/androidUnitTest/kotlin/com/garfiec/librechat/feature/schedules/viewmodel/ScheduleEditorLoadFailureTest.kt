package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.ProjectRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.schedule.CreateScheduleRequest
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleDisabledReason
import com.garfiec.librechat.core.model.schedule.ScheduleLimits
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentOffer
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentState
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.ScheduleTarget
import com.garfiec.librechat.core.model.schedule.ScheduledMcpResource
import com.garfiec.librechat.core.model.schedule.ScheduledMcpTarget
import com.garfiec.librechat.core.model.schedule.ScheduledMcpToolSelection
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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

/**
 * What happens when the row an Edit was opened on cannot be read.
 *
 * The defect this exists for is silent and irreversible from the app: a failed read leaves
 * `original` null while the editor stays in Edit mode over a blank draft, the first keystroke
 * clears the error banner, and Save then takes the CREATE branch — so the user ends up with two
 * recurring automations firing on the server instead of the one they meant to change. The 409
 * path is worse still, because a conflict is proof the row exists.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleEditorLoadFailureTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scheduleRepository = mockk<ScheduleRepository>(relaxed = true)
    private val agentRepository = mockk<AgentRepository>(relaxed = true)
    private val projectRepository = mockk<ProjectRepository>(relaxed = true)
    private val configRepository = mockk<ConfigRepository>(relaxed = true)
    private val conversationRepository = mockk<ConversationRepository>(relaxed = true)
    private val permissions = MutableStateFlow<UserRolePermissions?>(null)
    private val roleRepository = mockk<RoleRepository> { every { userPermissions } returns permissions }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { configRepository.detectedBackend } returns MutableStateFlow(null)
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse())
        coEvery { agentRepository.getAgents() } returns
            Result.Success(listOf(Agent(id = "agent-1", name = "Agent")))
        coEvery { projectRepository.listProjects() } returns Result.Error(message = "no projects")
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun editor(scheduleId: String?) = ScheduleEditorViewModel(
        scheduleRepository = scheduleRepository,
        agentRepository = agentRepository,
        projectRepository = projectRepository,
        configRepository = configRepository,
        roleRepository = roleRepository,
        scheduleId = scheduleId,
        conversationRepository = conversationRepository,
    )

    private fun existing() = Schedule(
        id = SCHEDULE_ID,
        name = "Morning digest",
        prompt = "Summarise overnight mail",
        agentId = "agent-1",
        cadence = ScheduleCadence.structured(frequency = "daily", hour = 7, minute = 30),
        timezone = "UTC",
    )

    private fun fillInAValidDraft(viewModel: ScheduleEditorViewModel) {
        viewModel.update { it.copy(name = "Renamed", prompt = "Do the thing", agentId = "agent-1") }
    }

    @Test
    fun `a failed load cannot be saved as a new schedule`() = runTest {
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns
            Result.Error(message = "network")

        val viewModel = editor(SCHEDULE_ID)
        // The keystroke that clears the error banner, which is what made the state look recovered.
        fillInAValidDraft(viewModel)

        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
        assertThat(viewModel.uiState.value.canSave).isFalse()

        viewModel.save()

        coVerify(exactly = 0) { scheduleRepository.createSchedule(any()) }
        coVerify(exactly = 0) { scheduleRepository.updateSchedule(any(), any()) }
    }

    @Test
    fun `a role without PROJECTS USE gets no project choice unless the operator requires one`() = runTest {
        permissions.value = UserRolePermissions(name = "USER", permissions = mapOf("PROJECTS" to mapOf("USE" to false)))

        assertThat(editor(null).uiState.value.showsProjectField).isFalse()
        coVerify(exactly = 0) { projectRepository.listProjects() }

        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(limits = ScheduleLimits(requireProject = true)))
        assertThat(editor(null).uiState.value.showsProjectField).isTrue()
    }

    @Test
    fun `a conflict reload that fails cannot turn the fence into a duplicate`() = runTest {
        // A 409 proves the row exists. If the reload it forces then fails, the old code had the
        // editor in exactly the state that creates a second schedule.
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns Result.Success(existing())
        coEvery { scheduleRepository.updateSchedule(any(), any()) } returns Result.Error(
            exception = ApiException(statusCode = 409, message = "conflict"),
            message = "conflict",
        )

        val viewModel = editor(SCHEDULE_ID)
        viewModel.update { it.copy(name = "Renamed") }
        viewModel.save()
        assertThat(viewModel.uiState.value.hasConflict).isTrue()

        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns
            Result.Error(message = "network")
        viewModel.reload()
        fillInAValidDraft(viewModel)
        viewModel.save()

        coVerify(exactly = 0) { scheduleRepository.createSchedule(any()) }
    }

    @Test
    fun `a fixed-chat schedule locks its agent and a refused agent change is not a conflict`() = runTest {
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns
            Result.Success(existing().copy(target = ScheduleTarget.FIXED, targetConversationId = "c-1"))
        coEvery { scheduleRepository.updateSchedule(any(), any()) } returns Result.Error(
            exception = ApiException(statusCode = 409, message = "conflict", body = """{"code":"fixed_schedule_target_immutable"}"""),
            message = "conflict",
        )
        val viewModel = editor(SCHEDULE_ID)
        assertThat(viewModel.uiState.value.isFixedTarget).isTrue()

        viewModel.update { it.copy(name = "Renamed") }
        viewModel.save()

        assertThat(viewModel.uiState.value.hasConflict).isFalse()
        assertThat(viewModel.uiState.value.notice).isEqualTo(ScheduleEditorNotice.FIXED_TARGET)
    }

    @Test
    fun `a failed load is recoverable rather than a dead form`() = runTest {
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns
            Result.Error(message = "network")
        val viewModel = editor(SCHEDULE_ID)
        assertThat(viewModel.uiState.value.canSave).isFalse()

        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns Result.Success(existing())
        viewModel.reload()

        assertThat(viewModel.uiState.value.loadFailed).isFalse()
        assertThat(viewModel.uiState.value.draft.name).isEqualTo("Morning digest")
        assertThat(viewModel.uiState.value.canSave).isTrue()

        viewModel.save()
        coVerify(exactly = 1) { scheduleRepository.updateSchedule(eq(SCHEDULE_ID), any()) }
        coVerify(exactly = 0) { scheduleRepository.createSchedule(any()) }
    }

    @Test
    fun `a new schedule is unaffected by the guard`() = runTest {
        // The guard keys on the editor being in Edit mode, so a genuine create must still create.
        coEvery { scheduleRepository.createSchedule(any()) } returns Result.Success(existing())

        val viewModel = editor(scheduleId = null)
        fillInAValidDraft(viewModel)

        assertThat(viewModel.uiState.value.loadFailed).isFalse()
        viewModel.save()

        coVerify(exactly = 1) { scheduleRepository.createSchedule(any()) }
    }

    private val offer = ScheduleMcpConsentView(
        targets = listOf(
            ScheduledMcpTarget(
                resource = ScheduledMcpResource(serverName = "github"),
                permittedTools = listOf(ScheduledMcpToolSelection(agentId = "agent-1", tools = listOf("list_prs"))),
            ),
        ),
        offer = ScheduleMcpConsentOffer(digest = "d", maxLifetimeHours = 168, everything = true),
    )

    /** A 0.9.0-rc1 server whose deployment asks for consent. */
    private fun consentServer() {
        every { configRepository.detectedBackend } returns MutableStateFlow(DetectedBackend("0.9.0-rc1"))
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(limits = ScheduleLimits(mcpConsent = true)))
        coEvery { scheduleRepository.getMcpOffer(any()) } returns Result.Success(offer)
    }

    @Test
    fun `a schedule is created with what it may use, for the whole agent by default`() = runTest {
        consentServer()
        val sent = slot<CreateScheduleRequest>()
        coEvery { scheduleRepository.createSchedule(capture(sent)) } returns Result.Success(existing())
        val viewModel = editor(scheduleId = null)
        fillInAValidDraft(viewModel)

        viewModel.save()

        val authorization = sent.captured.authorization!!
        assertThat(authorization.everything).isTrue()
        assertThat(authorization.lifetimeHours).isEqualTo(168)
        assertThat(authorization.expectedRevision).isNull()
    }

    @Test
    fun `nothing allowed holds the save, and another agent reads its own offer`() = runTest {
        consentServer()
        val viewModel = editor(scheduleId = null)
        fillInAValidDraft(viewModel)
        val none = viewModel.uiState.value.authorization!!.choice!!.withEverything(false)
            .withTool(offer, "github", "list_prs", ticked = false)

        viewModel.onAuthorizationChoiceChanged(none)
        assertThat(viewModel.uiState.value.canSave).isFalse()

        viewModel.update { it.copy(agentId = "agent-2") }
        coVerify { scheduleRepository.getMcpOffer("agent-2") }
        assertThat(viewModel.uiState.value.canSave).isTrue()
    }

    @Test
    fun `a new choice with no field edited goes through the consent route`() = runTest {
        consentServer()
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns Result.Success(existing())
        coEvery { scheduleRepository.getMcpConsent(SCHEDULE_ID) } returns
            Result.Success(offer.copy(state = ScheduleMcpConsentState.ACTIVE, revision = "r1", everything = true))
        coEvery { scheduleRepository.confirmMcpGrant(any(), any()) } returns Result.Success(offer)
        val viewModel = editor(SCHEDULE_ID)
        viewModel.onAuthorizationHoursChanged("24")

        viewModel.save()

        coVerify { scheduleRepository.confirmMcpGrant(SCHEDULE_ID, match { it.expectedRevision == "r1" && it.lifetimeHours == 24 }) }
        coVerify(exactly = 0) { scheduleRepository.updateSchedule(any(), any()) }
        assertThat(viewModel.uiState.value.savedScheduleId).isEqualTo(SCHEDULE_ID)
    }

    @Test
    fun `a refused authorization reads the offer again instead of freezing the form`() = runTest {
        consentServer()
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns Result.Success(existing())
        coEvery { scheduleRepository.getMcpConsent(SCHEDULE_ID) } returns Result.Success(offer)
        coEvery { scheduleRepository.updateSchedule(any(), any()) } returns Result.Error(
            exception = ApiException(statusCode = 409, message = "refused", body = """{"code":"consent_changed"}"""),
            message = "refused",
        )
        val viewModel = editor(SCHEDULE_ID)
        viewModel.update { it.copy(name = "Renamed") }

        viewModel.save()

        assertThat(viewModel.uiState.value.hasConflict).isFalse()
        assertThat(viewModel.uiState.value.notice).isEqualTo(ScheduleEditorNotice.AUTHORIZATION_CHANGED)
        coVerify(exactly = 2) { scheduleRepository.getMcpConsent(SCHEDULE_ID) }
    }

    @Test
    fun `a save refused for want of a background sign-in offers it and keeps the form`() = runTest {
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns Result.Success(existing())
        coEvery { scheduleRepository.updateSchedule(any(), any()) } returns Result.Error(
            exception = ApiException(
                statusCode = 400,
                message = "refused",
                body = """{"code":"mcp_configuration_missing","skipped":"sign_in_required"}""",
            ),
            message = "refused",
        )
        val viewModel = editor(SCHEDULE_ID)
        viewModel.update { it.copy(name = "Renamed") }

        viewModel.save()

        assertThat(viewModel.uiState.value.notice).isEqualTo(ScheduleEditorNotice.SIGN_IN_REQUIRED)
        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.draft.name).isEqualTo("Renamed")
        assertThat(viewModel.uiState.value.canSave).isTrue()
    }

    @Test
    fun `a schedule paused for a sign-in stays paused after it until it is switched on`() = runTest {
        coEvery { scheduleRepository.getSchedule(SCHEDULE_ID) } returns
            Result.Success(existing().copy(enabled = false, disabledReason = ScheduleDisabledReason.SIGN_IN_REQUIRED))
        val viewModel = editor(SCHEDULE_ID)

        assertThat(viewModel.staysPausedAfterSignIn).isTrue()
        viewModel.update { it.copy(enabled = true) }
        assertThat(viewModel.staysPausedAfterSignIn).isFalse()
    }

    @Test
    fun `a clustered server's 501 reads as the clustered explanation`() = runTest {
        coEvery { scheduleRepository.createSchedule(any()) } returns Result.Error(
            exception = ApiException(statusCode = 501, message = "Not Implemented", body = """{"code":"SCHEDULES_NOT_SUPPORTED"}"""),
            message = "Not Implemented",
        )
        val viewModel = editor(scheduleId = null)
        fillInAValidDraft(viewModel)

        viewModel.save()

        assertThat(viewModel.uiState.value.notice).isEqualTo(ScheduleEditorNotice.CLUSTERED)
        assertThat(viewModel.uiState.value.error).isNull()
        verify(exactly = 1) { scheduleRepository.noteWritesRefused() }
    }

    @Test
    fun `the mcpStrict switch is offered only where the server takes it`() = runTest {
        assertThat(editor(scheduleId = null).uiState.value.offersMcpStrict).isFalse()

        every { configRepository.detectedBackend } returns MutableStateFlow(
            DetectedBackend(version = "0.9.0-rc1", classification = BackendBuildClass.RC),
        )
        assertThat(editor(scheduleId = null).uiState.value.offersMcpStrict).isTrue()
    }

    private fun inChat(conversationId: String) = ScheduleEditorViewModel(
        scheduleRepository = scheduleRepository,
        agentRepository = agentRepository,
        projectRepository = projectRepository,
        configRepository = configRepository,
        roleRepository = roleRepository,
        scheduleId = null,
        conversationRepository = conversationRepository,
        inConversationId = conversationId,
    )

    @Test
    fun `a schedule opened from a chat posts into it with the chat's agent and project`() = runTest {
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(limits = ScheduleLimits(fixed = true)))
        coEvery { conversationRepository.fetchConversationUncached("c1") } returns Result.Success(
            Conversation(conversationId = "c1", title = "Release notes", endpoint = "agents", agentId = "agent-9", chatProjectId = "p1"),
        )
        val created = slot<CreateScheduleRequest>()
        coEvery { scheduleRepository.createSchedule(capture(created)) } returns Result.Success(existing())
        val viewModel = inChat("c1")
        viewModel.update { it.copy(name = "Digest", prompt = "Summarise") }

        assertThat(viewModel.uiState.value.isFixedTarget).isTrue()
        assertThat(viewModel.uiState.value.inConversation).isEqualTo(InConversationTarget("Release notes", available = true))
        viewModel.save()

        assertThat(created.captured.target).isEqualTo(ScheduleTarget.FIXED)
        assertThat(created.captured.targetConversationId).isEqualTo("c1")
        assertThat(created.captured.agentId).isEqualTo("agent-9")
        assertThat(created.captured.chatProjectId).isEqualTo("p1")
    }

    @Test
    fun `a chat the server won't schedule into holds Save`() = runTest {
        coEvery { conversationRepository.fetchConversationUncached("c1") } returns Result.Success(
            Conversation(conversationId = "c1", endpoint = "agents", agentId = "agent-9"),
        )
        val noFixed = inChat("c1")
        noFixed.update { it.copy(name = "Digest", prompt = "Summarise") }
        assertThat(noFixed.uiState.value.inConversation?.available).isFalse()
        assertThat(noFixed.uiState.value.canSave).isFalse()

        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(limits = ScheduleLimits(fixed = true)))
        coEvery { conversationRepository.fetchConversationUncached("c2") } returns Result.Success(
            Conversation(conversationId = "c2", endpoint = "openAI", isTemporary = false),
        )
        assertThat(inChat("c2").uiState.value.inConversation?.available).isFalse()
    }

    @Test
    fun `a chat that stopped being eligible reads as the target notice`() = runTest {
        coEvery { scheduleRepository.listSchedules() } returns
            Result.Success(ScheduleListResponse(limits = ScheduleLimits(fixed = true)))
        coEvery { conversationRepository.fetchConversationUncached("c1") } returns Result.Success(
            Conversation(conversationId = "c1", endpoint = "agents", agentId = "agent-9"),
        )
        coEvery { scheduleRepository.createSchedule(any()) } returns Result.Error(
            exception = ApiException(statusCode = 400, message = "Bad", body = """{"code":"fixed_schedule_target_unavailable"}"""),
            message = "Bad",
        )
        val viewModel = inChat("c1")
        viewModel.update { it.copy(name = "Digest", prompt = "Summarise") }

        viewModel.save()

        assertThat(viewModel.uiState.value.notice).isEqualTo(ScheduleEditorNotice.TARGET_UNAVAILABLE)
    }

    private companion object {
        const val SCHEDULE_ID = "sched-1"
    }
}
