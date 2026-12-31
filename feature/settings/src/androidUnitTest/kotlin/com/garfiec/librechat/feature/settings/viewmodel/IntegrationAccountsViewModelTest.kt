package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.EventSetupRepository
import com.garfiec.librechat.core.data.repository.IntegrationsRepository
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.events.EventSetupAccess
import com.garfiec.librechat.core.model.integration.IntegrationAccount
import com.garfiec.librechat.core.model.integration.IntegrationList
import com.garfiec.librechat.core.model.integration.IntegrationProviderAccount
import com.garfiec.librechat.core.model.integration.IntegrationProviderInfo
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

class IntegrationAccountsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<IntegrationsRepository> { every { onSignInEnded() } just runs }
    private val accounts = mockk<ActiveAccountProvider> {
        every { state } returns MutableStateFlow<AccountState>(AccountState.Resolved(AccountId("a")))
    }
    private val eventSetup = mockk<EventSetupRepository>()
    private val config = MutableStateFlow<StartupConfig?>(StartupConfig())
    private val configRepository = mockk<ConfigRepository> { every { startupConfig } returns config }
    private val github =
        IntegrationProviderInfo(provider = "github", host = "github.com", features = listOf("pulls", "events"))
    private val octocat = IntegrationAccount(
        id = "acc1",
        provider = "github",
        account = IntegrationProviderAccount(id = "1", login = "octocat"),
        features = mapOf("pulls" to true),
        defaults = mapOf("pulls" to false),
    )
    private val launch = McpOAuthLaunch.InApp(
        "GitHub",
        "https://github.com/login/oauth/authorize",
        "https://chat.example.com",
        listOf("oauth_csrf=a"),
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel() = IntegrationAccountsViewModel(repository, eventSetup, configRepository, accounts)

    @Test
    fun `a server without the route shows nothing`() = runTest {
        coEvery { repository.list() } returns Result.Error(message = "Not found")
        val vm = viewModel()
        advanceUntilIdle()

        assertThat(vm.uiState.value.visible).isFalse()
        assertThat(vm.uiState.value.notice).isNull()
    }

    @Test
    fun `accounts are named by login and offer the pull request default`() = runTest {
        coEvery { repository.list() } returns Result.Success(IntegrationList(listOf(github), listOf(octocat)))
        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertThat(state.visible).isTrue()
        assertThat(state.canAdd).isTrue()
        val row = state.accounts.single()
        assertThat(row.name).isEqualTo("@octocat")
        assertThat(row.state).isEqualTo(IntegrationAccountState.ACTIVE)
        assertThat(row.servesPulls).isTrue()
        assertThat(row.isPullsDefault).isFalse()
    }

    @Test
    fun `an expired account reconnects with its own offered features only`() = runTest {
        val expired = octocat.copy(status = "expired", features = mapOf("pulls" to true, "events" to true, "packages" to true))
        coEvery { repository.list() } returns Result.Success(IntegrationList(listOf(github), listOf(expired)))
        coEvery { repository.connect("github", "GitHub", listOf("pulls", "events"), "acc1") } returns Result.Success(launch)
        val vm = viewModel()
        advanceUntilIdle()
        assertThat(vm.uiState.value.accounts.single().canReconnect).isTrue()

        vm.reconnect("acc1")
        advanceUntilIdle()

        assertThat(vm.uiState.value.signIn).isEqualTo(launch)
        vm.onSignInOutcome(McpOAuthOutcome.Error("callback_failed"))
        advanceUntilIdle()
        assertThat(vm.uiState.value.signIn).isNull()
        assertThat(vm.uiState.value.notice).isEqualTo(IntegrationAccountsNotice.CONNECT_FAILED)
    }

    @Test
    fun `a disconnect asks first, then removes the account`() = runTest {
        coEvery { repository.list() } returns Result.Success(IntegrationList(listOf(github), listOf(octocat)))
        coEvery { repository.disconnect("acc1") } returns Result.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()

        vm.requestDisconnect("acc1")
        advanceUntilIdle()
        assertThat(vm.uiState.value.confirmingDisconnect?.id).isEqualTo("acc1")
        coEvery { repository.list() } returns Result.Success(IntegrationList(listOf(github), emptyList()))
        vm.confirmDisconnect()
        advanceUntilIdle()

        coVerify { repository.disconnect("acc1") }
        assertThat(vm.uiState.value.confirmingDisconnect).isNull()
        assertThat(vm.uiState.value.accounts).isEmpty()
        assertThat(vm.uiState.value.visible).isTrue()
    }

    @Test
    fun `event connections are offered to whoever may see them`() = runTest {
        coEvery { repository.list() } returns Result.Error(message = "Not found")
        coEvery { eventSetup.access() } returns Result.Success(EventSetupAccess(read = true))
        val off = viewModel()
        advanceUntilIdle()
        assertThat(off.uiState.value.eventConnections).isFalse()
        coVerify(exactly = 0) { eventSetup.access() }

        config.value = StartupConfig(agentEventsEnabled = true)
        val on = viewModel()
        advanceUntilIdle()
        assertThat(on.uiState.value.eventConnections).isTrue()

        coEvery { eventSetup.access() } returns Result.Success(EventSetupAccess())
        on.refresh()
        advanceUntilIdle()
        assertThat(on.uiState.value.eventConnections).isFalse()
    }
}
