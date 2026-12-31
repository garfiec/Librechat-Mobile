package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventAutomationRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.RoleRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.events.EventActivity
import com.garfiec.librechat.core.model.events.EventActivityPage
import com.garfiec.librechat.core.model.events.EventOutcome
import com.garfiec.librechat.core.model.events.EventRun
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.permissions.UserRolePermissions
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleListResponse
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.core.model.schedule.ScheduleTarget
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleRunsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scheduleRepository = mockk<ScheduleRepository>()
    private val configRepository = mockk<ConfigRepository>()
    private val eventRepository = mockk<EventAutomationRepository>()
    private val agentRepository = mockk<AgentRepository>()
    private val roleRepository = mockk<RoleRepository>()
    private val setupRepository = mockk<EventSetupRepository>()
    private val schedulesOn = StartupConfig(interfaceConfig = InterfaceConfig(schedules = JsonPrimitive(true)))
    private val config = MutableStateFlow<StartupConfig?>(schedulesOn)
    private val role = MutableStateFlow<UserRolePermissions?>(null)
    private val detected = MutableStateFlow<DetectedBackend?>(
        DetectedBackend(version = "0.9.0-rc1", classification = BackendBuildClass.RC),
    )

    private val daily = ScheduleCadence.structured("daily", hour = 9, minute = 0)
    private val fixed = Schedule(
        id = "s1",
        name = "Inbox triage",
        cadence = daily,
        target = ScheduleTarget.FIXED,
        targetConversationId = "c1",
    )

    private fun run(id: String, scheduleId: String = "s1", status: String = ScheduleRunStatus.SUCCESS) =
        ScheduleRunEntry(id = id, scheduleId = scheduleId, firedAt = "2026-12-10T09:00:00Z", status = status, conversationId = "c-$id")

    private fun runAt(id: String, hour: Int) = run(id).copy(firedAt = at(hour))

    private fun event(id: String, hour: Int, outcome: String = EventOutcome.QUEUED, run: EventRun? = null) =
        EventActivity(id, type = "github.issues.opened", receivedAt = at(hour), outcome = outcome, run = run, agentId = "a1")

    private fun at(hour: Int) = "2026-12-10T${hour.toString().padStart(2, '0')}:00:00.000Z"

    private fun viewModel(subject: ActivitySubject = ActivitySubject(), everyone: Boolean = false) = ScheduleRunsViewModel(
        scheduleRepository,
        eventRepository,
        agentRepository,
        configRepository,
        roleRepository,
        setupRepository,
        subject,
        everyone,
    )

    private fun offerEvents(schedules: Boolean = true) {
        config.value = schedulesOn.copy(agentEventsEnabled = true)
        role.value = UserRolePermissions(
            "user",
            permissions = mapOf("AGENT_EVENTS" to mapOf("USE" to true), "SCHEDULES" to mapOf("USE" to schedules)),
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { configRepository.startupConfig } returns config
        coEvery { setupRepository.access() } returns Result.Success(EventSetupAccess(use = true))
        every { roleRepository.userPermissions } returns role
        coEvery { agentRepository.getAgents(any()) } returns Result.Success(listOf(Agent(id = "a1", name = "Triage")))
        every { configRepository.detectedBackend } returns detected
        coEvery { scheduleRepository.listSchedules() } returns Result.Success(ScheduleListResponse(listOf(fixed)))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun rows_are_named_after_their_schedule_and_open_only_runs_that_began() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns Result.Success(
            ScheduleRunHistory(
                listOf(
                    run("r3", status = ScheduleRunStatus.REQUIRES_ACTION),
                    run("r2", scheduleId = "gone", status = ScheduleRunStatus.SKIPPED_OVERLAP),
                ),
                next = "cursor",
            ),
        )

        val rows = viewModel().uiState.value

        val runRows = rows.rows.filterIsInstance<ScheduleRunRow>()
        assertThat(rows.hasMore).isTrue()
        assertThat(runRows.map { it.scheduleName }).containsExactly("Inbox triage", null).inOrder()
        assertThat(runRows[0].reviewable).isTrue()
        assertThat(runRows[0].conversationId).isEqualTo("c-r3")
        assertThat(runRows[1].conversationId).isNull()
        assertThat(runRows[1].reviewable).isFalse()
    }

    @Test
    fun one_schedule_reads_pages_until_it_has_enough_of_its_runs() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            Result.Success(ScheduleRunHistory(listOf(run("r9", scheduleId = "other"), run("r8")), next = "p2"))
        coEvery { scheduleRepository.listRunHistory("p2", any()) } returns
            Result.Success(ScheduleRunHistory(listOf(run("r7"), run("r6", scheduleId = "other"))))

        val state = viewModel(ActivitySubject(scheduleId = "s1")).uiState.value

        assertThat(state.rows.map { it.id }).containsExactly("r8", "r7").inOrder()
        assertThat(state.hasMore).isFalse()
        assertThat(state.filtered).isTrue()
    }

    @Test
    fun a_server_without_run_history_is_never_asked() = runTest(dispatcher) {
        detected.value = DetectedBackend(version = "0.8.9", classification = BackendBuildClass.OFFICIAL)

        val vm = viewModel()
        vm.refresh()

        assertThat(vm.uiState.value.supported).isFalse()
        coVerify(exactly = 0) { scheduleRepository.listRunHistory(any(), any()) }
    }

    @Test
    fun a_failed_read_offers_retry() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(any(), any()) } returns Result.Error(RuntimeException("500"))

        val state = viewModel().uiState.value

        assertThat(state.loadFailed).isTrue()
        assertThat(state.isLoading).isFalse()
    }

    @Test
    fun a_pull_reads_the_newest_runs_and_shows_its_spinner_until_they_land() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            Result.Success(ScheduleRunHistory(emptyList()))
        val vm = viewModel()
        val newest = CompletableDeferred<Result<ScheduleRunHistory>>()
        coEvery { scheduleRepository.listRunHistory(null, any()) } coAnswers { newest.await() }

        vm.refresh(isUserInitiated = true)
        assertThat(vm.uiState.value.isRefreshing).isTrue()
        newest.complete(Result.Success(ScheduleRunHistory(listOf(run("r1")))))

        assertThat(vm.uiState.value.isRefreshing).isFalse()
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("r1")
    }

    @Test
    fun a_result_filter_narrows_the_loaded_runs_and_says_when_none_match() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns Result.Success(
            ScheduleRunHistory(
                listOf(
                    run("r4", status = ScheduleRunStatus.REQUIRES_ACTION),
                    run("r3", status = ScheduleRunStatus.ERROR),
                    run("r2", status = ScheduleRunStatus.REFUSED),
                    run("r1", status = ScheduleRunStatus.SUCCESS),
                ),
            ),
        )
        val vm = viewModel()

        vm.setResultFilter(RunResultFilter.FAILED)
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("r3", "r2").inOrder()
        vm.setResultFilter(RunResultFilter.NEEDS_YOU)
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("r4")
        vm.setResultFilter(RunResultFilter.SUCCEEDED)
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("r1")
        vm.setResultFilter(RunResultFilter.ALL)
        assertThat(vm.uiState.value.rows).hasSize(4)
        assertThat(vm.uiState.value.hasRuns).isTrue()
    }

    @Test
    fun runs_and_events_are_one_list_down_to_where_both_were_read() = runTest(dispatcher) {
        offerEvents()
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            Result.Success(ScheduleRunHistory(listOf(runAt("r1", hour = 9), runAt("r2", hour = 2))))
        coEvery { eventRepository.activity(null, null) } returns
            Result.Success(EventActivityPage(listOf(event("e1", hour = 10), event("e2", hour = 8)), next = "p2"))
        coEvery { eventRepository.activity(null, "p2") } returns
            Result.Success(EventActivityPage(listOf(event("e2", hour = 8), event("e3", hour = 1))))
        val vm = viewModel()

        // r2 is older than the events read so far: others may belong above it.
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("event:e1", "r1", "event:e2").inOrder()
        assertThat((vm.uiState.value.rows.first() as EventActivityRow).agentName).isEqualTo("Triage")
        assertThat(vm.uiState.value.lookedBackTo).isNull()
        vm.setResultFilter(RunResultFilter.FAILED)
        assertThat(vm.uiState.value.rows).isEmpty()
        assertThat(vm.uiState.value.lookedBackTo).isEqualTo(at(8))
        vm.setResultFilter(RunResultFilter.ALL)

        vm.loadMore()

        assertThat(vm.uiState.value.rows.map { it.id })
            .containsExactly("event:e1", "r1", "event:e2", "r2", "event:e3").inOrder()
        assertThat(vm.uiState.value.hasMore).isFalse()
    }

    @Test
    fun load_more_reads_the_source_read_less_far_back_and_keeps_the_list_when_it_fails() = runTest(dispatcher) {
        offerEvents()
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            Result.Success(ScheduleRunHistory(listOf(runAt("r1", hour = 9)), next = "runs2"))
        coEvery { eventRepository.activity(null, null) } returns
            Result.Success(EventActivityPage(listOf(event("e1", hour = 3)), next = "events2"))
        coEvery { scheduleRepository.listRunHistory("runs2", any()) } returns Result.Error(RuntimeException("500"))
        val vm = viewModel()

        vm.loadMore()

        assertThat(vm.uiState.value.moreFailed).isTrue()
        assertThat(vm.uiState.value.isLoadingMore).isFalse()
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("r1")
        coVerify(exactly = 0) { eventRepository.activity(null, "events2") }
    }

    @Test
    fun one_source_failing_still_lists_the_other() = runTest(dispatcher) {
        offerEvents()
        coEvery { scheduleRepository.listRunHistory(any(), any()) } returns Result.Error(RuntimeException("500"))
        coEvery { eventRepository.activity(null, null) } returns
            Result.Success(EventActivityPage(listOf(event("e1", hour = 3))))

        val state = viewModel().uiState.value

        assertThat(state.loadFailed).isTrue()
        assertThat(state.rows.map { it.id }).containsExactly("event:e1")
    }

    @Test
    fun a_role_without_schedules_lists_events_alone() = runTest(dispatcher) {
        offerEvents(schedules = false)
        coEvery { eventRepository.activity(null, null) } returns
            Result.Success(EventActivityPage(listOf(event("e1", hour = 3))))

        val state = viewModel().uiState.value

        assertThat(state.rows.map { it.id }).containsExactly("event:e1")
        assertThat(state.loadFailed).isFalse()
        coVerify(exactly = 0) { scheduleRepository.listRunHistory(any(), any()) }
    }

    @Test
    fun an_event_is_filed_by_its_run_or_else_by_what_the_server_did() = runTest(dispatcher) {
        offerEvents(schedules = false)
        coEvery { eventRepository.activity(null, null) } returns Result.Success(
            EventActivityPage(
                listOf(
                    event("ran", hour = 9, run = EventRun(status = ScheduleRunStatus.SUCCESS)),
                    event("capped", hour = 8, run = EventRun(status = ScheduleRunStatus.SKIPPED_CAP)),
                    event("turned-away", hour = 7, outcome = EventOutcome.SKIPPED),
                    event("again", hour = 6, outcome = EventOutcome.DUPLICATE),
                    event("lost", hour = 5, outcome = EventOutcome.FAILED),
                    event("waiting", hour = 4),
                ),
            ),
        )
        val vm = viewModel()
        fun listed(filter: RunResultFilter): List<String> {
            vm.setResultFilter(filter)
            return vm.uiState.value.rows.map { it.id.removePrefix("event:") }
        }

        assertThat(listed(RunResultFilter.SUCCEEDED)).containsExactly("ran")
        assertThat(listed(RunResultFilter.SKIPPED)).containsExactly("capped", "turned-away", "again").inOrder()
        assertThat(listed(RunResultFilter.FAILED)).containsExactly("lost")
        assertThat(listed(RunResultFilter.ALL)).hasSize(6)
    }

    @Test
    fun one_automation_whose_connection_is_gone_says_so() = runTest(dispatcher) {
        offerEvents()
        coEvery { eventRepository.activity("s9", null) } returns
            Result.Error(ApiException(404, "", body = """{"code":"connection_not_found"}"""))

        val state = viewModel(ActivitySubject(automationId = "s9")).uiState.value

        assertThat(state.connectionGone).isTrue()
        assertThat(state.isLoading).isFalse()
        coVerify(exactly = 0) { scheduleRepository.listRunHistory(any(), any()) }
    }

    @Test
    fun coming_back_reads_as_far_again_and_a_pull_starts_over() = runTest(dispatcher) {
        offerEvents(schedules = false)
        coEvery { eventRepository.activity(null, null) } returns
            Result.Success(EventActivityPage(listOf(event("e4", hour = 9), event("e3", hour = 8)), next = "p2"))
        coEvery { eventRepository.activity(null, "p2") } returns
            Result.Success(EventActivityPage(listOf(event("e2", hour = 7), event("e1", hour = 6)), next = "p3"))
        val vm = viewModel()
        vm.loadMore()
        // e1 was redelivered: the server moved it to the top.
        coEvery { eventRepository.activity(null, null) } returns
            Result.Success(EventActivityPage(listOf(event("e1", hour = 10), event("e4", hour = 9)), next = "p2b"))
        coEvery { eventRepository.activity(null, "p2b") } returns Result.Success(
            EventActivityPage(listOf(event("e3", hour = 8), event("e2", hour = 7, outcome = EventOutcome.FAILED)), next = "p3"),
        )

        vm.refresh()
        assertThat(vm.uiState.value.rows.map { it.id })
            .containsExactly("event:e1", "event:e4", "event:e3", "event:e2").inOrder()
        assertThat(vm.uiState.value.rows.last().result).isEqualTo(RunResultFilter.FAILED)

        vm.refresh(isUserInitiated = true)
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("event:e1", "event:e4").inOrder()
    }

    @Test
    fun a_manager_switches_to_what_events_did_for_everyone_and_back() = runTest(dispatcher) {
        offerEvents()
        coEvery { setupRepository.access() } returns Result.Success(EventSetupAccess(read = true, manage = true, use = true))
        coEvery { scheduleRepository.listRunHistory(any(), any()) } returns Result.Success(ScheduleRunHistory(listOf(runAt("r1", 9))))
        coEvery { eventRepository.activity(null, null) } returns Result.Success(EventActivityPage(listOf(event("mine", hour = 8))))
        coEvery { setupRepository.everyonesActivity(null) } returns
            Result.Success(EventActivityPage(listOf(event("theirs", hour = 7)), next = "p2"))
        coEvery { setupRepository.everyonesActivity("p2") } returns
            Result.Success(EventActivityPage(listOf(event("older", hour = 6))))
        val vm = viewModel()
        assertThat(vm.uiState.value.canSwitchScope).isTrue()

        vm.setEveryone(true)
        vm.loadMore()
        assertThat(vm.uiState.value.everyone).isTrue()
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("event:theirs", "event:older").inOrder()

        vm.setEveryone(false)
        assertThat(vm.uiState.value.rows.map { it.id }).containsExactly("r1", "event:mine").inOrder()
    }

    @Test
    fun only_a_manager_sees_everyones_activity() = runTest(dispatcher) {
        offerEvents()
        coEvery { scheduleRepository.listRunHistory(any(), any()) } returns Result.Success(ScheduleRunHistory(listOf(runAt("r1", 9))))
        coEvery { eventRepository.activity(null, null) } returns Result.Success(EventActivityPage())

        val state = viewModel(everyone = true).uiState.value

        assertThat(state.everyone).isFalse()
        assertThat(state.canSwitchScope).isFalse()
        assertThat(state.rows.map { it.id }).containsExactly("r1")
        coVerify(exactly = 0) { setupRepository.everyonesActivity(any()) }
    }

    @Test
    fun a_manager_without_automations_of_their_own_sees_only_everyones() = runTest(dispatcher) {
        config.value = schedulesOn.copy(agentEventsEnabled = true)
        role.value = UserRolePermissions("user", permissions = mapOf("SCHEDULES" to mapOf("USE" to false)))
        coEvery { setupRepository.access() } returns Result.Success(EventSetupAccess(manage = true))
        coEvery { setupRepository.everyonesActivity(null) } returns
            Result.Success(EventActivityPage(listOf(event("theirs", hour = 7))))

        val state = viewModel().uiState.value

        assertThat(state.everyone).isTrue()
        assertThat(state.canSwitchScope).isFalse()
        assertThat(state.rows).hasSize(1)
    }
}
