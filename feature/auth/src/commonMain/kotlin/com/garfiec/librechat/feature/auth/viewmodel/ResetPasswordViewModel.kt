package com.garfiec.librechat.feature.auth.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.data.repository.BannerRepository
import com.garfiec.librechat.core.data.repository.ConfigRepository
import com.garfiec.librechat.feature.auth.diagnostics.offersDiagnosticLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ResetPasswordViewModel(
    private val authRepository: AuthRepository,
    configRepository: ConfigRepository,
    accountSwitcher: AccountSwitcher,
    serverDataStore: ServerDataStore,
    bannerRepository: BannerRepository,
    initialUserId: String? = null,
    initialToken: String? = null,
) : ViewModel() {

    private val userId: String = initialUserId ?: ""
    private val token: String = initialToken ?: ""

    private val _uiState = MutableStateFlow(ResetPasswordUiState())
    val uiState: StateFlow<ResetPasswordUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            authServerConfig(configRepository, accountSwitcher, serverDataStore).collect { (config, url) ->
                _uiState.update {
                    it.copy(
                        policyLinks = PolicyLinks.from(config, url),
                        minPasswordLength = config.minPasswordLength ?: DEFAULT_MIN_PASSWORD_LENGTH,
                    )
                }
            }
        }
        viewModelScope.launch {
            val banner = publicBanner(bannerRepository, accountSwitcher)
            _uiState.update { it.copy(banner = banner) }
        }
    }

    fun onPasswordChanged(password: String) {
        _uiState.value = _uiState.value.copy(password = password, error = null, resetError = null)
    }

    fun onConfirmPasswordChanged(confirmPassword: String) {
        _uiState.value = _uiState.value.copy(confirmPassword = confirmPassword, error = null, resetError = null)
    }

    fun resetPassword() {
        val state = _uiState.value.copy(offerDiagnosticLog = false, refusal = null, error = null, resetError = null)
        val formError = when {
            state.password.isBlank() -> ResetPasswordError.MissingPassword
            state.password.length < state.minPasswordLength -> ResetPasswordError.PasswordTooShort
            state.password != state.confirmPassword -> ResetPasswordError.PasswordMismatch
            userId.isBlank() || token.isBlank() -> ResetPasswordError.InvalidLink
            else -> null
        }
        if (formError != null) {
            _uiState.value = state.copy(resetError = formError)
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null, resetError = null, offerDiagnosticLog = false)
            when (val result = authRepository.resetPassword(userId, token, state.password, state.confirmPassword)) {
                is Result.Success -> {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        isReset = true,
                    )
                }
                is Result.Error -> if (result.isCredentialRetirementIncomplete()) {
                    _uiState.value = _uiState.value.copy(isLoading = false, isReset = true, sessionsNotRetired = true)
                } else if (result.isInvalidResetToken()) {
                    _uiState.value = _uiState.value.copy(isLoading = false, resetError = ResetPasswordError.InvalidLink)
                } else {
                    val rateLimitMessage = result.rateLimitMessageOrNull()
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        error = rateLimitMessage,
                        resetError = ResetPasswordError.Failed.takeIf { rateLimitMessage == null },
                        refusal = result.authRefusalOrNull(),
                        offerDiagnosticLog = result.offersDiagnosticLog(),
                    )
                }
                is Result.Loading -> { /* no-op */ }
            }
        }
    }
}
