package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.integration.IntegrationAccount
import com.garfiec.librechat.core.model.integration.IntegrationList
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.network.api.IntegrationsApi
import kotlinx.coroutines.flow.first

/**
 * The user's provider accounts in Settings (`/api/integrations`). Network-direct, never cached: the
 * accounts live on the server, and one added on the web counts here too. Any change can move which
 * account pull request lookups use, so each one makes [PullRequestRepository] ask again.
 */
class IntegrationsRepository(
    private val api: IntegrationsApi,
    private val pullRequests: PullRequestRepository,
    private val configRepository: ConfigRepository,
) {
    suspend fun list(): Result<IntegrationList> = safeApiCall { api.list() }

    /**
     * The provider page for a sign-in, opened in the in-app WebView only: the callback needs the
     * cookie this response set, so a response without it is a failure, not a page bound to fail.
     * [accountId] re-consents an account already connected.
     */
    suspend fun connect(
        provider: String,
        providerName: String,
        features: List<String>,
        accountId: String? = null,
    ): Result<McpOAuthLaunch.InApp> =
        when (val result = safeApiCall { api.connect(provider, features, accountId) }) {
            is Result.Success -> {
                val (start, cookies) = result.data
                if (cookies.isEmpty() || start.url.isBlank()) {
                    Result.Error(message = null)
                } else {
                    Result.Success(
                        McpOAuthLaunch.InApp(
                            serverName = providerName,
                            authorizationUrl = start.url,
                            serverUrl = configRepository.serverUrl.first(),
                            seedCookies = cookies,
                        ),
                    )
                }
            }
            is Result.Error -> result
            Result.Loading -> Result.Error(message = null)
        }

    suspend fun setDefault(accountId: String, feature: String): Result<IntegrationAccount> =
        safeApiCall { api.setDefault(accountId, feature) }.also { if (it is Result.Success) pullRequests.invalidate() }

    suspend fun disconnect(accountId: String): Result<Unit> =
        safeApiCall { api.disconnect(accountId) }.also { if (it is Result.Success) pullRequests.invalidate() }

    /** A sign-in finished (or was closed): the account it added or renewed may now serve lookups. */
    fun onSignInEnded() {
        pullRequests.invalidate()
    }
}
