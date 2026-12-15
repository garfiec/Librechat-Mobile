package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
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
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleRunsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val scheduleRepository = mockk<ScheduleRepository>()
    private val configRepository = mockk<ConfigRepository>()
    private val detected = MutableStateFlow<DetectedBackend?>(
        DetectedBackend(version = "0.8.10-rc1", classification = BackendBuildClass.RC),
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

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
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

        val rows = ScheduleRunsViewModel(scheduleRepository, configRepository, scheduleId = null).uiState.value

        assertThat(rows.hasMore).isTrue()
        assertThat(rows.rows.map { it.scheduleName }).containsExactly("Inbox triage", null).inOrder()
        assertThat(rows.rows[0].reviewable).isTrue()
        assertThat(rows.rows[0].conversationId).isEqualTo("c-r3")
        assertThat(rows.rows[1].conversationId).isNull()
        assertThat(rows.rows[1].reviewable).isFalse()
    }

    @Test
    fun one_schedule_reads_pages_until_it_has_enough_of_its_runs() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            Result.Success(ScheduleRunHistory(listOf(run("r9", scheduleId = "other"), run("r8")), next = "p2"))
        coEvery { scheduleRepository.listRunHistory("p2", any()) } returns
            Result.Success(ScheduleRunHistory(listOf(run("r7"), run("r6", scheduleId = "other"))))

        val state = ScheduleRunsViewModel(scheduleRepository, configRepository, scheduleId = "s1").uiState.value

        assertThat(state.rows.map { it.id }).containsExactly("r8", "r7").inOrder()
        assertThat(state.hasMore).isFalse()
        assertThat(state.filtered).isTrue()
    }

    @Test
    fun a_server_without_run_history_is_never_asked() = runTest(dispatcher) {
        detected.value = DetectedBackend(version = "0.8.9", classification = BackendBuildClass.OFFICIAL)

        val vm = ScheduleRunsViewModel(scheduleRepository, configRepository, scheduleId = null)
        vm.refresh()

        assertThat(vm.uiState.value.supported).isFalse()
        coVerify(exactly = 0) { scheduleRepository.listRunHistory(any(), any()) }
    }

    @Test
    fun a_failed_read_offers_retry() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(any(), any()) } returns Result.Error(RuntimeException("500"))

        val state = ScheduleRunsViewModel(scheduleRepository, configRepository, scheduleId = null).uiState.value

        assertThat(state.loadFailed).isTrue()
        assertThat(state.isLoading).isFalse()
    }

    @Test
    fun a_pull_reads_the_newest_runs_and_shows_its_spinner_until_they_land() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            Result.Success(ScheduleRunHistory(emptyList()))
        val vm = ScheduleRunsViewModel(scheduleRepository, configRepository, scheduleId = null)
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
        val vm = ScheduleRunsViewModel(scheduleRepository, configRepository, scheduleId = null)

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
}
