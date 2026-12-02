package com.garfiec.librechat.feature.auth.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.FailureKind
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.datastore.ServerDataStore
import com.garfiec.librechat.core.data.repository.AccountSwitcher
import com.garfiec.librechat.core.data.repository.AuthRepository
import com.garfiec.librechat.core.model.auth.AuthCookies
import com.garfiec.librechat.feature.auth.screen.GatePageSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SsoLoginViewModel(
    private val authRepository: AuthRepository,
    serverDataStore: ServerDataStore,
    accountSwitcher: AccountSwitcher,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SsoLoginUiState())
    val uiState: StateFlow<SsoLoginUiState> = _uiState.asStateFlow()

    /** The server this screen signs into: the pending add target when set, else the live one. */
    val serverUrl: String = accountSwitcher.pendingAdd?.serverUrl ?: serverDataStore.getBaseUrl()

    /** Whether the round-trip may reuse the provider's session: to re-authenticate the account whose
     *  session ended, or with the session a gate page sign-in on this server just left
     *  ([GatePageSession], taken here once). Any other sign-in must reach the provider's account chooser. */
    val keepProviderSession: Boolean =
        GatePageSession.take(serverUrl).let { handedOver -> handedOver || accountSwitcher.signInReauthenticatesActive() }

    private var tokenConsumed = false

    fun onTokenCapture(cookies: AuthCookies) {
        if (tokenConsumed) return
        tokenConsumed = true

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            when (val result = authRepository.loginWithOAuthToken(cookies)) {
                is Result.Success ->
                    _uiState.update { it.copy(isLoading = false, isLoggedIn = true) }
                is Result.Error ->
                    _uiState.update {
                        if (result.kind == FailureKind.AccessGateway) return@update it.copy(isLoading = false, gateBlocked = true)
                        it.copy(
                            isLoading = false,
                            error = if (result.exception is ApiException) {
                                SsoLoginError.ExchangeRejected
                            } else {
                                SsoLoginError.Exchange(result.message)
                            },
                        )
                    }
                is Result.Loading -> Unit
            }
        }
    }

    fun onOAuthError(code: String?) = fail(SsoLoginError.Provider(code))

    fun onCaptureFailed() = fail(SsoLoginError.CaptureFailed)

    fun onGatewayBlocked() = fail(SsoLoginError.GatewayBlocked)

    private fun fail(error: SsoLoginError) {
        if (tokenConsumed) return
        _uiState.update { it.copy(isLoading = false, error = error) }
    }
}
