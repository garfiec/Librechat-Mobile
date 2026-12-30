package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.integration.BackgroundSignInStatus
import com.garfiec.librechat.core.model.mcp.McpOAuthLaunch
import com.garfiec.librechat.core.network.api.BackgroundSignInApi
import kotlinx.coroutines.flow.first

/**
 * The stored sign-in for unattended runs. Network-direct, never cached: the web, a sign-out anywhere
 * and the server's own expiry all change it.
 */
class BackgroundSignInRepository(
    private val api: BackgroundSignInApi,
    private val configRepository: ConfigRepository,
) {
    suspend fun status(): Result<BackgroundSignInStatus> = safeApiCall { api.status() }

    /** The provider page, for the in-app WebView only: the callback needs the cookie this response set. */
    suspend fun start(): Result<McpOAuthLaunch.InApp> =
        when (val result = safeApiCall { api.start(PAGE_PATH) }) {
            is Result.Success -> {
                val (start, cookies) = result.data
                if (cookies.isEmpty() || start.url.isBlank()) {
                    Result.Error(message = null)
                } else {
                    Result.Success(
                        McpOAuthLaunch.InApp(
                            serverName = "",
                            authorizationUrl = start.url,
                            serverUrl = configRepository.serverUrl.first(),
                            seedCookies = cookies,
                            backgroundReturnPath = PAGE_PATH,
                        ),
                    )
                }
            }
            is Result.Error -> result
            Result.Loading -> Result.Error(message = null)
        }

    suspend fun remove(): Result<Unit> = safeApiCall { api.remove() }

    /**
     * The web app's own page for it. On the server's configured address, not the one the user typed:
     * the callback returns there, and the browser holds its cookie only for the address that set it.
     */
    suspend fun webPageUrl(): String {
        val base = configRepository.startupConfig.value?.serverDomain?.takeIf { it.isNotBlank() }
            ?: configRepository.serverUrl.first()
        return base.trimEnd('/') + PAGE_PATH
    }

    private companion object {
        /** Upstream `BACKGROUND_SIGN_IN_PATH`. */
        const val PAGE_PATH = "/background-sign-in"
    }
}
