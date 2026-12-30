package com.garfiec.librechat.feature.settings.viewmodel

import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.BackgroundSignInRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.integration.BackgroundSignInFailure
import com.garfiec.librechat.core.model.integration.BackgroundSignInStatus
import com.garfiec.librechat.core.model.mcp.McpOAuthErrorCode
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.model.mcp.McpOAuthOutcome
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundSignInViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val launch = McpOAuthLaunch.InApp("", "https://idp/authorize", "https://chat.example.com", listOf("background_sign_in=f"))
    private val none = BackgroundSignInStatus(enabled = true, runs = listOf("channels", "automations", "later"))
    private val stored = none.copy(connected = true, connectedAt = 1_000, expiresAt = 1_798_761_600_000)
    private val repository = mockk<BackgroundSignInRepository> {
        coEvery { status() } returns Result.Success(none)
        coEvery { start() } returns Result.Success(launch)
        coEvery { webPageUrl() } returns "https://chat.example.com/background-sign-in"
    }
    private val startupConfig = MutableStateFlow<StartupConfig?>(StartupConfig(backgroundSignIn = true))
    private val config = mockk<ConfigRepository> {
        every { startupConfig } returns this@BackgroundSignInViewModelTest.startupConfig
    }
    private val account = MutableStateFlow<AccountState>(AccountState.Resolved(AccountId("a")))
    private val accounts = mockk<ActiveAccountProvider> { every { state } returns account }

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.viewModel() = BackgroundSignInViewModel(repository, config, accounts).also { runCurrent() }

    private fun TestScope.attempt(vm: BackgroundSignInViewModel, outcome: McpOAuthOutcome): BackgroundSignInUiState {
        vm.signIn()
        runCurrent()
        assertThat(vm.uiState.value.signIn).isEqualTo(launch)
        vm.onSignInOutcome(outcome)
        runCurrent()
        return vm.uiState.value
    }

    private fun statusIs(status: BackgroundSignInStatus) = coEvery { repository.status() } returns Result.Success(status)

    @Test
    fun `nothing is asked while the server doesn't advertise it`() = runTest(dispatcher) {
        startupConfig.value = StartupConfig()
        val vm = viewModel()
        vm.refresh()
        runCurrent()
        assertThat(vm.uiState.value.visible).isFalse()
        coVerify(exactly = 0) { repository.status() }
    }

    @Test
    fun `a user who may not store one sees no row`() = runTest(dispatcher) {
        statusIs(BackgroundSignInStatus())
        assertThat(viewModel().uiState.value.visible).isFalse()
    }

    @Test
    fun `a failed read says so instead of not signed in`() = runTest(dispatcher) {
        coEvery { repository.status() } returns Result.Error()
        val vm = viewModel()
        assertThat(vm.uiState.value.visible).isTrue()
        assertThat(vm.uiState.value.status).isEqualTo(BackgroundSignInRowStatus.LOAD_FAILED)
        statusIs(stored)
        vm.refresh()
        runCurrent()
        val state = vm.uiState.value
        assertThat(state.status).isEqualTo(BackgroundSignInRowStatus.ACTIVE)
        assertThat(state.uses).containsExactly(BackgroundSignInUse.AUTOMATIONS, BackgroundSignInUse.CHANNELS).inOrder()
        assertThat(state.expiresAt).isEqualTo("2027-01-01T00:00:00Z")
    }

    @Test
    fun `the status decides, even when the page was closed or failed after the callback ran`() = runTest(dispatcher) {
        for (outcome in listOf(McpOAuthOutcome.Success, McpOAuthOutcome.Abandoned, McpOAuthOutcome.Error("auth_failed"))) {
            statusIs(none)
            val vm = viewModel()
            statusIs(stored)
            val state = attempt(vm, outcome)
            assertThat(state.justSignedIn).isTrue()
            assertThat(state.failure).isNull()
        }
    }

    @Test
    fun `a sign-in the resumed app already read still counts as new`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.signIn()
        runCurrent()
        statusIs(stored)
        vm.refresh()
        runCurrent()
        vm.onSignInOutcome(McpOAuthOutcome.Success)
        runCurrent()
        assertThat(vm.uiState.value.justSignedIn).isTrue()
        assertThat(vm.uiState.value.failure).isNull()
    }

    @Test
    fun `a refused renewal is a failure though the earlier sign-in is still active`() = runTest(dispatcher) {
        statusIs(stored)
        val state = attempt(viewModel(), McpOAuthOutcome.Error(McpOAuthErrorCode.BACKGROUND_NOT_STORED))
        assertThat(state.justSignedIn).isFalse()
        assertThat(state.failure).isEqualTo(BackgroundSignInFailure.NOT_STORED)
        assertThat(state.status).isEqualTo(BackgroundSignInRowStatus.ACTIVE)
    }

    @Test
    fun `closing the page is silent`() = runTest(dispatcher) {
        val state = attempt(viewModel(), McpOAuthOutcome.Abandoned)
        assertThat(state.failure).isNull()
        assertThat(state.justSignedIn).isFalse()
        assertThat(state.busy).isFalse()
    }

    @Test
    fun `the browser is offered when the page won't load, or after a second refusal`() = runTest(dispatcher) {
        val vm = viewModel()
        assertThat(attempt(vm, McpOAuthOutcome.Error(McpOAuthErrorCode.BACKGROUND_NOT_STORED)).browserUrl).isNull()
        assertThat(attempt(vm, McpOAuthOutcome.Error("auth_failed")).browserUrl).isNotNull()

        val state = attempt(viewModel(), McpOAuthOutcome.Error(McpOAuthErrorCode.PAGE_NOT_LOADED))
        assertThat(state.failure).isEqualTo(BackgroundSignInFailure.PAGE_NOT_LOADED)
        assertThat(state.browserUrl).isNotNull()
    }

    @Test
    fun `too many tries holds sign in for the server's window`() = runTest(dispatcher) {
        coEvery { repository.start() } returns
            Result.Error(exception = ApiException(statusCode = 429, message = "Too many", retryAfterSeconds = 60))
        val vm = viewModel()
        vm.signIn()
        runCurrent()
        assertThat(vm.uiState.value.failure).isEqualTo(BackgroundSignInFailure.TOO_MANY_TRIES)
        vm.dismissFailure()
        vm.signIn()
        runCurrent()
        coVerify(exactly = 1) { repository.start() }

        advanceTimeBy(60_001)
        assertThat(vm.uiState.value.coolingDown).isFalse()
    }

    @Test
    fun `a failed removal stays in its dialog, and a done one closes it`() = runTest(dispatcher) {
        statusIs(stored)
        coEvery { repository.remove() } returns Result.Error()
        val vm = viewModel()
        vm.requestRemove()
        vm.confirmRemove()
        runCurrent()
        assertThat(vm.uiState.value.confirmingRemove).isTrue()
        assertThat(vm.uiState.value.removeFailed).isTrue()

        coEvery { repository.remove() } returns Result.Success(Unit)
        statusIs(none)
        vm.confirmRemove()
        runCurrent()
        assertThat(vm.uiState.value.confirmingRemove).isFalse()
        assertThat(vm.uiState.value.status).isEqualTo(BackgroundSignInRowStatus.NOT_SIGNED_IN)
    }

    @Test
    fun `an account switch drops the open sign-in and reads the new account`() = runTest(dispatcher) {
        statusIs(stored)
        val vm = viewModel()
        vm.signIn()
        runCurrent()
        statusIs(none)
        account.value = AccountState.Resolved(AccountId("b"))
        runCurrent()
        assertThat(vm.uiState.value.signIn).isNull()
        assertThat(vm.uiState.value.status).isEqualTo(BackgroundSignInRowStatus.NOT_SIGNED_IN)
    }
}
