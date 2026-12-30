package com.garfiec.librechat.feature.schedules.viewmodel

import app.cash.turbine.test
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.integration.BackgroundSignInStatus
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.garfiec.librechat.core.model.schedule.Schedule
import com.garfiec.librechat.core.model.schedule.ScheduleCadence
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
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
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleSignInViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()
    private val missing = BackgroundSignInStatus(enabled = true, runs = listOf("automations"))
    private val stored = missing.copy(connected = true, connectedAt = 1_000, expiresAt = 2_000)
    private val repository = mockk<BackgroundSignInRepository>()
    private val config = mockk<ConfigRepository> {
        every { startupConfig } returns MutableStateFlow(StartupConfig(backgroundSignIn = true))
    }
    private val accounts = mockk<ActiveAccountProvider> {
        every { state } returns MutableStateFlow<AccountState>(AccountState.Resolved(AccountId("a")))
    }
    private val users = mockk<UserRepository> {
        coEvery { getUser() } returns Result.Success(User(id = "u", email = "alice@example.com"))
    }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(status: Result<BackgroundSignInStatus>): ScheduleSignInViewModel {
        coEvery { repository.status() } returns status
        return ScheduleSignInViewModel(repository, config, accounts, users)
    }

    private fun needFor(status: Result<BackgroundSignInStatus>) = viewModel(status).uiState.value.need

    @Test
    fun `the sign-in is offered only where schedules run with it`() = runTest(dispatcher) {
        assertThat(needFor(Result.Success(missing))).isEqualTo(ScheduleSignInNeed.MISSING)
        assertThat(needFor(Result.Success(stored))).isEqualTo(ScheduleSignInNeed.ACTIVE)
        assertThat(needFor(Result.Success(missing.copy(runs = listOf("channels"))))).isEqualTo(ScheduleSignInNeed.NONE)
        assertThat(needFor(Result.Success(missing.copy(enabled = false)))).isEqualTo(ScheduleSignInNeed.NONE)
        assertThat(needFor(Result.Error())).isEqualTo(ScheduleSignInNeed.NONE)
    }

    @Test
    fun `a stored sign-in is announced once, and the account is known for a failure`() = runTest(dispatcher) {
        val vm = viewModel(Result.Success(missing))
        coEvery { repository.start() } returns
            Result.Success(McpOAuthLaunch.InApp("", "https://idp.example.com", "https://chat.example.com", emptyList()))
        vm.signedIn.test {
            vm.signIn()
            assertThat(vm.uiState.value.account).isEqualTo("alice@example.com")
            coEvery { repository.status() } returns Result.Success(stored)
            vm.onSignInOutcome(McpOAuthOutcome.Success)
            awaitItem()
            vm.consumeSignedIn()
            vm.refresh()
            expectNoEvents()
        }
        assertThat(vm.uiState.value.need).isEqualTo(ScheduleSignInNeed.ACTIVE)
    }

    @Test
    fun `the end date warns only when no schedule runs before it`() {
        val state = ScheduleSignInUiState(
            need = ScheduleSignInNeed.ACTIVE,
            expiresAt = Instant.parse("2027-01-12T00:00:00Z"),
        )
        val monthly = schedule("2027-02-01T08:00:00.000Z")
        val daily = schedule("2027-01-01T08:00:00.000Z")
        assertThat(state.endsBeforeNextRunOf(listOf(monthly))).isTrue()
        assertThat(state.endsBeforeNextRunOf(listOf(monthly, daily))).isFalse()
        assertThat(state.endsBeforeNextRunOf(listOf(monthly, daily.copy(enabled = false)))).isTrue()
        assertThat(state.copy(need = ScheduleSignInNeed.MISSING).endsBeforeNextRunOf(listOf(monthly))).isFalse()
    }

    private fun schedule(nextRunAt: String) =
        Schedule(id = nextRunAt, cadence = ScheduleCadence.cron("0 8 * * *"), nextRunAt = nextRunAt)
}
