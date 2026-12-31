package com.garfiec.librechat.feature.schedules.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.AgentRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.model.Agent
import com.garfiec.librechat.core.model.events.EventDeadLetter
import com.garfiec.librechat.core.model.events.EventDeadLetterPage
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.feature.schedules.viewmodel.EventSetupNotice.Kind
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventDeadLettersViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val waiting = (1..45).map { EventDeadLetter("d$it", requeueable = true) }.toMutableList()
    private val repository = mockk<EventSetupRepository>()
    private val agentRepository = mockk<AgentRepository>()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        coEvery { repository.access() } returns Result.Success(EventSetupAccess(read = true, manage = true))
        coEvery { repository.deadLetters(any(), any()) } answers {
            Result.Success(EventDeadLetterPage(waiting.drop(secondArg<Int>()).take(firstArg<Int>()), waiting.size))
        }
        coEvery { agentRepository.getAgents(any()) } returns Result.Success(listOf(Agent(id = "a1", name = "Triage")))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = EventDeadLettersViewModel(repository, agentRepository).apply { refresh() }

    @Test
    fun more_load_until_all_are_shown_and_a_return_keeps_them() = runTest(dispatcher) {
        val vm = viewModel()
        assertThat(vm.uiState.value.letters).hasSize(20)

        vm.loadMore()
        vm.loadMore()
        assertThat(vm.uiState.value.letters).hasSize(45)
        assertThat(vm.uiState.value.hasMore).isFalse()

        vm.refresh()
        assertThat(vm.uiState.value.letters).hasSize(45)
    }

    @Test
    fun one_run_again_leaves_the_list_and_a_refusal_says_why() = runTest(dispatcher) {
        val vm = viewModel()
        coEvery { repository.requeueLetter("d1") } answers {
            waiting.removeAt(0)
            Result.Success(Unit)
        }
        vm.repeat(vm.uiState.value.letters.first())
        assertThat(vm.uiState.value.letters.map { it.id }).doesNotContain("d1")
        assertThat(vm.uiState.value.notice?.kind).isEqualTo(Kind.LETTER_REPEATED)

        coEvery { repository.dismissLetter("d2") } returns
            Result.Error(ApiException(409, "", body = """{"code":"DEAD_LETTER_NOT_DISMISSABLE"}"""))
        vm.dismiss(vm.uiState.value.letters.first())
        assertThat(vm.uiState.value.notice?.kind).isEqualTo(Kind.LETTER_NOT_DISMISSABLE)
        assertThat(vm.uiState.value.busyIds).isEmpty()
    }

    @Test
    fun a_failed_read_keeps_what_was_shown() = runTest(dispatcher) {
        val vm = viewModel()
        coEvery { repository.deadLetters(any(), any()) } returns Result.Error(message = "boom")

        vm.refresh()

        assertThat(vm.uiState.value.loadFailed).isTrue()
        assertThat(vm.uiState.value.letters).hasSize(20)
    }
}
