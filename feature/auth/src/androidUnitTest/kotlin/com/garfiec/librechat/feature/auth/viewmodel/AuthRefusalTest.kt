package com.garfiec.librechat.feature.auth.viewmodel

import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.data.repository.MissingRefreshCookieException
import com.google.common.truth.Truth.assertThat
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * The pre-auth refusals (v0.8.9-rc1) are keyed on the server's code, so the other 403s on these
 * routes (the user-agent soft-ban, a ban, `terms_not_accepted`, a proxy page) keep their own handling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AuthRefusalTest {

    private val testDispatcher = StandardTestDispatcher()
    private val authRepository = mockk<AuthRepository>(relaxed = true)
    private val configRepository = mockk<ConfigRepository> { every { startupConfig } returns MutableStateFlow(null) }
    private val accountSwitcher = mockk<AccountSwitcher> {
        every { pendingAdd } returns null
        coEvery { withPendingIdentity<Any?>(any()) } coAnswers { firstArg<suspend () -> Any?>().invoke() }
    }
    private val bannerRepository = mockk<BannerRepository> { coEvery { getBanner() } returns Result.Success(null) }
    private val serverDataStore = mockk<ServerDataStore> {
        every { currentUrlFlow } returns flowOf("https://chat.example.com")
    }

    private fun forgotPassword() =
        ForgotPasswordViewModel(authRepository, configRepository, accountSwitcher, serverDataStore, bannerRepository)

    private fun resetPassword() = ResetPasswordViewModel(
        authRepository,
        configRepository,
        accountSwitcher,
        serverDataStore,
        bannerRepository,
        initialUserId = "u1",
        initialToken = "t1",
    )

    @Before
    fun setup() = Dispatchers.setMain(testDispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `only a coded 403 is a refusal`() {
        assertThat(authRefusalOf(403, TENANT_BODY)).isEqualTo(AuthRefusal.TenantRequired)
        assertThat(authRefusalOf(403, FEDERATED_BODY)).isEqualTo(AuthRefusal.FederatedBlocked)
        assertThat(authRefusalOf(400, TENANT_BODY)).isNull()
    }

    @Test
    fun `the server's sign-in codes name their refusals`() {
        assertThat(authRefusalOf(403, """{"message":"Cross-site request rejected","code":"auth_cross_origin"}"""))
            .isEqualTo(AuthRefusal.CrossOrigin)
        assertThat(authRefusalOfCode("auth_banned")).isEqualTo(AuthRefusal.Banned)
        assertThat(authRefusalOfCode("auth_rate_limited")).isEqualTo(AuthRefusal.RateLimited)
        assertThat(authRefusalOfCode("auth_failed")).isNull()
    }

    @Test
    fun `the soft-ban, ban, terms and proxy 403s are not refusals`() {
        // The ua-parser-js soft-ban and the ban response are a bare message.
        assertThat(authRefusalOf(403, """{"message":"Illegal request"}""")).isNull()
        assertThat(authRefusalOf(403, """{"message":"Your account has been temporarily banned"}""")).isNull()
        assertThat(authRefusalOf(403, """{"code":"terms_not_accepted"}""")).isNull()
        assertThat(authRefusalOf(403, "<html><body>Forbidden</body></html>")).isNull()
        assertThat(authRefusalOf(403, null)).isNull()
    }

    @Test
    fun `a login 403 reads the ban message and the email-login code`() {
        fun login403(body: String, message: String) =
            ApiException(403, message, body = body, serverAuthored = true).toSafeError().loginRefusalOrNull()

        assertThat(login403("""{"message":"auth_banned"}""", "auth_banned")).isEqualTo(AuthRefusal.Banned)
        val coded = """{"code":"EMAIL_LOGIN_DISABLED","message":"Email login is not allowed."}"""
        assertThat(login403(coded, "Email login is not allowed.")).isEqualTo(AuthRefusal.EmailLoginDisabled)
        assertThat(authRefusalOf(403, coded)).isEqualTo(AuthRefusal.EmailLoginDisabled)
        assertThat(login403("""{"message":"Email login is not allowed."}""", "Email login is not allowed."))
            .isEqualTo(AuthRefusal.EmailLoginDisabled)
    }

    @Test
    fun `a sign-in kept from its refresh cookie is the cookie refusal`() {
        assertThat(MissingRefreshCookieException().toSafeError().loginRefusalOrNull())
            .isEqualTo(AuthRefusal.SessionCookieMissing)
    }

    @Test
    fun `forgot password words a tenant-required 403`() = runTest {
        coEvery { authRepository.requestPasswordReset(any()) } returns tenantError()
        val viewModel = forgotPassword()
        viewModel.onEmailChanged("user@example.com")
        viewModel.requestReset()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.refusal).isEqualTo(AuthRefusal.TenantRequired)
        assertThat(viewModel.uiState.value.error).isNotNull()

        viewModel.onEmailChanged("")
        viewModel.requestReset()
        assertThat(viewModel.uiState.value.refusal).isNull()
    }

    @Test
    fun `reset password words a tenant-required 403`() = runTest {
        coEvery { authRepository.resetPassword(any(), any(), any(), any()) } returns tenantError()
        val viewModel = resetPassword()
        viewModel.onPasswordChanged("password123")
        viewModel.onConfirmPasswordChanged("password123")
        viewModel.resetPassword()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.refusal).isEqualTo(AuthRefusal.TenantRequired)
        assertThat(viewModel.uiState.value.resetError).isEqualTo(ResetPasswordError.Failed)
    }

    @Test
    fun `an ordinary 403 on reset keeps the screen's own wording`() = runTest {
        coEvery { authRepository.resetPassword(any(), any(), any(), any()) } returns Result.Error(
            exception = ApiException(403, "Illegal request", body = """{"message":"Illegal request"}"""),
            message = "Illegal request",
        )
        val viewModel = resetPassword()
        viewModel.onPasswordChanged("password123")
        viewModel.onConfirmPasswordChanged("password123")
        viewModel.resetPassword()
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.refusal).isNull()
        assertThat(viewModel.uiState.value.resetError).isEqualTo(ResetPasswordError.Failed)
    }

    private fun tenantError() = Result.Error(
        exception = ApiException(403, "server message", body = TENANT_BODY, serverAuthored = true),
        message = "server message",
    )

    private companion object {
        const val TENANT_BODY =
            """{"message":"Tenant context required in strict isolation mode","code":"TENANT_CONTEXT_REQUIRED"}"""
        const val FEDERATED_BODY =
            """{"code":"TWO_FACTOR_FEDERATED_LOGIN_BLOCKED","message":"Sign in with your identity provider to continue."}"""
    }
}
