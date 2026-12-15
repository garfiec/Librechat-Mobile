package com.garfiec.librechat.feature.auth.viewmodel

import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.model.VerifyTwoFactorOutcome
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.LogoConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TwoFactorViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val configFlow = MutableStateFlow<StartupConfig?>(StartupConfig())
    private val configRepository = mockk<ConfigRepository>(relaxed = true) {
        every { startupConfig } returns configFlow
    }
    private val accountSwitcher = mockk<AccountSwitcher>(relaxed = true) {
        every { pendingAdd } returns null
    }
    private val serverDataStore = mockk<ServerDataStore>(relaxed = true) {
        every { currentUrlFlow } returns MutableStateFlow("https://chat.example.com")
    }

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun createViewModel() = TwoFactorViewModel(
        authRepository = authRepository,
        configRepository = configRepository,
        accountSwitcher = accountSwitcher,
        serverDataStore = serverDataStore,
        initialTempToken = TEMP_TOKEN,
    )

    /** Types [code] one digit at a time, as the IME delivers it. */
    private fun TwoFactorViewModel.enterDigits(code: String) =
        code.indices.forEach { onCodeChanged(code.take(it + 1)) }

    @Test
    fun `the deployment logo carries over to the code screen resolved against the server`() = runTest {
        configFlow.value = StartupConfig(interfaceConfig = InterfaceConfig(logo = LogoConfig(url = "/images/logo.png")))

        val viewModel = createViewModel()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.logo).isEqualTo(DeploymentLogo("https://chat.example.com/images/logo.png"))
    }

    @Test
    fun `entering six digits verifies the code as TOTP`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.Success(USER)

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        coVerify { authRepository.verifyTwoFactor(TEMP_TOKEN, "123456", false) }
        assertThat(viewModel.uiState.value.isVerified).isTrue()
        assertThat(viewModel.uiState.value.isLoading).isFalse()
    }

    @Test
    fun `pasting the whole code at once verifies it`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.Success(USER)

        val viewModel = createViewModel()
        viewModel.onCodeChanged("123456")
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.verifyTwoFactor(TEMP_TOKEN, "123456", false) }
        assertThat(viewModel.uiState.value.isVerified).isTrue()
    }

    @Test
    fun `a full code delivered twice submits once`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } coAnswers {
            delay(1_000)
            VerifyTwoFactorOutcome.Success(USER)
        }

        val viewModel = createViewModel()
        viewModel.onCodeChanged("123456")
        viewModel.onCodeChanged("123456")
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.verifyTwoFactor(any(), any(), any()) }
    }

    @Test
    fun `submit while a verify is in flight does not send a second request`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } coAnswers {
            delay(1_000)
            VerifyTwoFactorOutcome.Success(USER)
        }

        val viewModel = createViewModel()
        viewModel.onCodeChanged("123456")
        viewModel.submit()
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.verifyTwoFactor(any(), any(), any()) }
    }

    @Test
    fun `a kept entry edited below six and back re-submits`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.Success(USER)
        viewModel.onCodeChanged("12345")
        viewModel.onCodeChanged("123457")
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.verifyTwoFactor(TEMP_TOKEN, "123457", false) }
        assertThat(viewModel.uiState.value.isVerified).isTrue()
    }

    @Test
    fun `a fresh code pasted over a kept entry submits it`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)

        val viewModel = createViewModel()
        viewModel.onCodeChanged("123456")
        advanceUntilIdle()

        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.Success(USER)
        viewModel.onCodeChanged("654321")
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.verifyTwoFactor(TEMP_TOKEN, "654321", false) }
        assertThat(viewModel.uiState.value.isVerified).isTrue()
    }

    @Test
    fun `the kept code delivered again does not re-submit`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)

        val viewModel = createViewModel()
        viewModel.onCodeChanged("123456")
        advanceUntilIdle()

        viewModel.onCodeChanged("123456")
        advanceUntilIdle()

        coVerify(exactly = 1) { authRepository.verifyTwoFactor(any(), any(), any()) }
    }

    @Test
    fun `backup mode submits the code as a backup code`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.Success(USER)

        val viewModel = createViewModel()
        viewModel.toggleBackupMode()
        viewModel.onBackupCodeChanged("  abcd1234  ")
        viewModel.submit()
        advanceUntilIdle()

        coVerify { authRepository.verifyTwoFactor(TEMP_TOKEN, "abcd1234", true) }
        assertThat(viewModel.uiState.value.isVerified).isTrue()
    }

    @Test
    fun `a rejected code surfaces the server's message and clears the spent entry`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.CodeRejected("Invalid 2FA code or backup code")

        val viewModel = createViewModel()
        viewModel.enterDigits("000000")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo("Invalid 2FA code or backup code")
        assertThat(state.isVerified).isFalse()
        assertThat(state.code).isEmpty()
        assertThat(state.codeAttempt).isEqualTo(1)
    }

    @Test
    fun `a connection failure is not reported as a bad code and keeps the entry`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo(NETWORK_MESSAGE)
        assertThat(state.code).isEqualTo("123456")
        assertThat(state.codeAttempt).isEqualTo(0)
    }

    @Test
    fun `retrying after a connection failure resubmits the retained code`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.Success(USER)
        viewModel.submit()
        advanceUntilIdle()

        coVerify(exactly = 2) { authRepository.verifyTwoFactor(TEMP_TOKEN, "123456", false) }
        assertThat(viewModel.uiState.value.isVerified).isTrue()
    }

    @Test
    fun `an incomplete session clears the spent code and surfaces its own message`() = runTest {
        // A 2xx that accepted the code (single-use) but returned no session: the code is spent, so
        // the boxes clear for a fresh one — but the message must be honest, not a connectivity lie.
        val message = "The server's sign-in response was incomplete. Please try again."
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.SessionIncomplete(message)

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo(message)
        assertThat(state.code).isEmpty()
        assertThat(state.codeAttempt).isEqualTo(1)
        assertThat(state.isVerified).isFalse()
    }

    @Test
    fun `a session with no refresh cookie is worded as the cookie refusal`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.SessionIncomplete("incomplete", cookieMissing = true)

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.refusal).isEqualTo(AuthRefusal.SessionCookieMissing)
        assertThat(viewModel.uiState.value.code).isEmpty()
    }

    @Test
    fun `a server error keeps the entry and is not reported as a bad code`() = runTest {
        // A 5xx never evaluated the code, so the entry stays intact for a plain retry.
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.NotEvaluated("Server error. Please try again.")

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo("Server error. Please try again.")
        assertThat(state.code).isEqualTo("123456")
        assertThat(state.codeAttempt).isEqualTo(0)
        assertThat(state.isVerified).isFalse()
    }

    @Test
    fun `a cross-site 403 is worded as a refusal`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.NotEvaluated("Cross-site request rejected", code = "auth_cross_origin")

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.refusal).isEqualTo(AuthRefusal.CrossOrigin)
    }

    @Test
    fun `a tenant-required 403 is worded as a refusal and keeps the entry`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.NotEvaluated("Tenant context required", code = "TENANT_CONTEXT_REQUIRED")

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.refusal).isEqualTo(AuthRefusal.TenantRequired)
        assertThat(state.code).isEqualTo("123456")

        // The next attempt starts clean.
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.NotEvaluated("Server error. Please try again.")
        viewModel.submit()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.refusal).isNull()
    }

    @Test
    fun `a rate limit keeps the entry so the unevaluated code can be retried`() = runTest {
        // A 429 refuses the request before verification — the code was never judged, so wiping
        // it would force a pointless re-type of a still-valid code.
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.NotEvaluated("Too many verification attempts, please try again after 5 minutes.")

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.error).isEqualTo("Too many verification attempts, please try again after 5 minutes.")
        assertThat(state.code).isEqualTo("123456")
        assertThat(state.codeAttempt).isEqualTo(0)
    }

    @Test
    fun `a verify that succeeds after a mode switch still completes sign-in`() = runTest {
        // By the time Success surfaces, the session is already committed in the token store —
        // suppressing it would strand an authenticated user on the backup-code screen.
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } coAnswers {
            delay(10_000)
            VerifyTwoFactorOutcome.Success(USER)
        }

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        runCurrent() // start the verify so it is in flight when the mode switches

        viewModel.toggleBackupMode()

        val switched = viewModel.uiState.value
        assertThat(switched.isBackupMode).isTrue()
        assertThat(switched.isLoading).isFalse()
        assertThat(switched.code).isEmpty()

        advanceUntilIdle()
        assertThat(viewModel.uiState.value.isVerified).isTrue()
    }

    @Test
    fun `a verify that fails after a mode switch is dropped, not repainted`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } coAnswers {
            delay(10_000)
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)
        }

        val viewModel = createViewModel()
        viewModel.enterDigits("123456")
        runCurrent()

        viewModel.toggleBackupMode()
        advanceUntilIdle()

        // The superseded failure must not resurface on the switched screen: no error, no
        // restored entry, no loading spinner.
        val settled = viewModel.uiState.value
        assertThat(settled.isVerified).isFalse()
        assertThat(settled.isBackupMode).isTrue()
        assertThat(settled.error).isNull()
        assertThat(settled.code).isEmpty()
        assertThat(settled.isLoading).isFalse()
    }

    private companion object {
        const val NETWORK_MESSAGE = "Network unavailable. Check your connection."
        const val TEMP_TOKEN = "temp-abc"
        val USER = User(mongoId = "u1", email = "a@b.com")
    }

    @Test
    fun `only a connection failure offers the diagnostic log`() = runTest {
        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.ConnectionFailure(NETWORK_MESSAGE)
        val viewModel = createViewModel()
        viewModel.onCodeChanged("123456")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.offerDiagnosticLog).isTrue()

        coEvery { authRepository.verifyTwoFactor(any(), any(), any()) } returns
            VerifyTwoFactorOutcome.CodeRejected("Invalid code")
        viewModel.onCodeChanged("654321")
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.error).isEqualTo("Invalid code")
        assertThat(viewModel.uiState.value.offerDiagnosticLog).isFalse()
    }
}
