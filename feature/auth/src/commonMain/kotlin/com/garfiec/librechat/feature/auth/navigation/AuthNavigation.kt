package com.garfiec.librechat.feature.auth.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import com.garfiec.librechat.feature.auth.screen.ForgotPasswordScreen
import com.garfiec.librechat.feature.auth.screen.LoginScreen
import com.garfiec.librechat.feature.auth.screen.RegisterScreen
import com.garfiec.librechat.feature.auth.screen.ResetPasswordScreen
import com.garfiec.librechat.feature.auth.screen.ServerUrlScreen
import com.garfiec.librechat.feature.auth.screen.SsoLoginScreen
import com.garfiec.librechat.feature.auth.screen.TermsScreen
import com.garfiec.librechat.feature.auth.screen.TwoFactorScreen
import com.garfiec.librechat.feature.auth.screen.TwoFactorSetupScreen
import com.garfiec.librechat.feature.auth.screen.VerifyEmailScreen
import com.garfiec.librechat.feature.auth.viewmodel.RegisterOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.modules.SerializersModule
import kotlinx.serialization.modules.polymorphic
import kotlinx.serialization.modules.subclass
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.parameter.parametersOf

@Serializable sealed interface AuthRoute : NavKey

@Serializable data object ServerUrl : AuthRoute

@Serializable data object Login : AuthRoute

/**
 * Add-account (multi-account) variants of the server-URL + login screens: reached from the account
 * switcher while another account stays live, so their ViewModels run in add mode (pending request
 * identity — the live account's URL/tokens/config are never touched). Distinct routes rather than a
 * flag on [ServerUrl]/[Login], so the NavHost can tell from the back stack alone whether an add
 * flow is still in progress and cancel the pending session once its routes are gone.
 */
/** [reauthAccountId] is the signed-out account to sign back in to; null adds a new one. */
@Serializable data class AddAccountServerUrl(val reauthAccountId: String? = null) : AuthRoute

@Serializable data object AddAccountLogin : AuthRoute

/** In-app WebView SSO sign-in for a social provider (google, github, discord, facebook, apple,
 *  openid). The WebView completes the provider round-trip and the server-side OAuth callback on
 *  its own origin, where the `refreshToken` cookie is captured. */
@Serializable data class SsoLogin(val provider: String) : AuthRoute

/** True for the routes that constitute an in-progress add-account flow. Follow-on screens reached
 *  from add-mode login (register, 2FA, forgot password) are shared routes and intentionally
 *  excluded — they only ever sit above an [AddAccountLogin] entry, so checking these two is enough. */
val NavKey.isAddAccountFlowRoute: Boolean
    get() = this is AddAccountServerUrl || this is AddAccountLogin

@Serializable data object Register : AuthRoute

@Serializable data object ForgotPassword : AuthRoute

@Serializable data class TwoFactor(val tempToken: String) : AuthRoute

/**
 * Required 2FA enrollment (v0.8.9-rc1). [tempToken] is the setup credential a sign-in, a refresh or
 * a gated request handed out — never a login challenge, so never [TwoFactor]. The later single-use
 * credentials stay in the ViewModel.
 */
@Serializable data class TwoFactorSetup(val tempToken: String) : AuthRoute {
    override fun toString(): String = "TwoFactorSetup"
}

/** [sendNow] mails a fresh link on open: true from a sign-in refused as unverified, never after sign-up. */
@Serializable data class VerifyEmail(val email: String, val sendNow: Boolean = false) : AuthRoute

@Serializable data object Terms : AuthRoute

@Serializable data class ResetPassword(val userId: String, val token: String) : AuthRoute

/**
 * The way from a sign-in screen to another account that is still signed in. [available] is true while
 * signed out with one; it is read inside the entries, like `termsDeclining`, so the screens see it
 * change. [open] opens the shell's account switcher on those accounts.
 */
class SignInEscape(val available: StateFlow<Boolean>, val open: () -> Unit) {
    /** [open] while [available], else null, which hides the screen's button. */
    @Composable
    internal fun actionOrNull(): (() -> Unit)? {
        val isAvailable by available.collectAsStateWithLifecycle()
        return open.takeIf { isAvailable }
    }
}

/**
 * The way back from a sign-in screen the access gateway refused: [send] pops to the server screen,
 * which connects again so its gate sign-in shows. [popToServer] pops to the nearest server screen.
 */
class GateReturn(private val popToServer: () -> Unit) {
    private val pending = MutableStateFlow(false)

    fun send() {
        pending.value = true
        popToServer()
    }

    /** Runs [reconnect] once per [send], on the server screen. */
    @Composable
    internal fun OnReturn(reconnect: () -> Unit) {
        val returned by pending.collectAsStateWithLifecycle()
        val currentReconnect by rememberUpdatedState(reconnect)
        LaunchedEffect(returned) {
            if (returned) {
                pending.value = false
                currentReconnect()
            }
        }
    }
}

/**
 * The sign-in screens. [onReplace] swaps the first route for the second while the first is on top:
 * a pasted reset link replaces ForgotPassword, so leaving the reset screen lands on sign-in.
 */
@Suppress("LongParameterList")
fun EntryProviderScope<NavKey>.authEntries(
    onNavigate: (NavKey) -> Unit,
    onReplace: (NavKey, NavKey) -> Unit,
    onBack: () -> Unit,
    onAuthComplete: () -> Unit,
    onTermsAccepted: () -> Unit,
    onTermsDeclined: () -> Unit,
    /** The shell's decline in flight. A flow read inside the entry, so the screen sees it change. */
    termsDeclining: StateFlow<Boolean>,
    signInEscape: SignInEscape,
    gateReturn: GateReturn,
) {
    entry<ServerUrl> {
        ServerUrlScreen(
            onServerValidate = { onNavigate(Login) },
            onUseAnotherAccount = signInEscape.actionOrNull(),
            gateReturn = gateReturn,
        )
    }
    entry<AddAccountServerUrl> { key ->
        // Unlike the onboarding root, this is pushed on top of the live account's stack, so it
        // gets a back affordance to abandon the add flow (popping it cancels the pending session).
        ServerUrlScreen(
            onServerValidate = { onNavigate(AddAccountLogin) },
            onBack = onBack,
            gateReturn = gateReturn,
            viewModel = koinViewModel(parameters = { parametersOf(true, key.reauthAccountId) }),
        )
    }
    entry<AddAccountLogin> {
        // Same screen + ViewModel class as Login; the VM detects add mode via the pending add
        // session (set by the AddAccountServerUrl step) and the auth repository routes the sign-in
        // to the pending server. Success completes the add and lands on the new account's chat.
        LoginScreen(
            onLoginSuccess = onAuthComplete,
            onNavigateToRegister = { onNavigate(Register) },
            onNavigateToForgotPassword = { onNavigate(ForgotPassword) },
            onNavigateToTwoFactor = { tempToken ->
                onNavigate(TwoFactor(tempToken = tempToken))
            },
            onNavigateToTwoFactorSetup = { tempToken -> onNavigate(TwoFactorSetup(tempToken = tempToken)) },
            onNavigateToSso = { provider -> onNavigate(SsoLogin(provider)) },
            onNavigateToVerifyEmail = { email -> onNavigate(VerifyEmail(email, sendNow = true)) },
            onReturnToGate = gateReturn::send,
            onBack = onBack,
        )
    }
    entry<Login> {
        LoginScreen(
            onLoginSuccess = onAuthComplete,
            onNavigateToRegister = { onNavigate(Register) },
            onNavigateToForgotPassword = { onNavigate(ForgotPassword) },
            onNavigateToTwoFactor = { tempToken ->
                onNavigate(TwoFactor(tempToken = tempToken))
            },
            onNavigateToTwoFactorSetup = { tempToken -> onNavigate(TwoFactorSetup(tempToken = tempToken)) },
            onNavigateToSso = { provider -> onNavigate(SsoLogin(provider)) },
            onNavigateToVerifyEmail = { email -> onNavigate(VerifyEmail(email, sendNow = true)) },
            onReturnToGate = gateReturn::send,
            onUseAnotherAccount = signInEscape.actionOrNull(),
        )
    }
    entry<SsoLogin> { key ->
        SsoLoginScreen(
            provider = key.provider,
            onLoginSuccess = onAuthComplete,
            onReturnToGate = gateReturn::send,
            onBack = onBack,
        )
    }
    entry<ForgotPassword> { key ->
        ForgotPasswordScreen(
            onBack = onBack,
            onOpenResetLink = { userId, token -> onReplace(key, ResetPassword(userId, token)) },
            onReturnToGate = gateReturn::send,
        )
    }
    entry<TwoFactor> { key ->
        TwoFactorScreen(
            onVerify = onAuthComplete,
            onBack = onBack,
            tempToken = key.tempToken,
        )
    }
    entry<TwoFactorSetup> { key ->
        TwoFactorSetupScreen(
            tempToken = key.tempToken,
            onComplete = onAuthComplete,
            // Below it is the sign-in screen, which is also where an expired setup starts over.
            onBack = onBack,
            onUseAnotherAccount = signInEscape.actionOrNull(),
        )
    }
    // Pushed over the signed-in stack when the server requires the terms (modalAcceptance), so
    // accepting just returns to where the user was. Never dismissable: back is a decline.
    entry<Terms> {
        val declining by termsDeclining.collectAsStateWithLifecycle()
        TermsScreen(
            onAccept = onTermsAccepted,
            onDecline = onTermsDeclined,
            declining = declining,
        )
    }
    entry<ResetPassword> { key ->
        ResetPasswordScreen(
            onResetComplete = onBack,
            onBack = onBack,
            onRequestNewLink = { onReplace(key, ForgotPassword) },
            userId = key.userId,
            token = key.token,
        )
    }
}

/**
 * Sign-up and its follow-on screens. [onReplace] swaps the first route for the second while the first
 * is on top: every hand-over replaces Register, so back from the next screen lands on sign-in.
 */
fun EntryProviderScope<NavKey>.signUpEntries(
    onReplace: (NavKey, NavKey) -> Unit,
    onBack: () -> Unit,
    onAuthComplete: () -> Unit,
    gateReturn: GateReturn,
) {
    entry<Register> { key ->
        RegisterScreen(
            onRegister = { outcome ->
                when (outcome) {
                    is RegisterOutcome.VerifyEmail -> onReplace(key, VerifyEmail(outcome.email))
                    RegisterOutcome.SignedIn -> onAuthComplete()
                    is RegisterOutcome.TwoFactor -> onReplace(key, TwoFactor(outcome.tempToken))
                    is RegisterOutcome.TwoFactorSetup -> onReplace(key, TwoFactorSetup(outcome.tempToken))
                    RegisterOutcome.SignIn -> onBack()
                }
            },
            onNavigateToLogin = onBack,
            onReturnToGate = gateReturn::send,
        )
    }
    entry<VerifyEmail> { key ->
        VerifyEmailScreen(
            onBack = onBack,
            email = key.email,
            sendNow = key.sendNow,
        )
    }
}

val authSerializersModule = SerializersModule {
    polymorphic(NavKey::class) {
        subclass(ServerUrl::class, ServerUrl.serializer())
        subclass(Login::class, Login.serializer())
        subclass(AddAccountServerUrl::class, AddAccountServerUrl.serializer())
        subclass(AddAccountLogin::class, AddAccountLogin.serializer())
        subclass(SsoLogin::class, SsoLogin.serializer())
        subclass(Register::class, Register.serializer())
        subclass(ForgotPassword::class, ForgotPassword.serializer())
        subclass(TwoFactor::class, TwoFactor.serializer())
        subclass(TwoFactorSetup::class, TwoFactorSetup.serializer())
        subclass(VerifyEmail::class, VerifyEmail.serializer())
        subclass(Terms::class, Terms.serializer())
        subclass(ResetPassword::class, ResetPassword.serializer())
    }
}
