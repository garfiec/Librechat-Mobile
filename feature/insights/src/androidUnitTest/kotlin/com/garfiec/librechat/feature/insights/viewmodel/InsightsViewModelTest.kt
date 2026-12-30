package com.garfiec.librechat.feature.insights.viewmodel

import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.InsightsRepository
import com.garfiec.librechat.core.model.insights.InsightsAgent
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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
    private val filters = InsightsFilterMemory(InMemoryActiveAccountProvider())

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `opens on the last week of the widest scope`() = runTest {
        val state = InsightsViewModel(repository, filters).also { advanceUntilIdle() }.uiState.value

        assertThat(repository.requests).containsExactly("7d all null")
        assertThat(state.overview).isNotNull()
        assertThat(state.agents).containsExactly(AGENT)
        assertThat(state.isLoading).isFalse()
    }

    @Test
    fun `a new choice keeps the old figures until its own arrive`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
        viewModel.setPeriod(InsightsPeriod.MONTH)
        runCurrent()
        assertThat(viewModel.uiState.value.isStale).isTrue()

        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isStale).isFalse()
        assertThat(repository.requests.last()).isEqualTo("30d all null")
    }

    @Test
    fun `picked days replace the period until one is picked again`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
        viewModel.setDates(InsightsDates(LocalDate(2026, 12, 7), LocalDate(2026, 12, 18)))
        advanceUntilIdle()
        viewModel.setPeriod(InsightsPeriod.WEEK)
        advanceUntilIdle()

        assertThat(repository.requests).containsExactly("7d all null", "2026-12-07/2026-12-18 all null", "7d all null").inOrder()
        assertThat(viewModel.uiState.value.filter.dates).isNull()
    }

    @Test
    fun `the latest choice wins`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
        viewModel.setPeriod(InsightsPeriod.MONTH)
        runCurrent()
        viewModel.setPeriod(InsightsPeriod.DAY)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.answered?.period).isEqualTo(InsightsPeriod.DAY)
    }

    @Test
    fun `a failed refresh keeps the figures and says so`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
        repository.answer = { Result.Error(message = "offline") }
        viewModel.refresh()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.overview).isNotNull()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
        assertThat(viewModel.uiState.value.isRefreshing).isFalse()
    }

    @Test
    fun `a failed new choice does not show another choice's figures`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
        repository.answer = { Result.Error(message = "offline") }
        viewModel.setPeriod(InsightsPeriod.MONTH)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.overview).isNull()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
    }

    @Test
    fun `an agent that is no longer readable falls back to the widest scope`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
        repository.answer = { if (it != null) REFUSED else Result.Success(InsightsOverview()) }
        viewModel.setFocus(InsightsFocus(InsightsScope.AGENTS, AGENT.id))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.focus).isEqualTo(InsightsFocus(InsightsScope.ALL))
        assertThat(viewModel.uiState.value.overview).isNotNull()
        assertThat(viewModel.uiState.value.noAccess).isFalse()
    }

    @Test
    fun `losing every scope says there is no access`() = runTest {
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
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
        val viewModel = InsightsViewModel(repository, filters).also { advanceUntilIdle() }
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
        InsightsViewModel(repository, filters).setPeriod(InsightsPeriod.DAY)
        advanceUntilIdle()

        assertThat(InsightsViewModel(repository, filters).uiState.value.filter.period).isEqualTo(InsightsPeriod.DAY)
    }

    private class FakeInsightsRepository : InsightsRepository {
        var held = listOf(InsightsScope.ALL, InsightsScope.AGENTS)
        var answer: (agentId: String?) -> Result<InsightsOverview> = { Result.Success(InsightsOverview(agents = listOf(AGENT))) }
        val requests = mutableListOf<String>()

        override val scopes: Flow<List<String>> get() = flowOf(held)
        override fun offered(isAdmin: Boolean): Flow<Boolean> = flowOf(true)
        override suspend fun loadScopes(): Result<List<String>> = Result.Success(held)

        override suspend fun overview(
            range: String,
            dates: InsightsDates?,
            scope: String,
            agentId: String?,
        ): Result<InsightsOverview> {
            requests += "${dates?.let { "${it.start}/${it.end}" } ?: range} $scope $agentId"
            delay(1)
            return answer(agentId)
        }
    }

    private companion object {
        val AGENT = InsightsAgent("agent_1", "Researcher")
        val REFUSED = Result.Error(ApiException(403, "Forbidden"))
    }
}
