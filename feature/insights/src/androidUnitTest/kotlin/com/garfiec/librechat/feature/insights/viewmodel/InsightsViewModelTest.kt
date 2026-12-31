package com.garfiec.librechat.feature.insights.viewmodel

import androidx.lifecycle.ViewModelStore
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InsightsViewModelTest {
    private val repository = FakeInsightsRepository()
    private val account = InMemoryActiveAccountProvider()
    private val memory = InsightsMemory(account)

    private val userRepository = mockk<UserRepository>()

    private fun insights(focus: InsightsFocus? = null, reload: Boolean = true) =
        InsightsViewModel(repository, memory, FakeUsageRepository(), userRepository, focus, reload)

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `offers usage to the admin role alone`() = runTest {
        for ((role, offered) in listOf("ADMIN" to true, "ANALYST" to false)) {
            coEvery { userRepository.getUser() } returns Result.Success(User(email = "someone@example.com", role = role))
            val viewModel = insights()
            backgroundScope.launch { viewModel.offersUsage.collect {} }
            advanceUntilIdle()
            assertThat(viewModel.offersUsage.value).isEqualTo(offered)
        }
    }

    @Test
    fun `opens on the last week of the widest scope`() = runTest {
        val state = insights().also { advanceUntilIdle() }.uiState.value

        assertThat(repository.requests).containsExactly("7d all null")
        assertThat(state.overview).isNotNull()
        assertThat(state.agents).containsExactly(AGENT)
        assertThat(state.isLoading).isFalse()
    }

    @Test
    fun `a new choice keeps the old figures until its own arrive`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        viewModel.setPeriod(InsightsPeriod.MONTH)
        runCurrent()
        assertThat(viewModel.uiState.value.isStale).isTrue()

        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isStale).isFalse()
        assertThat(repository.requests.last()).isEqualTo("30d all null")
    }

    @Test
    fun `picked days replace the period until one is picked again`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        viewModel.setDates(InsightsDates(LocalDate(2026, 12, 7), LocalDate(2026, 12, 18)))
        advanceUntilIdle()
        viewModel.setPeriod(InsightsPeriod.WEEK)
        advanceUntilIdle()

        assertThat(repository.requests).containsExactly("7d all null", "2026-12-07/2026-12-18 all null", "7d all null").inOrder()
        assertThat(viewModel.uiState.value.filter.dates).isNull()
    }

    @Test
    fun `the latest choice wins`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        viewModel.setPeriod(InsightsPeriod.MONTH)
        runCurrent()
        viewModel.setPeriod(InsightsPeriod.DAY)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.answered?.period).isEqualTo(InsightsPeriod.DAY)
    }

    @Test
    fun `a failed refresh keeps the figures and says so`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        repository.answer = { Result.Error(message = "offline") }
        viewModel.refresh()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.overview).isNotNull()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
        assertThat(viewModel.uiState.value.isRefreshing).isFalse()
    }

    @Test
    fun `a failed new choice does not show another choice's figures`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        repository.answer = { Result.Error(message = "offline") }
        viewModel.setPeriod(InsightsPeriod.MONTH)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.overview).isNull()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
    }

    @Test
    fun `an agent that is no longer readable falls back to the widest scope`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        repository.answer = { if (it != null) REFUSED else Result.Success(InsightsOverview()) }
        viewModel.setFocus(InsightsFocus(InsightsScope.AGENTS, AGENT.id))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.focus).isEqualTo(InsightsFocus(InsightsScope.ALL))
        assertThat(viewModel.uiState.value.overview).isNotNull()
        assertThat(viewModel.uiState.value.noAccess).isFalse()
    }

    @Test
    fun `losing every scope says there is no access`() = runTest {
        val viewModel = insights().also { advanceUntilIdle() }
        repository.answer = { REFUSED }
        repository.held = emptyList()
        viewModel.refresh()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.noAccess).isTrue()
        assertThat(viewModel.uiState.value.overview).isNull()
    }

    @Test
    fun `a failed refresh after losing access reads as a failure`() = runTest {
        repository.held = emptyList()
        val viewModel = insights().also { advanceUntilIdle() }
        assertThat(viewModel.uiState.value.noAccess).isTrue()

        repository.held = listOf(InsightsScope.ALL)
        repository.answer = { Result.Error(ApiException(500, "Down")) }
        viewModel.refresh()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.noAccess).isFalse()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
    }

    @Test
    fun `the choice survives leaving the screen`() = runTest {
        insights().setPeriod(InsightsPeriod.DAY)
        advanceUntilIdle()

        assertThat(insights().uiState.value.filter.period).isEqualTo(InsightsPeriod.DAY)
    }

    @Test
    fun `reopening shows the last figures while new ones load, and a page about them asks for none`() = runTest {
        insights().also { advanceUntilIdle() }
        insights(reload = false).also { advanceUntilIdle() }
        assertThat(repository.requests).hasSize(1)

        val reopened = insights()
        assertThat(reopened.uiState.value.overview).isNotNull()
        advanceUntilIdle()
        assertThat(repository.requests).hasSize(2)
    }

    @Test
    fun `leaving a page mid-refresh ends the refresh for the page under it`() = runTest {
        val overview = insights().also { advanceUntilIdle() }
        val store = ViewModelStore()
        insights(reload = false).also { store.put("people", it) }.refresh()
        assertThat(overview.uiState.value.isRefreshing).isTrue()

        store.clear()
        advanceUntilIdle()

        assertThat(overview.uiState.value.isRefreshing).isFalse()
    }

    @Test
    fun `a link replaces the scope and keeps the period`() = runTest {
        insights().setPeriod(InsightsPeriod.DAY)
        insights(InsightsFocus(InsightsScope.AGENTS, AGENT.id)).also { advanceUntilIdle() }

        assertThat(repository.requests.last()).isEqualTo("24h agents agent_1")
    }

    @Test
    fun `each account has its own figures`() = runTest {
        insights()
        account.set(AccountId("b"))
        advanceUntilIdle()

        assertThat(memory.state().value.overview).isNull()
    }
}
