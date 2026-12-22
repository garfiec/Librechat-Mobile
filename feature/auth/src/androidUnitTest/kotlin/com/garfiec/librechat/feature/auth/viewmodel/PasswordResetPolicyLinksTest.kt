package com.garfiec.librechat.feature.auth.viewmodel

import com.garfiec.librechat.core.common.result.AccessGatewayException
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.Banner
import com.garfiec.librechat.core.model.config.InterfaceConfig
import com.garfiec.librechat.core.model.config.PrivacyPolicyConfig
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.config.TermsOfServiceConfig
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The forgot and reset password screens: the same policy footer as sign-in, as upstream's AuthLayout
 * does, and what each says once the server answers.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PasswordResetPolicyLinksTest {

    private val testDispatcher = StandardTestDispatcher()
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val configFlow = MutableStateFlow<StartupConfig?>(null)
    private val configRepository = mockk<ConfigRepository> { every { startupConfig } returns configFlow }
    private val accountSwitcher = mockk<AccountSwitcher> {
        every { pendingAdd } returns null
        coEvery { withPendingIdentity<Any?>(any()) } coAnswers { firstArg<suspend () -> Any?>().invoke() }
    }
    private val bannerRepository = mockk<BannerRepository> { coEvery { getBanner() } returns Result.Success(null) }
    private val serverDataStore = mockk<ServerDataStore> {
        every { currentUrlFlow } returns MutableStateFlow("https://chat.example.com")
    }

    private fun resetPassword(userId: String? = "u1", token: String? = "t1") = ResetPasswordViewModel(
        authRepository,
        configRepository,
        accountSwitcher,
        serverDataStore,
        bannerRepository,
        initialUserId = userId,
        initialToken = token,
    )

    private fun forgotPassword() =
        ForgotPasswordViewModel(authRepository, configRepository, accountSwitcher, serverDataStore, bannerRepository)

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val published = StartupConfig(
        interfaceConfig = InterfaceConfig(
            privacyPolicy = PrivacyPolicyConfig(externalUrl = "https://x.example/privacy"),
            termsOfService = TermsOfServiceConfig(externalUrl = "ftp://x.example/terms"),
        ),
    )

    @Test
    fun `forgot password shows the safe links once the config arrives`() = runTest {
        val viewModel = forgotPassword()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.policyLinks).isEqualTo(PolicyLinks())

        configFlow.value = published
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.policyLinks)
            .isEqualTo(PolicyLinks(privacyPolicyUrl = "https://x.example/privacy"))
    }

    @Test
    fun `reset password shows the safe links`() = runTest {
        configFlow.value = published
        val viewModel = ResetPasswordViewModel(
            authRepository,
            configRepository,
            accountSwitcher,
            serverDataStore,
            bannerRepository,
            initialUserId = "u1",
            initialToken = "t1",
        )
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.policyLinks)
            .isEqualTo(PolicyLinks(privacyPolicyUrl = "https://x.example/privacy"))
    }

    @Test
    fun `the server's public banner shows on forgot and reset password`() = runTest {
        val banner = Banner(bannerId = "b1", message = "Maintenance tonight", isPublic = true)
        coEvery { bannerRepository.getBanner() } returns Result.Success(banner)
        val forgot = forgotPassword()
        val reset =
            ResetPasswordViewModel(authRepository, configRepository, accountSwitcher, serverDataStore, bannerRepository)
        advanceUntilIdle()
        assertThat(forgot.uiState.value.banner).isEqualTo(banner)
        assertThat(reset.uiState.value.banner).isEqualTo(banner)
    }

    @Test
    fun `an expired reset link says so instead of a generic failure`() = runTest {
        coEvery { authRepository.resetPassword("u1", "t1", "new-password", "new-password") } returns Result.Error(
            ApiException(400, "Invalid or expired password reset token", body = """{"code":"INVALID_RESET_TOKEN"}"""),
        )
        val viewModel = ResetPasswordViewModel(
            authRepository,
            configRepository,
            accountSwitcher,
            serverDataStore,
            bannerRepository,
            initialUserId = "u1",
            initialToken = "t1",
        )
        viewModel.onPasswordChanged("new-password")
        viewModel.onConfirmPasswordChanged("new-password")

        viewModel.resetPassword()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.resetError).isEqualTo(ResetPasswordError.InvalidLink)
        assertThat(viewModel.uiState.value.isReset).isFalse()
    }

    @Test
    fun `a reset that could not sign out every session still reports the new password as active`() = runTest {
        coEvery { authRepository.resetPassword("u1", "t1", "new-password", "new-password") } returns Result.Error(
            ApiException(500, "x", body = """{"code":"CREDENTIAL_RETIREMENT_INCOMPLETE"}"""),
        )
        val viewModel = ResetPasswordViewModel(
            authRepository,
            configRepository,
            accountSwitcher,
            serverDataStore,
            bannerRepository,
            initialUserId = "u1",
            initialToken = "t1",
        )
        viewModel.onPasswordChanged("new-password")
        viewModel.onConfirmPasswordChanged("new-password")

        viewModel.resetPassword()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.isReset).isTrue()
        assertThat(viewModel.uiState.value.sessionsNotRetired).isTrue()
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun `forgot password says to ask an administrator when the server sends no mail`() = runTest {
        val viewModel = forgotPassword()
        configFlow.value = StartupConfig(emailEnabled = true)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.emailUnavailable).isFalse()

        configFlow.value = StartupConfig(emailEnabled = false)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.emailUnavailable).isTrue()
    }

    @Test
    fun `reset password checks the server's minimum length`() = runTest {
        configFlow.value = StartupConfig(minPasswordLength = 12)
        coEvery { authRepository.resetPassword(any(), any(), any(), any()) } returns Result.Success(Unit)
        val viewModel = resetPassword()
        advanceUntilIdle()

        viewModel.onPasswordChanged("elevenchars")
        viewModel.onConfirmPasswordChanged("elevenchars")
        viewModel.resetPassword()
        advanceUntilIdle()

        coVerify(exactly = 0) { authRepository.resetPassword(any(), any(), any(), any()) }
        val state = viewModel.uiState.value
        assertThat(state.resetError).isEqualTo(ResetPasswordError.PasswordTooShort)
        assertThat(state.minPasswordLength).isEqualTo(12)
        assertThat(state.error).isNull()
    }

    @Test
    fun `reset password form errors are worded by the screen`() = runTest {
        val viewModel = resetPassword()
        advanceUntilIdle()
        fun submit(password: String, confirm: String): ResetPasswordUiState {
            viewModel.onPasswordChanged(password)
            viewModel.onConfirmPasswordChanged(confirm)
            viewModel.resetPassword()
            return viewModel.uiState.value
        }

        assertThat(submit("", "").resetError).isEqualTo(ResetPasswordError.MissingPassword)
        assertThat(submit("short", "short").resetError).isEqualTo(ResetPasswordError.PasswordTooShort)
        assertThat(submit("long-enough", "long-enougX").resetError).isEqualTo(ResetPasswordError.PasswordMismatch)
        assertThat(viewModel.uiState.value.error).isNull()

        val noLink = resetPassword(userId = null, token = null)
        advanceUntilIdle()
        noLink.onPasswordChanged("long-enough")
        noLink.onConfirmPasswordChanged("long-enough")
        noLink.resetPassword()
        assertThat(noLink.uiState.value.resetError).isEqualTo(ResetPasswordError.InvalidLink)
        assertThat(noLink.uiState.value.error).isNull()
        coVerify(exactly = 0) { authRepository.resetPassword(any(), any(), any(), any()) }
    }

    @Test
    fun `a failed reset is worded by the screen, a rate limit keeps the server's text`() = runTest {
        val viewModel = resetPassword()
        viewModel.onPasswordChanged("long-enough")
        viewModel.onConfirmPasswordChanged("long-enough")

        coEvery { authRepository.resetPassword(any(), any(), any(), any()) } returns
            Result.Error(ApiException(400, "Invalid or expired password reset token"))
        viewModel.resetPassword()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.resetError).isEqualTo(ResetPasswordError.Failed)
        assertThat(viewModel.uiState.value.error).isNull()

        val limited = "Too many attempts, please try again after 2 minute(s)"
        coEvery { authRepository.resetPassword(any(), any(), any(), any()) } returns
            Result.Error(ApiException(429, limited))
        viewModel.resetPassword()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.error).isEqualTo(limited)
        assertThat(viewModel.uiState.value.resetError).isNull()
    }

    @Test
    fun `editing the password clears the reset error`() = runTest {
        val viewModel = resetPassword()
        viewModel.resetPassword()
        assertThat(viewModel.uiState.value.resetError).isEqualTo(ResetPasswordError.MissingPassword)

        viewModel.onPasswordChanged("a")
        assertThat(viewModel.uiState.value.resetError).isNull()

        viewModel.resetPassword()
        viewModel.onConfirmPasswordChanged("a")
        assertThat(viewModel.uiState.value.resetError).isNull()
    }

    @Test
    fun `forgot password with a blank email is worded by the screen`() = runTest {
        val viewModel = forgotPassword()
        viewModel.onEmailChanged("   ")
        viewModel.requestReset()

        assertThat(viewModel.uiState.value.forgotError).isEqualTo(ForgotPasswordError.MissingEmail)
        assertThat(viewModel.uiState.value.error).isNull()

        viewModel.onEmailChanged("a@example.com")
        assertThat(viewModel.uiState.value.forgotError).isNull()
    }

    @Test
    fun `a reset request the access gateway refuses goes back to the gate instead of an error`() = runTest {
        val viewModel = forgotPassword()
        viewModel.onEmailChanged("a@example.com")
        coEvery { authRepository.requestPasswordReset(any()) } returns
            Result.Error(AccessGatewayException(), "gateway", FailureKind.AccessGateway)

        viewModel.requestReset()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.gateBlocked).isTrue()
        assertThat(viewModel.uiState.value.error).isNull()
        assertThat(viewModel.uiState.value.forgotError).isNull()
    }

    @Test
    fun `a forgot-password failure without a message is worded by the screen`() = runTest {
        val viewModel = forgotPassword()
        viewModel.onEmailChanged("a@example.com")

        coEvery { authRepository.requestPasswordReset(any()) } returns Result.Error(message = null)
        viewModel.requestReset()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.forgotError).isEqualTo(ForgotPasswordError.Failed)
        assertThat(viewModel.uiState.value.error).isNull()

        coEvery { authRepository.requestPasswordReset(any()) } returns Result.Error(message = "No route to host")
        viewModel.requestReset()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.error).isEqualTo("No route to host")
        assertThat(viewModel.uiState.value.forgotError).isNull()
    }

    @Test
    fun `a pasted reset link opens the reset screen with its user and token`() = runTest {
        val viewModel = forgotPassword()
        viewModel.onResetLinkChanged("  http://localhost:3150/reset-password?token=abc123&userId=6b12  ")

        assertThat(viewModel.resetLinkTarget()).isEqualTo(ResetLinkTarget(userId = "6b12", token = "abc123"))
        assertThat(viewModel.uiState.value.resetLinkInvalid).isFalse()
    }

    @Test
    fun `a pasted text that isn't a reset link is refused`() = runTest {
        val viewModel = forgotPassword()
        for (text in listOf("hello", "https://chat.example.com/c/new", "https://chat.example.com/reset-password?token=abc")) {
            viewModel.onResetLinkChanged(text)
            assertThat(viewModel.resetLinkTarget()).isNull()
            assertThat(viewModel.uiState.value.resetLinkInvalid).isTrue()
        }

        viewModel.onResetLinkChanged("x")
        assertThat(viewModel.uiState.value.resetLinkInvalid).isFalse()
    }
}
