package com.garfiec.librechat.feature.chat.viewmodel

import com.garfiec.librechat.core.data.repository.BalanceReading
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.model.balance.BalanceDisplay
import com.garfiec.librechat.core.model.balance.summarize
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

class ChatBalanceViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val reading = MutableStateFlow<BalanceReading?>(null)
    private val dismissed = MutableStateFlow<Long?>(null)
    private val status = mockk<BalanceStatus>(relaxed = true) {
        every { reading } returns this@ChatBalanceViewModelTest.reading
        every { lowBalanceDismissedUntil } returns dismissed
        coEvery { dismissLowBalance(any()) } coAnswers { dismissed.value = BalanceStatus.resetKey(firstArg()) }
        coEvery { clearLowBalanceDismissal() } coAnswers { dismissed.value = null }
    }

    private fun readingOf(credits: Double) = BalanceReading(
        Balance(
            tokenCredits = credits,
            autoRefillEnabled = true,
            refillAmount = 1_000.0,
            refillIntervalValue = 1.0,
            refillIntervalUnit = "days",
            lastRefill = "2026-12-10T00:00:00Z",
            refillMode = "reset",
        ).summarize(BalanceDisplay.CREDITS, startBalance = null),
        currency = null,
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the chip shows under 15 percent left and says when it resets`() = runTest(dispatcher) {
        val viewModel = ChatBalanceViewModel(status)
        backgroundScope.launchCollect(viewModel)
        reading.value = readingOf(credits = 100.0)
        advanceUntilIdle()

        val chip = viewModel.state.value.lowBalance
        assertThat(chip?.empty).isFalse()
        assertThat(chip?.percentLeft).isEqualTo(10)
        assertThat(chip?.resetsAt?.reset).isTrue()
        assertThat(viewModel.state.value.reset).isNotNull()

        reading.value = readingOf(credits = 200.0)
        advanceUntilIdle()
        assertThat(viewModel.state.value.lowBalance).isNull()
    }

    @Test
    fun `a dismissed chip stays hidden until the balance recovers`() = runTest(dispatcher) {
        val viewModel = ChatBalanceViewModel(status)
        backgroundScope.launchCollect(viewModel)
        reading.value = readingOf(credits = 0.0)
        advanceUntilIdle()
        assertThat(viewModel.state.value.lowBalance?.empty).isTrue()

        viewModel.dismissLowBalance()
        advanceUntilIdle()
        assertThat(viewModel.state.value.lowBalance).isNull()

        reading.value = readingOf(credits = 900.0)
        advanceUntilIdle()
        coVerify { status.clearLowBalanceDismissal() }
        reading.value = readingOf(credits = 50.0)
        advanceUntilIdle()
        assertThat(viewModel.state.value.lowBalance).isNotNull()
    }

    @Test
    fun `a settled turn reads the balance again`() = runTest(dispatcher) {
        val viewModel = ChatBalanceViewModel(status)
        viewModel.onTurnSettled()
        advanceUntilIdle()
        coVerify(atLeast = 2) { status.refresh(any()) }
    }

    private fun CoroutineScope.launchCollect(viewModel: ChatBalanceViewModel) {
        launch { viewModel.state.collect {} }
    }
}
