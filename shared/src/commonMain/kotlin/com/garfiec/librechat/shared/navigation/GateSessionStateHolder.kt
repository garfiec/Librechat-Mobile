package com.garfiec.librechat.shared.navigation

import com.garfiec.librechat.core.common.extensions.serverHostLabel
import com.garfiec.librechat.core.common.identity.AccountState
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.deriveServerId
import com.garfiec.librechat.core.data.gate.GateAccess
import com.garfiec.librechat.core.data.gate.GateSignInResult
import com.garfiec.librechat.core.model.auth.DEFAULT_GATE_CLIENT_ID
import com.garfiec.librechat.core.network.client.ServerUrlProvider
import com.garfiec.librechat.feature.auth.viewmodel.GateProblem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A sign-in on the gate's own page that the shell has to host. */
data class GatePageRequest(val portalUrl: String, val serverUrl: String)

/** Why the shell's gate sign-in for [serverUrl] at [portalUrl] didn't complete. */
data class GateSessionProblem(val problem: GateProblem, val portalUrl: String, val serverUrl: String)

/**
 * The active server's gate sign-in has lapsed (Authelia refused to renew it), and what the shell's
 * banner does about it. The LibreChat session is untouched: only the gate needs a new sign-in.
 */
internal class GateSessionStateHolder(
    private val gateAccess: GateAccess,
    private val serverUrlProvider: ServerUrlProvider,
    activeAccountProvider: ActiveAccountProvider,
    private val scope: CoroutineScope,
) {
    private val busy = MutableStateFlow(false)
    private val _pageRequest = MutableStateFlow<GatePageRequest?>(null)
    private val _problem = MutableStateFlow<GateSessionProblem?>(null)

    /** The gate's page to show over the shell, for a server signed in that way. */
    val pageRequest: StateFlow<GatePageRequest?> = _pageRequest.asStateFlow()

    /** The last browser sign-in's failure, for the shell's dialog; null once it worked or was dismissed. */
    val problem: StateFlow<GateSessionProblem?> = _problem.asStateFlow()

    /** The active server's host while its gate sign-in has lapsed; null otherwise. */
    val signInRequired: StateFlow<String?> =
        combine(
            gateAccess.signInRequired,
            activeAccountProvider.state.onEach { if (it is AccountState.Resolved) warmActive() },
            busy,
        ) { lapsed, account, signingIn ->
            val required = account is AccountState.Resolved && !signingIn && activeServerId() in lapsed
            if (required) serverUrlProvider.getBaseUrl().serverHostLabel() else null
        }.stateIn(scope, SharingStarted.Eagerly, null)

    fun signIn() {
        val serverUrl = serverUrlProvider.getBaseUrl()
        if (busy.value || serverUrl.isBlank()) return
        _problem.value = null
        scope.launch {
            busy.value = true
            try {
                val details = gateAccess.signInDetails(serverUrl) ?: return@launch
                if (details.usesBrowserSignIn) {
                    val result =
                        gateAccess.signIn(serverUrl, details.portalUrl, details.clientId ?: DEFAULT_GATE_CLIENT_ID)
                    _problem.value = result.toProblem()?.let { GateSessionProblem(it, details.portalUrl, serverUrl) }
                } else {
                    _pageRequest.value = GatePageRequest(details.portalUrl, serverUrl)
                }
            } finally {
                busy.value = false
            }
        }
    }

    fun dismissProblem() {
        _problem.value = null
    }

    /** The gate's own page in place of the browser sign-in that failed. */
    fun openPageInstead() {
        val problem = _problem.value ?: return
        _problem.value = null
        _pageRequest.value = GatePageRequest(problem.portalUrl, problem.serverUrl)
    }

    fun onPageSignedIn(cookies: String) {
        val request = _pageRequest.value ?: return
        _pageRequest.value = null
        scope.launch { gateAccess.savePageSignIn(request.serverUrl, request.portalUrl, cookies) }
    }

    fun dismissPage() {
        _pageRequest.value = null
    }

    private fun warmActive() {
        val serverUrl = serverUrlProvider.getBaseUrl()
        if (serverUrl.isNotBlank()) scope.launch { gateAccess.warm(serverUrl) }
    }

    private fun activeServerId(): String? =
        runCatching { deriveServerId(serverUrlProvider.getBaseUrl()).value }.getOrNull()
}

/**
 * Null for a sign-in that worked or that the user left. No provider maps to [GateProblem.Failed]: this
 * gate's discovery answered when the user first signed in, so now it's most likely unreachable.
 */
private fun GateSignInResult.toProblem(): GateProblem? = when (this) {
    GateSignInResult.Success, GateSignInResult.Cancelled -> null
    GateSignInResult.NoProvider, is GateSignInResult.Failed -> GateProblem.Failed
    is GateSignInResult.UnknownClient -> GateProblem.UnknownClient(clientId)
    is GateSignInResult.RedirectNotRegistered -> GateProblem.RedirectNotRegistered(clientId)
    is GateSignInResult.Refused -> GateProblem.Refused(description)
}
