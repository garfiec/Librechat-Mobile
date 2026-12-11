package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.SessionHandoffRepository
import com.garfiec.librechat.core.model.handoff.HandoffConfirmation
import com.garfiec.librechat.core.model.handoff.HandoffDraft
import com.garfiec.librechat.core.model.handoff.HandoffProposal
import com.garfiec.librechat.core.model.handoff.HandoffReceipt
import com.garfiec.librechat.core.model.handoff.HandoffTranscriptMessage
import com.garfiec.librechat.feature.chat.util.HandoffSelection
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionHandoffViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<SessionHandoffRepository>()
    private val selection = HandoffSelection(anchor = "m2", lineage = listOf("m1", "m2"))
    private val writer = HandoffAgentOption("agent_writer", "Writer", null)

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun drafted(): SessionHandoffViewModel = SessionHandoffViewModel(repository).apply {
        bind("c1", selection, listOf(writer))
        selectTarget("agent_writer")
        updateInput("Take it from here")
    }

    private fun proposal(rows: List<String> = listOf("m1", "m2")) = Result.Success(
        HandoffProposal(id = "p1", messages = rows.map { HandoffTranscriptMessage(messageId = it, isCreatedByUser = it == "m1") }),
    )

    @Test
    fun a_review_reads_the_branch_on_screen_and_copies_nothing() = runTest(dispatcher) {
        coEvery { repository.propose(any()) } returns proposal()
        val vm = drafted()

        vm.review()
        advanceUntilIdle()

        coVerify { repository.propose(HandoffDraft("c1", "m2", listOf("m1", "m2"), "agent_writer", "Take it from here")) }
        assertThat(vm.uiState.value.review?.proposalId).isEqualTo("p1")
        coVerify(exactly = 0) { repository.confirm(any(), any()) }
    }

    @Test
    fun a_transcript_that_is_not_the_branch_on_screen_is_not_offered_for_confirmation() = runTest(dispatcher) {
        coEvery { repository.propose(any()) } returns proposal(listOf("m1"))
        val vm = drafted()

        vm.review()
        advanceUntilIdle()

        assertThat(vm.uiState.value.review).isNull()
        assertThat(vm.uiState.value.draftError).isEqualTo(HandoffDraftError.TRANSCRIPT_MISMATCH)
    }

    @Test
    fun a_confirmed_copy_opens_once_its_receipt_names_it() = runTest(dispatcher) {
        coEvery { repository.propose(any()) } returns proposal()
        coEvery { repository.confirm("p1", "Take it from here") } returns
            Result.Success(HandoffConfirmation(status = "started", conversationId = "c2"))
        coEvery { repository.receipt("p1") } returnsMany listOf(
            Result.Success(HandoffReceipt(status = "pending")),
            Result.Success(HandoffReceipt(status = "copied", conversationId = "c2")),
        )
        val vm = drafted()
        vm.review()
        advanceUntilIdle()

        vm.confirm()
        advanceUntilIdle()

        val status = vm.uiState.value.status!!
        assertThat(status.outcome).isEqualTo(HandoffOutcome.ADMITTED)
        assertThat(status.conversationId).isEqualTo("c2")
        assertThat(vm.uiState.value.pendingOpen).isEqualTo("c2")
        vm.onOpened()
        assertThat(vm.uiState.value.pendingOpen).isNull()
    }

    @Test
    fun an_unknown_outcome_is_never_confirmed_again() = runTest(dispatcher) {
        coEvery { repository.propose(any()) } returns proposal()
        coEvery { repository.confirm(any(), any()) } returns Result.Error(ApiException(statusCode = 503, message = "x"))
        val vm = drafted()
        vm.review()
        advanceUntilIdle()

        vm.confirm()
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.confirm(any(), any()) }
        assertThat(vm.uiState.value.status?.text).isEqualTo(HandoffStatusText.UNCONFIRMED)
    }

    @Test
    fun a_refusal_that_retired_the_proposal_lets_the_user_start_fresh() = runTest(dispatcher) {
        coEvery { repository.propose(any()) } returns proposal()
        coEvery { repository.confirm(any(), any()) } returns Result.Error(
            ApiException(statusCode = 403, message = "x", body = """{"code":"HANDOFF_DENIED","freshProposal":true}"""),
        )
        val vm = drafted()
        vm.review()
        advanceUntilIdle()
        vm.confirm()
        advanceUntilIdle()
        assertThat(vm.uiState.value.status?.text).isEqualTo(HandoffStatusText.REFUSED)

        vm.startFresh()

        assertThat(vm.uiState.value.status).isNull()
        assertThat(vm.uiState.value.review).isNull()
    }

    @Test
    fun a_copy_found_after_the_sheet_closed_waits_for_the_user() = runTest(dispatcher) {
        coEvery { repository.propose(any()) } returns proposal()
        coEvery { repository.confirm(any(), any()) } returns Result.Success(HandoffConfirmation(copied = "c2"))
        coEvery { repository.receipt(any()) } returns Result.Success(HandoffReceipt(status = "copied", conversationId = "c2"))
        val vm = drafted()
        vm.review()
        advanceUntilIdle()

        vm.confirm()
        vm.onSheetClosed()
        advanceUntilIdle()

        assertThat(vm.uiState.value.pendingOpen).isNull()
        assertThat(vm.uiState.value.status?.conversationId).isEqualTo("c2")
        assertThat(vm.uiState.value.status?.outcome).isEqualTo(HandoffOutcome.COPIED)
    }
}
