package com.garfiec.librechat.feature.insights.viewmodel

import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.UsageRepository
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.UsageDetail
import com.garfiec.librechat.core.model.insights.UsageItem
import com.garfiec.librechat.core.model.insights.UsageKind
import com.garfiec.librechat.core.model.insights.UsagePage
import com.garfiec.librechat.core.model.insights.UsagePeriod
import com.garfiec.librechat.core.model.insights.UsageRow
import com.garfiec.librechat.core.model.insights.UsageSection
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Before
import org.junit.Test
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class UsageViewModelTest {
    private val repository = FakeUsageRepository()
    private val memory = InsightsMemory(InMemoryActiveAccountProvider())

    @Before
    fun setUp() = Dispatchers.setMain(StandardTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.opened() = UsageViewModel(repository, memory).also { advanceUntilIdle() }

    private val UsageViewModel.ids get() = uiState.value.rows.map { it.itemId }

    @Test
    fun `opens on the period Insights showed, and a change here leaves it alone there`() = runTest {
        memory.state().update { it.copy(filter = InsightsFilter(InsightsPeriod.MONTH)) }
        val viewModel = opened()
        viewModel.setPeriod(InsightsPeriod.WEEK)
        advanceUntilIdle()

        assertThat(repository.requests).containsExactly("MONTH null false 1", "WEEK null false 1").inOrder()
        assertThat(memory.state().value.filter.period).isEqualTo(InsightsPeriod.MONTH)
    }

    @Test
    fun `one kind comes with its totals`() = runTest {
        val viewModel = opened()
        viewModel.setKind(UsageKind.MCP)
        advanceUntilIdle()

        assertThat(repository.requests.last()).isEqualTo("WEEK MCP false 1")
        assertThat(viewModel.uiState.value.totals?.uses).isEqualTo(9)

        viewModel.setKind(null)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.totals).isNull()
    }

    @Test
    fun `pages follow each other, a repeated item is dropped, and so is a kind this app doesn't know`() = runTest {
        repository.pages = { page ->
            val rows = listOf(UsageRow("skill", "same"), UsageRow("skill", "$page"), UsageRow("widget", "w$page"))
            Result.Success(UsagePage(rows, hasMore = page < 2))
        }
        val viewModel = opened()
        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(viewModel.ids).containsExactly("same", "1", "2").inOrder()

        viewModel.loadMore()
        advanceUntilIdle()
        assertThat(repository.requests).hasSize(2)
    }

    @Test
    fun `a failure keeps the rows of the same choice only`() = runTest {
        val viewModel = opened()
        repository.pages = { Result.Error(ApiException(500, "")) }
        viewModel.refresh()
        advanceUntilIdle()
        assertThat(viewModel.ids).containsExactly("1")
        assertThat(viewModel.uiState.value.loadFailed).isTrue()

        viewModel.reverseOrder()
        advanceUntilIdle()
        assertThat(viewModel.ids).isEmpty()
        assertThat(viewModel.uiState.value.loadFailed).isTrue()
    }

    @Test
    fun `an account that may not read it sees no access`() = runTest {
        repository.pages = { REFUSED }
        assertThat(opened().uiState.value.noAccess).isTrue()
    }

    @Test
    fun `a report opens on the page's period, and says when its item is gone`() = runTest {
        val viewModel = opened()
        viewModel.openReport(UsageRow("skill", "s1", "Notes"))
        advanceUntilIdle()
        assertThat(viewModel.report.state.value?.period).isEqualTo(UsagePeriod.Rolling.WEEK)
        assertThat(viewModel.report.state.value?.detail?.uses).isEqualTo(4)

        repository.detail = Result.Error(ApiException(404, ""))
        viewModel.report.setPeriod(UsagePeriod.Rolling.QUARTER)
        advanceUntilIdle()
        assertThat(viewModel.report.state.value?.unavailable).isTrue()

        viewModel.report.close()
        assertThat(viewModel.report.state.value).isNull()
    }

    @Test
    fun `picked days end now at the latest and reach back 90 UTC days`() {
        val now = Instant.parse("2026-12-30T15:00:00Z")
        val zone = TimeZone.of("America/Chicago")
        fun asked(start: LocalDate, end: LocalDate) = InsightsFilter(dates = InsightsDates(start, end)).usagePeriod(now, zone)

        assertThat(asked(LocalDate(2026, 12, 29), LocalDate(2026, 12, 30)))
            .isEqualTo(UsagePeriod.Between(Instant.parse("2026-12-29T06:00:00Z"), now))
        assertThat(asked(LocalDate(2026, 10, 2), LocalDate(2026, 10, 3))).isNotNull()
        assertThat(asked(LocalDate(2026, 10, 1), LocalDate(2026, 10, 3))).isNull()
        assertThat(InsightsFilter(InsightsPeriod.DAY).usagePeriod(now, zone))
            .isEqualTo(UsagePeriod.Between(Instant.parse("2026-12-29T15:00:00Z"), now))
    }
}

internal class FakeUsageRepository : UsageRepository {
    val requests = mutableListOf<String>()
    var pages: (page: Int) -> Result<UsagePage> = { Result.Success(UsagePage(listOf(UsageRow("skill", "$it")), hasMore = true)) }
    var detail: Result<UsageDetail> = Result.Success(UsageDetail(uses = 4))

    override val enabled = flowOf(true)

    override suspend fun item(item: UsageItem, period: UsagePeriod) = detail

    override suspend fun compare(period: UsagePeriod, kind: UsageKind?, leastFirst: Boolean, page: Int): Result<UsagePage> {
        requests += "$period $kind $leastFirst $page"
        delay(1)
        return pages(page)
    }

    override suspend fun sections(period: UsagePeriod): Result<List<UsageSection>> =
        Result.Success(listOf(UsageSection("skill", uses = 3), UsageSection("mcp", uses = 9)))
}
