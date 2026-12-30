package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.InMemoryActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.insights.InsightsAccess
import com.garfiec.librechat.core.model.insights.InsightsDates
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.InsightsQuery
import com.garfiec.librechat.core.model.insights.InsightsScope
import com.garfiec.librechat.core.network.api.InsightsApi
import com.garfiec.librechat.core.network.api.InsightsRequest
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.junit.Test
import kotlin.time.Instant

class InsightsRepositoryTest {
    private val api = mockk<InsightsApi>()
    private val backend = MutableStateFlow<DetectedBackend?>(null)
    private val configRepository = mockk<ConfigRepository> {
        every { startupConfig } returns MutableStateFlow(StartupConfig(insightsEnabled = true))
        every { detectedBackend } returns backend
    }
    private val account = InMemoryActiveAccountProvider(AccountState.Resolved(ACCOUNT_A))
    private val repository = InsightsRepositoryImpl(api, configRepository, account)

    @Test
    fun `a server with the older insights is not asked`() = runTest {
        assertThat(repository.offered(isAdmin = false).first()).isFalse()
        backend.value = DetectedBackend(version = "0.8.9")
        assertThat(repository.offered(isAdmin = false).first()).isFalse()
        backend.value = DetectedBackend(version = "0.9.0-rc1")
        assertThat(repository.offered(isAdmin = false).first()).isTrue()
    }

    @Test
    fun `scopes belong to the account they were asked for`() = runTest {
        coEvery { api.access() } returns InsightsAccess(access = true, scopes = listOf(InsightsScope.ALL))
        repository.loadScopes()
        assertThat(repository.scopes.first()).containsExactly(InsightsScope.ALL)

        account.set(ACCOUNT_B)
        assertThat(repository.scopes.first()).isEmpty()
    }

    @Test
    fun `a refusal is an answer of no scopes and an outage is not`() = runTest {
        coEvery { api.access() } throws ApiException(404, "Not found")
        assertThat(repository.loadScopes()).isEqualTo(Result.Success(emptyList<String>()))

        coEvery { api.access() } throws ApiException(500, "Down")
        assertThat(repository.loadScopes()).isInstanceOf(Result.Error::class.java)
    }

    @Test
    fun `picked days run from the first one's start to the last one's end`() = runTest {
        val request = slot<InsightsRequest>()
        coEvery { api.overview(capture(request)) } returns InsightsOverview()
        val day = LocalDate(2026, 12, 7)
        repository.overview(InsightsQuery("7d", InsightsDates(day, LocalDate(2026, 12, 8)), "all", null))

        val zone = TimeZone.currentSystemDefault()
        assertThat(request.captured.range).isEqualTo("custom")
        assertThat(Instant.parse(request.captured.from!!)).isEqualTo(day.atStartOfDayIn(zone))
        assertThat(Instant.parse(request.captured.to!!).toLocalDateTime(zone).toString()).isEqualTo("2026-12-08T23:59:59.999")
    }

    private companion object {
        val ACCOUNT_A = AccountId("a")
        val ACCOUNT_B = AccountId("b")
    }
}
