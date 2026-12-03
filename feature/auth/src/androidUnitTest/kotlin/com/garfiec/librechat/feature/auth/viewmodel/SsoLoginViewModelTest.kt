package com.garfiec.librechat.feature.auth.viewmodel

import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.PendingAddSession
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.auth.AuthCookies
import com.garfiec.librechat.feature.auth.screen.GatePageSession
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SsoLoginViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val serverDataStore = mockk<ServerDataStore>(relaxed = true)
    private val accountSwitcher = mockk<AccountSwitcher>(relaxed = true)

    private val user = mockk<User>(relaxed = true)

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        every { serverDataStore.getBaseUrl() } returns LIVE_SERVER
        every { accountSwitcher.pendingAdd } returns null
        GatePageSession.drop()
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun createViewModel() = SsoLoginViewModel(
        authRepository = authRepository,
        serverDataStore = serverDataStore,
        accountSwitcher = accountSwitcher,
    )

    @Test
    fun `serverUrl is the live server when no add is pending`() = runTest {
        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.serverUrl).isEqualTo(LIVE_SERVER)
    }

    @Test
    fun `keeps the provider session only to re-authenticate the account whose session ended`() = runTest {
        every { accountSwitcher.signInReauthenticatesActive() } returns true
        assertThat(createViewModel().keepProviderSession).isTrue()

        every { accountSwitcher.signInReauthenticatesActive() } returns false
        assertThat(createViewModel().keepProviderSession).isFalse()
    }

    /** The gate in front of the server and its SSO share a provider: the user signs in to it once. */
    @Test
    fun `takes the provider session a gate page sign-in on this server left, once`() = runTest {
        every { accountSwitcher.signInReauthenticatesActive() } returns false
        var cleared = false
        GatePageSession.keep(LIVE_SERVER) { cleared = true }

        assertThat(createViewModel().keepProviderSession).isTrue()
        assertThat(createViewModel().keepProviderSession).isFalse()
        GatePageSession.drop()
        assertThat(cleared).isFalse()
    }

    @Test
    fun `a gate page sign-in on another server is cleared, not handed over`() = runTest {
        every { accountSwitcher.signInReauthenticatesActive() } returns false
        var cleared = false
        GatePageSession.keep(ADD_SERVER) { cleared = true }

        assertThat(createViewModel().keepProviderSession).isFalse()
        assertThat(cleared).isTrue()
        assertThat(GatePageSession.take(ADD_SERVER)).isFalse()
    }

    @Test
    fun `serverUrl is the pending add target when an add is in progress`() = runTest {
        val pending = mockk<PendingAddSession>(relaxed = true)
        every { pending.serverUrl } returns ADD_SERVER
        every { accountSwitcher.pendingAdd } returns pending

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.serverUrl).isEqualTo(ADD_SERVER)
        verify(exactly = 0) { serverDataStore.getBaseUrl() }
    }

    @Test
    fun `a captured token signs in`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns Result.Success(user)
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) }
        with(viewModel.uiState.value) {
            assertThat(isLoggedIn).isTrue()
            assertThat(isLoading).isFalse()
            assertThat(error).isNull()
        }
    }

    @Test
    fun `a second capture is ignored`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(any()) } returns Result.Success(user)
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        viewModel.onTokenCapture(AuthCookies("a-different-token"))
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.loginWithOAuthToken(any()) }
    }

    @Test
    fun `a rejected token surfaces the server's message`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns
            Result.Error(message = "Refresh token expired")
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        advanceUntilIdle()

        with(viewModel.uiState.value) {
            assertThat(error).isEqualTo(SsoLoginError.Exchange("Refresh token expired"))
            assertThat(isLoggedIn).isFalse()
            assertThat(isLoading).isFalse()
        }
    }

    @Test
    fun `a token exchange the access gateway refuses goes back to the gate instead of an error`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns
            Result.Error(AccessGatewayException(), "gateway", FailureKind.AccessGateway)
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gateBlocked).isTrue()
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `a rejected token with no message leaves the wording to the screen`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns Result.Error(message = null)
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(SsoLoginError.Exchange(null))
    }

    @Test
    fun `a refresh the server rejects reads as a sign-in that didn't complete`() = runTest {
        listOf(401 to "Request failed (HTTP 401)", 403 to "Access denied", 302 to "Request failed (HTTP 302)").forEach { (status, text) ->
            coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns
                Result.Error(ApiException(status, text), text)
            val viewModel = createViewModel()

            viewModel.onTokenCapture(AuthCookies(TOKEN))
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.error).isEqualTo(SsoLoginError.ExchangeRejected)
        }
    }

    @Test
    fun `an OAuth error fails without calling the repository`() = runTest {
        val viewModel = createViewModel()

        viewModel.onOAuthError("AUTH_FAILED")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(SsoLoginError.Provider("AUTH_FAILED"))
        coVerify(exactly = 0) { authRepository.loginWithOAuthToken(any()) }
    }

    @Test
    fun `an OAuth error with no code still fails`() = runTest {
        val viewModel = createViewModel()

        viewModel.onOAuthError(null)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(SsoLoginError.Provider(null))
    }

    @Test
    fun `a capture failure fails without a code`() = runTest {
        val viewModel = createViewModel()

        viewModel.onCaptureFailed()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(SsoLoginError.CaptureFailed)
        coVerify(exactly = 0) { authRepository.loginWithOAuthToken(any()) }
    }

    @Test
    fun `a gateway block fails with the gateway error`() = runTest {
        val viewModel = createViewModel()

        viewModel.onGatewayBlocked()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo(SsoLoginError.GatewayBlocked)
        coVerify(exactly = 0) { authRepository.loginWithOAuthToken(any()) }
    }

    @Test
    fun `a late gateway block does not clobber a completed sign-in`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns Result.Success(user)
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        advanceUntilIdle()
        viewModel.onGatewayBlocked()
        advanceUntilIdle()

        with(viewModel.uiState.value) {
            assertThat(isLoggedIn).isTrue()
            assertThat(error).isNull()
        }
    }

    @Test
    fun `a late error does not clobber a completed sign-in`() = runTest {
        coEvery { authRepository.loginWithOAuthToken(AuthCookies(TOKEN)) } returns Result.Success(user)
        val viewModel = createViewModel()

        viewModel.onTokenCapture(AuthCookies(TOKEN))
        advanceUntilIdle()
        viewModel.onOAuthError("LATE")
        viewModel.onCaptureFailed()
        advanceUntilIdle()

        with(viewModel.uiState.value) {
            assertThat(isLoggedIn).isTrue()
            assertThat(error).isNull()
        }
    }

    private companion object {
        const val LIVE_SERVER = "https://chat.example.com"
        const val ADD_SERVER = "https://other.example.com"
        const val TOKEN = "refresh-token-value"
    }
}
