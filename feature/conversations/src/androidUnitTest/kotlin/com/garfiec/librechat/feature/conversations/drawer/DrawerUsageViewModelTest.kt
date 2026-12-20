package com.garfiec.librechat.feature.conversations.drawer

import com.garfiec.librechat.core.data.repository.BalanceReading
import com.garfiec.librechat.core.data.repository.BalanceStatus
import com.garfiec.librechat.core.model.Balance
import com.garfiec.librechat.core.model.balance.BalanceDisplay
import com.garfiec.librechat.core.model.balance.BalanceTone
import com.garfiec.librechat.core.model.balance.UsageFigure
import com.garfiec.librechat.core.model.balance.UsageUnit
import com.garfiec.librechat.core.model.balance.summarize
import com.google.common.truth.Truth.assertThat
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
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
import kotlin.time.Duration.Companion.seconds

class DrawerUsageViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val reading = MutableStateFlow<BalanceReading?>(null)
    private val status = mockk<BalanceStatus>(relaxed = true) {
        every { reading } returns this@DrawerUsageViewModelTest.reading
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the row reads the summary and hides without one`() = runTest(dispatcher) {
        val viewModel = DrawerUsageViewModel(status)
        backgroundScope.launch { viewModel.usage.collect {} }
        advanceUntilIdle()
        assertThat(viewModel.usage.value).isNull()

        val balance = Balance(tokenCredits = 50.0, autoRefillEnabled = true, refillAmount = 1_000.0)
        reading.value = BalanceReading(balance.summarize(BalanceDisplay.CREDITS, startBalance = null), currency = null)
        advanceUntilIdle()

        val usage = viewModel.usage.value
        assertThat(usage?.figure).isEqualTo(UsageFigure(UsageUnit.CREDITS_USED, amount = 950.0))
        assertThat(usage?.usedPercent).isEqualTo(95)
        assertThat(usage?.tone).isEqualTo(BalanceTone.WARNING)
    }

    @Test
    fun `opening the drawer reads a balance older than 30 seconds`() = runTest(dispatcher) {
        DrawerUsageViewModel(status).onDrawerShown()
        advanceUntilIdle()
        coVerify { status.refresh(30.seconds) }
    }
}
