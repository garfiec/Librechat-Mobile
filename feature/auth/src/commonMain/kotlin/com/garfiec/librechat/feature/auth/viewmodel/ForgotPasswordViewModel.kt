package com.garfiec.librechat.feature.auth.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.feature.auth.diagnostics.offersDiagnosticLog
import io.ktor.http.parseUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ForgotPasswordViewModel(
    private val authRepository: AuthRepository,
    configRepository: ConfigRepository,
    accountSwitcher: AccountSwitcher,
    serverDataStore: ServerDataStore,
    bannerRepository: BannerRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ForgotPasswordUiState())
    val uiState: StateFlow<ForgotPasswordUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            authServerConfig(configRepository, accountSwitcher, serverDataStore).collect { (config, url) ->
                _uiState.update { it.copy(policyLinks = PolicyLinks.from(config, url), emailUnavailable = !config.emailEnabled) }
            }
        }
        viewModelScope.launch {
            val banner = publicBanner(bannerRepository, accountSwitcher)
            _uiState.update { it.copy(banner = banner) }
        }
    }

    fun onEmailChanged(email: String) {
        _uiState.value = _uiState.value.copy(email = email, error = null, forgotError = null)
    }

    fun onResetLinkChanged(text: String) {
        _uiState.update { it.copy(resetLink = text, resetLinkInvalid = false) }
    }

    /** The user and token the pasted reset link carries; null, and the field marked invalid, for anything else. */
    fun resetLinkTarget(): ResetLinkTarget? {
        val target = parseResetLink(_uiState.value.resetLink)
        if (target == null) _uiState.update { it.copy(resetLinkInvalid = true) }
        return target
    }

    fun requestReset() {
        val email = _uiState.value.email.trim()
        if (email.isBlank()) {
            _uiState.value = _uiState.value.copy(
                error = null,
                forgotError = ForgotPasswordError.MissingEmail,
                offerDiagnosticLog = false,
                refusal = null,
            )
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null, forgotError = null, offerDiagnosticLog = false)
            when (val result = authRepository.requestPasswordReset(email)) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(isLoading = false, isSent = true)
                }
                is Result.Error -> {
                    if (result.kind == FailureKind.AccessGateway) {
                        _uiState.value = _uiState.value.copy(isLoading = false, gateBlocked = true)
                        return@launch
                    }
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = result.message,
                        forgotError = ForgotPasswordError.Failed.takeIf { result.message == null },
                        refusal = result.authRefusalOrNull(),
                        offerDiagnosticLog = result.offersDiagnosticLog(),
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }
}

data class ResetLinkTarget(val userId: String, val token: String)

/**
 * The server mails `<DOMAIN_CLIENT>/reset-password?token=…&userId=…`. Any host is accepted: the web
 * client's domain need not match the server URL the app was given; the server rejects a bad pair.
 */
private fun parseResetLink(text: String): ResetLinkTarget? {
    val url = parseUrl(text.trim()) ?: return null
    if (url.protocol.name != "http" && url.protocol.name != "https") return null
    if (url.segments.lastOrNull { it.isNotEmpty() } != "reset-password") return null
    val userId = url.parameters["userId"]?.takeIf { it.isNotBlank() } ?: return null
    val token = url.parameters["token"]?.takeIf { it.isNotBlank() } ?: return null
    return ResetLinkTarget(userId = userId, token = token)
}
