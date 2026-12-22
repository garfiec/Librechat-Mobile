package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.ConversationRepository
import com.garfiec.librechat.core.data.repository.MessageRepository
import com.garfiec.librechat.core.data.repository.ScheduleRepository
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Conversation
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.PendingActionPayload
import com.garfiec.librechat.core.model.PendingActionTypes
import com.garfiec.librechat.core.model.StreamEvent
import com.garfiec.librechat.core.model.ToolApprovalDecisions
import com.garfiec.librechat.core.model.ToolApprovalRequest
import com.garfiec.librechat.core.model.ToolReviewConfig
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.request.ToolApprovalResolution
import com.garfiec.librechat.core.model.schedule.FixedSchedulePause
import com.garfiec.librechat.core.model.schedule.FixedScheduleStop
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.garfiec.librechat.core.model.schedule.ScheduleRunEntry
import com.garfiec.librechat.core.model.schedule.ScheduleRunHistory
import com.garfiec.librechat.core.model.schedule.ScheduleRunStatus
import com.garfiec.librechat.feature.chat.components.PausePanelAutoAdvance
import com.garfiec.librechat.feature.chat.util.ToolDecisionDraft
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Clock
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class FixedRunReviewViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val scheduleRepository = mockk<ScheduleRepository>()
    private val messageRepository = mockk<MessageRepository>()
    private val conversationRepository = mockk<ConversationRepository>()
    private val detected = MutableStateFlow<DetectedBackend?>(null)
    private val configRepository = mockk<ConfigRepository> { every { detectedBackend } returns detected }
    private val now = Instant.parse("2026-12-10T09:05:00Z")
    private val clock = object : Clock {
        override fun now() = this@FixedRunReviewViewModelTest.now
    }
    private val later = now.toEpochMilliseconds() + 3_600_000

    private val pause = FixedSchedulePause(
        conversationId = "c1",
        scheduledFor = "2026-12-10T09:00:00Z",
        agentId = "agent_1",
        generationCreatedAt = 1,
        actionId = "act_1",
        expiresAt = later,
        payload = PendingActionPayload(
            type = PendingActionTypes.TOOL_APPROVAL,
            actionRequests = listOf(ToolApprovalRequest(name = "send", toolCallId = "call_1")),
            reviewConfigs = listOf(
                ToolReviewConfig(toolCallId = "call_1", allowedDecisions = listOf("approve", "reject")),
            ),
        ),
        approvalRef = "ref-a",
    )
    private val stopTarget =
        FixedScheduleStop(conversationId = "c1", stopRef = "ref-s", expiresAt = later, paused = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { scheduleRepository.getFixedRunPause("run_1") } returns Result.Success(pause)
        coEvery { scheduleRepository.getFixedRunStop("run_1") } returns Result.Success(stopTarget)
        coEvery { messageRepository.getMessages("c1", toolPreviews = true) } returns Result.Success(emptyList())
        coEvery { scheduleRepository.getSchedule("s1") } returns Result.Success(
            Schedule(id = "s1", name = "Daily PR digest", cadence = ScheduleCadence.structured(frequency = "daily", hour = 9, minute = 0)),
        )
        every { conversationRepository.observeConversation("c1") } returns flowOf(null)
        coEvery { conversationRepository.fetchConversationUncached("c1") } returns
            Result.Success(Conversation(conversationId = "c1", title = "Release notes"))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(runId: String? = "run_1") =
        FixedRunReviewViewModel(
            scheduleRepository,
            messageRepository,
            conversationRepository,
            configRepository,
            FixedRunTarget("s1", "c1", runId),
            clock,
        )

    @Test
    fun a_generating_run_streams_its_reply_and_refreshes_the_chat_when_it_ends() = runTest(dispatcher) {
        detected.value = DetectedBackend(version = "0.8.10-rc1", classification = BackendBuildClass.RC)
        coEvery { scheduleRepository.getFixedRunPause("run_1") } returns Result.Error(ApiException(404, "gone"), "gone")
        coEvery { scheduleRepository.getFixedRunStop("run_1") } returns Result.Success(stopTarget.copy(paused = false))
        every { scheduleRepository.followFixedRun("run_1") } returns flowOf(
            StreamEvent.Sync(listOf(MessageContentPart(type = ContentType.TEXT, text = "Hel"))),
            StreamEvent.ContentDelta("lo"),
            StreamEvent.Final(responseMessage = Message(messageId = "m1", text = "Hello", conversationId = "c1")),
        )

        val vm = viewModel()
        advanceUntilIdle()

        assertThat(vm.uiState.value.live).isEqualTo(FixedRunLive(output = "Hello", end = FixedRunLiveEnd.Complete))
        coVerify { messageRepository.getMessages("c1", toolPreviews = true) }
    }

    @Test
    fun a_run_that_ended_before_attaching_asks_for_a_check() = runTest(dispatcher) {
        detected.value = DetectedBackend(version = "0.8.10-rc1", classification = BackendBuildClass.RC)
        coEvery { scheduleRepository.getFixedRunPause("run_1") } returns Result.Error(ApiException(404, "gone"), "gone")
        coEvery { scheduleRepository.getFixedRunStop("run_1") } returns Result.Success(stopTarget.copy(paused = false))
        every { scheduleRepository.followFixedRun("run_1") } returns emptyFlow()

        val vm = viewModel()
        advanceUntilIdle()

        assertThat(vm.uiState.value.live?.end).isEqualTo(FixedRunLiveEnd.Reconcile)
    }

    @Test
    fun the_header_names_the_schedule_and_the_chat_it_posts_into() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.uiState.value.scheduleName).isEqualTo("Daily PR digest")
        assertThat(vm.uiState.value.chatTitle).isEqualTo("Release notes")
        vm.check()
        assertThat(vm.uiState.value.scheduleName).isEqualTo("Daily PR digest")
    }

    @Test
    fun a_notification_finds_the_waiting_run_in_the_history_and_shows_its_pause() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns Result.Success(
            ScheduleRunHistory(
                listOf(
                    ScheduleRunEntry(id = "run_2", scheduleId = "s2", status = ScheduleRunStatus.REQUIRES_ACTION),
                    ScheduleRunEntry(id = "run_1", scheduleId = "s1", status = ScheduleRunStatus.REQUIRES_ACTION, conversationId = "c1"),
                ),
            ),
        )

        val vm = viewModel(runId = null)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertThat(state.phase).isEqualTo(FixedRunReviewPhase.Ready)
        assertThat(state.showsApproval).isTrue()
        assertThat(state.pendingAction?.actionId).isEqualTo("act_1")
        assertThat(state.stop).isEqualTo(FixedRunStop.Available)
    }

    @Test
    fun no_waiting_run_in_the_history_is_unavailable() = runTest(dispatcher) {
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns Result.Success(
            ScheduleRunHistory(listOf(ScheduleRunEntry(id = "run_1", scheduleId = "s1", status = ScheduleRunStatus.SUCCESS))),
        )

        val vm = viewModel(runId = null)
        advanceUntilIdle()

        assertThat(vm.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Unavailable)
        coVerify(exactly = 0) { scheduleRepository.getFixedRunPause(any()) }
    }

    @Test
    fun a_pause_already_resolved_is_unavailable_while_another_failure_offers_retry() = runTest(dispatcher) {
        coEvery { scheduleRepository.getFixedRunPause("run_1") } returns
            Result.Error(ApiException(statusCode = 404, message = "not found"))
        val gone = viewModel()
        advanceUntilIdle()
        assertThat(gone.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Unavailable)

        coEvery { scheduleRepository.getFixedRunPause("run_1") } returns
            Result.Error(ApiException(statusCode = 503, message = "busy"))
        val failed = viewModel()
        advanceUntilIdle()
        assertThat(failed.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Failed)
    }

    @Test
    fun approving_the_last_call_sends_the_decisions_with_the_pause() = runTest(dispatcher) {
        coEvery { scheduleRepository.resumeFixedRun(pause, any()) } returns Result.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()

        vm.onPickDecision("call_1", ToolDecisionDraft(decision = ToolApprovalDecisions.APPROVE), PausePanelAutoAdvance.AdvanceOrSubmit)
        advanceUntilIdle()

        coVerify {
            scheduleRepository.resumeFixedRun(
                pause,
                listOf(ToolApprovalResolution(toolCallId = "call_1", decision = ToolApprovalDecisions.APPROVE)),
            )
        }
        assertThat(vm.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Submitted)
    }

    @Test
    fun after_a_decision_the_chat_is_read_again_now_and_once_the_run_ends() = runTest(dispatcher) {
        coEvery { scheduleRepository.resumeFixedRun(pause, any()) } returns Result.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()
        coEvery { scheduleRepository.getFixedRunStop("run_1") } returns Result.Success(stopTarget.copy(paused = false))

        vm.submit(listOf(ToolApprovalResolution(toolCallId = "call_1", decision = ToolApprovalDecisions.APPROVE)))
        advanceTimeBy(1_000)
        coVerify(exactly = 1) { messageRepository.getMessages("c1", toolPreviews = true) }
        assertThat(vm.uiState.value.running).isTrue()

        coEvery { scheduleRepository.getFixedRunStop("run_1") } returns
            Result.Error(ApiException(statusCode = 404, message = "not found"))
        advanceUntilIdle()

        coVerify(exactly = 2) { messageRepository.getMessages("c1", toolPreviews = true) }
        assertThat(vm.uiState.value.running).isFalse()
    }

    @Test
    fun shown_again_after_a_followed_decision_the_review_finds_the_newest_pause() = runTest(dispatcher) {
        fun history(vararg runs: ScheduleRunEntry) = Result.Success(ScheduleRunHistory(runs.toList()))
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns
            history(ScheduleRunEntry(id = "run_1", scheduleId = "s1", status = ScheduleRunStatus.REQUIRES_ACTION, conversationId = "c1"))
        coEvery { scheduleRepository.resumeFixedRun(pause, any()) } returns Result.Success(Unit)
        val vm = viewModel(runId = null)
        vm.onShown()
        advanceUntilIdle()
        vm.submit(listOf(ToolApprovalResolution(toolCallId = "call_1", decision = ToolApprovalDecisions.APPROVE)))
        advanceUntilIdle()
        assertThat(vm.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Submitted)

        val next = pause.copy(actionId = "act_2", approvalRef = "ref-b")
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns history(
            ScheduleRunEntry(id = "run_2", scheduleId = "s1", status = ScheduleRunStatus.REQUIRES_ACTION, conversationId = "c1"),
            ScheduleRunEntry(id = "run_1", scheduleId = "s1", status = ScheduleRunStatus.SUCCESS, conversationId = "c1"),
        )
        coEvery { scheduleRepository.getFixedRunPause("run_2") } returns Result.Success(next)
        coEvery { scheduleRepository.getFixedRunStop("run_2") } returns Result.Success(stopTarget)
        vm.onShown()
        advanceUntilIdle()

        assertThat(vm.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Ready)
        assertThat(vm.uiState.value.pendingAction?.actionId).isEqualTo("act_2")
        vm.onShown()
        advanceUntilIdle()
        coVerify(exactly = 1) { scheduleRepository.getFixedRunPause("run_2") }
    }

    @Test
    fun shown_again_after_a_decision_with_no_newer_run_the_review_keeps_its_outcome() = runTest(dispatcher) {
        fun history(status: String) = Result.Success(
            ScheduleRunHistory(listOf(ScheduleRunEntry(id = "run_1", scheduleId = "s1", status = status, conversationId = "c1"))),
        )
        coEvery { scheduleRepository.listRunHistory(null, any()) } returns history(ScheduleRunStatus.REQUIRES_ACTION)
        coEvery { scheduleRepository.resumeFixedRun(pause, any()) } returns Result.Success(Unit)
        val vm = viewModel(runId = null)
        vm.onShown()
        advanceUntilIdle()
        vm.submit(listOf(ToolApprovalResolution(toolCallId = "call_1", decision = ToolApprovalDecisions.APPROVE)))
        advanceUntilIdle()

        coEvery { scheduleRepository.listRunHistory(null, any()) } returns history(ScheduleRunStatus.SUCCESS)
        vm.onShown()
        advanceUntilIdle()

        assertThat(vm.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Submitted)
        coVerify(exactly = 1) { scheduleRepository.getFixedRunPause("run_1") }
    }

    @Test
    fun an_expired_pause_is_not_sent() = runTest(dispatcher) {
        coEvery { scheduleRepository.getFixedRunPause("run_1") } returns
            Result.Success(pause.copy(expiresAt = now.toEpochMilliseconds() - 1))
        val vm = viewModel()
        advanceUntilIdle()

        vm.submit(listOf(ToolApprovalResolution(toolCallId = "call_1", decision = ToolApprovalDecisions.REJECT)))
        advanceUntilIdle()

        assertThat(vm.uiState.value.phase).isEqualTo(FixedRunReviewPhase.Unavailable)
        coVerify(exactly = 0) { scheduleRepository.resumeFixedRun(any(), any()) }
    }

    @Test
    fun stop_sends_the_stop_reference_once() = runTest(dispatcher) {
        coEvery { scheduleRepository.stopFixedRun("run_1", stopTarget) } returns Result.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()

        vm.stop()
        vm.stop()
        advanceUntilIdle()

        assertThat(vm.uiState.value.stop).isEqualTo(FixedRunStop.Stopped)
        assertThat(vm.uiState.value.showsApproval).isFalse()
        coVerify(exactly = 1) { scheduleRepository.stopFixedRun("run_1", stopTarget) }
    }
}
