package com.garfiec.librechat.feature.auth.viewmodel

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.suspendRunCatching
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.datastore.SsoRiskDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.core.model.LoginOutcome
import com.garfiec.librechat.core.model.config.StartupConfig
import com.garfiec.librechat.core.model.server.CertificateAuthority
import com.garfiec.librechat.core.network.client.CertificateTrustRegistry
import com.garfiec.librechat.core.network.client.ServerTrustStore
import com.garfiec.librechat.core.ui.certificates.CertificateStatus
import com.garfiec.librechat.core.ui.certificates.certificateDetails
import com.garfiec.librechat.feature.auth.diagnostics.offersDiagnosticLog
import com.garfiec.librechat.feature.auth.screen.GatePageSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** zod 4's `z.string().email()` pattern, which the server's `loginSchema` applies to the raw email. */
private val EMAIL_PATTERN = Regex(
    "^(?:[A-Za-z0-9_'+\\-]+\\.)*[A-Za-z0-9_'+\\-]*[A-Za-z0-9_+-]@(?:[A-Za-z0-9][A-Za-z0-9\\-]*\\.)+[A-Za-z]{2,}$",
)

internal fun LoginUiState.inputErrorOrNull(email: String): LoginInputError? = when {
    email.isBlank() || password.isBlank() -> LoginInputError.MissingFields
    !usernameLogin && !EMAIL_PATTERN.matches(email) -> LoginInputError.InvalidEmail
    ldapLogin -> null
    password.length < minPasswordLength -> LoginInputError.PasswordTooShort
    password.length > MAX_PASSWORD_LENGTH -> LoginInputError.PasswordTooLong
    else -> null
}

/**
 * The server sends its full `socialLogins` list (a default of six when unset) but registers a
 * strategy only for providers with credentials, so each name shows only behind its own flag, as
 * upstream `SocialLoginRender` does.
 */
internal fun socialProviders(config: StartupConfig): List<SocialProvider> {
    if (!config.socialLoginEnabled) return emptyList()
    return config.socialLogins.orEmpty().mapNotNull { id ->
        val enabled = when (id) {
            "google" -> config.googleLoginEnabled
            "facebook" -> config.facebookLoginEnabled
            "github" -> config.githubLoginEnabled
            "discord" -> config.discordLoginEnabled
            "apple" -> config.appleLoginEnabled
            "openid" -> config.openidLoginEnabled
            "saml" -> config.samlLoginEnabled
            else -> false
        }
        val label = when (id) {
            "openid" -> config.openidLabel
            "saml" -> config.samlLabel
            else -> null
        }
        SocialProvider(id, label?.takeIf { it.isNotBlank() }).takeIf { enabled }
    }
}

/**
 * The policy review OpenID's automatic sign-in waits on, or null to go straight on. MIRRORED from
 * web's `Login.tsx` `requiresConsent` (registered as `openid-autoredirect-consent`): the server asks
 * for its terms to be accepted in a dialog, or publishes a privacy policy or terms link.
 */
internal fun openIdConsentFor(config: StartupConfig, policyLinks: PolicyLinks): OpenIdConsent? {
    val terms = config.interfaceConfig?.termsOfService
    val modal = terms?.modalAcceptance == true
    if (!modal && policyLinks.privacyPolicyUrl == null && policyLinks.termsOfServiceUrl == null) return null
    return OpenIdConsent(
        providerLabel = config.openidLabel?.takeIf { it.isNotBlank() },
        terms = terms?.modalContent?.takeIf { modal && it.isNotBlank() },
    )
}

class LoginViewModel(
    private val authRepository: AuthRepository,
    private val configRepository: ConfigRepository,
    private val accountSwitcher: AccountSwitcher,
    private val ssoRiskDataStore: SsoRiskDataStore,
    serverDataStore: ServerDataStore,
    certificateTrust: CertificateTrustRegistry,
    bannerRepository: BannerRepository,
    private val savedStateHandle: SavedStateHandle,
    trustStore: ServerTrustStore = ServerTrustStore(),
) : ViewModel() {

    /** The typed email is restored after process death; the password is never saved. */
    private val _uiState = MutableStateFlow(LoginUiState(email = savedStateHandle[KEY_EMAIL] ?: ""))
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    /**
     * `openidAutoRedirect` fires once per screen: backing out of SSO returns to this ViewModel and
     * must leave the user on the form, as the web's `redirect=false` does.
     */
    private var autoRedirected = false

    /**
     * Latched synchronously on the tap, because the acknowledgement read that follows suspends.
     * Two taps would otherwise each resolve and each set `ssoProvider`, and since the screen
     * consumes that field back to null between them, both would navigate — stacking two SSO
     * routes, two WebViews and two round-trips over the one cookie jar they share.
     */
    private var ssoSelectionInFlight = false

    init {
        // In an add-account flow this screen signs into the PENDING server while another account is
        // live, so its feature flags (registration, social logins) must come from the pending
        // session's probed config — the global startupConfig still describes the live server. The
        // repository layer routes the sign-in calls themselves via the same pending session.
        viewModelScope.launch {
            authServerConfig(configRepository, accountSwitcher, serverDataStore).collect { (config, url) ->
                val policyLinks = PolicyLinks.from(config, url)
                _uiState.value = _uiState.value.copy(
                    registrationEnabled = config.registrationEnabled,
                    socialProviders = socialProviders(config),
                    emailLoginEnabled = config.emailLoginEnabled,
                    passwordResetEnabled = config.emailLoginEnabled && config.passwordResetEnabled,
                    usernameLogin = config.ldap?.username == true,
                    ldapLogin = config.ldap?.enabled == true,
                    minPasswordLength = config.minPasswordLength ?: DEFAULT_MIN_PASSWORD_LENGTH,
                    policyLinks = policyLinks,
                    appTitle = appTitleOf(config),
                    serverLabel = url?.takeIf { it.isNotBlank() }?.let(::serverLabel),
                    logo = DeploymentLogo.from(config, url),
                )
                if (config.openidLoginEnabled && config.openidAutoRedirect && !autoRedirected) {
                    autoRedirected = true
                    val consent = openIdConsentFor(config, policyLinks)
                    if (consent != null) {
                        _uiState.update { it.copy(openIdConsent = consent) }
                    } else {
                        onSsoProviderSelected("openid")
                    }
                }
            }
        }
        // Reached straight from a logged-out cold start (an expired account still bound), nothing has
        // loaded the server's config, and without it the provider buttons never show. Cache first.
        if (accountSwitcher.pendingAdd == null && configRepository.startupConfig.value == null) {
            viewModelScope.launch { configRepository.fetchStartupConfig() }
        }
        prefillEmail(serverDataStore)
        observeCertificateTrust(serverDataStore, certificateTrust, trustStore)
        observeTwoFactorSetupMarkers(serverDataStore)
        viewModelScope.launch {
            val banner = publicBanner(bannerRepository, accountSwitcher)
            _uiState.update { it.copy(banner = banner) }
        }
    }

    /**
     * Fills in the email of the account being signed back in to, unless the user got to the field first.
     * Not on an LDAP server that signs in by username: the profile doesn't say what was typed there.
     */
    private fun prefillEmail(serverDataStore: ServerDataStore) {
        if (savedStateHandle.get<String>(KEY_EMAIL) != null) return
        viewModelScope.launch {
            val email = suspendRunCatching { accountSwitcher.reauthAccount() }.getOrNull()?.email ?: return@launch
            val (config, _) = authServerConfig(configRepository, accountSwitcher, serverDataStore).first()
            if (config.ldap?.username == true || savedStateHandle.get<String>(KEY_EMAIL) != null) return@launch
            _uiState.update { it.copy(email = email) }
        }
    }

    /**
     * The sign-in this screen ran is over (signed in, backed out, add abandoned). A gate page
     * session its SSO did not take must not reach a later one.
     */
    override fun onCleared() {
        GatePageSession.drop()
    }

    /**
     * Names the accounts on this server whose session ended because the server now requires 2FA
     * setup (the marker the token store keeps), so a user who tapped one in the account switcher
     * learns why they are here. Read once per server: the marker changes only with a sign-in, which
     * leaves this screen.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeTwoFactorSetupMarkers(serverDataStore: ServerDataStore) {
        val serverUrl = accountSwitcher.pendingAdd?.serverUrl?.let(::flowOf) ?: serverDataStore.currentUrlFlow
        viewModelScope.launch {
            serverUrl.distinctUntilChanged().mapLatest { url ->
                suspendRunCatching { accountSwitcher.awaitingTwoFactorSetupOn(url) }.getOrDefault(emptyList())
                    .map { it.displayLabel }
                    .takeIf { it.isNotEmpty() }
                    ?.joinToString(", ")
            }.collect { labels -> _uiState.update { it.copy(twoFactorSetupAccounts = labels) } }
        }
    }

    /** The server screen's probe has just connected, so this is known by the time the screen shows. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeCertificateTrust(
        serverDataStore: ServerDataStore,
        certificateTrust: CertificateTrustRegistry,
        trustStore: ServerTrustStore,
    ) {
        val serverUrl = accountSwitcher.pendingAdd?.serverUrl?.let(::flowOf) ?: serverDataStore.currentUrlFlow
        viewModelScope.launch {
            serverUrl.flatMapLatest { url ->
                combine(certificateTrust.observe(url), trustStore.trusted) { seen, trusted ->
                    seen?.let { certificateDetails(it.endpoint, it, trusted[it.endpoint].orEmpty()) } to seen
                }
            }.collect { (details, seen) ->
                _uiState.update {
                    it.copy(
                        trustedViaUserCa = seen?.lastGood?.authority == CertificateAuthority.UserInstalled,
                        // From details, not lastGood.authority: trust taken away since then no longer counts.
                        trustedInApp = details?.status is CertificateStatus.TrustedInApp,
                        serverCertificate = details,
                    )
                }
            }
        }
    }

    /**
     * Social sign-in runs in an in-app browser, which some providers disallow. Warn once, then
     * remember the acknowledgement — the flag is global because there is no account yet.
     */
    fun onSsoProviderSelected(provider: String) {
        if (ssoSelectionInFlight) return
        ssoSelectionInFlight = true
        viewModelScope.launch {
            // Fail towards warning: an unreadable store must not strand every social button behind
            // a latch that only the dialog's own dismiss can clear.
            val acknowledged = suspendRunCatching { ssoRiskDataStore.acknowledged.first() }.getOrDefault(false)
            if (acknowledged) {
                _uiState.value = _uiState.value.copy(ssoProvider = provider)
            } else {
                _uiState.value = _uiState.value.copy(pendingSsoProvider = provider)
            }
        }
    }

    /** Continue on the policy review: OpenID's sign-in goes ahead, through the in-app-browser warning. */
    fun onOpenIdConsentAccepted() {
        if (_uiState.value.openIdConsent == null) return
        _uiState.update { it.copy(openIdConsent = null) }
        onSsoProviderSelected("openid")
    }

    /** Decline on the policy review leaves the user on the form, as web's does. */
    fun onOpenIdConsentDeclined() {
        _uiState.update { it.copy(openIdConsent = null) }
    }

    fun onSsoRiskAccepted() {
        val provider = _uiState.value.pendingSsoProvider ?: return
        // Cleared before the suspending persist, so a second tap on the dialog finds nothing
        // pending and returns instead of queueing a second navigation.
        _uiState.value = _uiState.value.copy(pendingSsoProvider = null)
        viewModelScope.launch {
            // Same reason the read is guarded: a store that cannot be written must cost the user
            // one extra warning next time, not the latch that `consumeSsoNavigation` alone clears.
            suspendRunCatching { ssoRiskDataStore.acknowledge() }
            _uiState.value = _uiState.value.copy(ssoProvider = provider)
        }
    }

    fun onSsoRiskDismissed() {
        ssoSelectionInFlight = false
        _uiState.value = _uiState.value.copy(pendingSsoProvider = null)
    }

    fun consumeSsoNavigation() {
        ssoSelectionInFlight = false
        _uiState.value = _uiState.value.copy(ssoProvider = null)
    }

    fun onEmailChanged(email: String) {
        savedStateHandle[KEY_EMAIL] = email
        _uiState.value = _uiState.value.copy(email = email, error = null, refusal = null, inputError = null)
    }

    fun onPasswordChanged(password: String) {
        _uiState.value = _uiState.value.copy(password = password, error = null, refusal = null, inputError = null)
    }

    fun login() {
        val state = _uiState.value.copy(offerDiagnosticLog = false)
        // The server validates the raw email before trimming it, so a trailing space from a keyboard
        // suggestion would fail sign-in.
        val email = state.email.trim()
        state.inputErrorOrNull(email)?.let { problem ->
            _uiState.value = state.copy(inputError = problem, error = null, refusal = null)
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = true,
                error = null,
                refusal = null,
                inputError = null,
                offerDiagnosticLog = false,
            )

            when (val result = authRepository.login(email, state.password)) {
                is Result.Success -> {
                    when (val outcome = result.data) {
                        is LoginOutcome.Success -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                isLoggedIn = true,
                            )
                        }
                        is LoginOutcome.TwoFactorRequired -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                twoFactorTempToken = outcome.tempToken,
                            )
                        }
                        is LoginOutcome.TwoFactorSetupRequired -> {
                            _uiState.value = _uiState.value.copy(
                                isLoading = false,
                                twoFactorSetupTempToken = outcome.tempToken,
                            )
                        }
                    }
                }
                is Result.Error -> {
                    if (result.kind == FailureKind.AccessGateway) {
                        _uiState.value = _uiState.value.copy(isLoading = false, gateBlocked = true)
                        return@launch
                    }
                    val refusal = result.loginRefusalOrNull()
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = result.message,
                        refusal = refusal,
                        offerDiagnosticLog = result.offersDiagnosticLog(),
                        emailLoginEnabled = _uiState.value.emailLoginEnabled && refusal != AuthRefusal.EmailLoginDisabled,
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }

    fun consumeTwoFactorNavigation() {
        _uiState.value = _uiState.value.copy(twoFactorTempToken = null)
    }

    fun consumeTwoFactorSetupNavigation() {
        _uiState.value = _uiState.value.copy(twoFactorSetupTempToken = null)
    }

    private companion object {
        const val KEY_EMAIL = "login_email"
    }
}
