package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.BackendVersion
import com.garfiec.librechat.core.common.identity.AccountId
import com.garfiec.librechat.core.common.identity.ActiveAccountProvider
import com.garfiec.librechat.core.common.identity.currentAccountId
import com.garfiec.librechat.core.common.identity.flatMapAccountOrEmpty
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.apiCallCatching
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.common.result.toSafeError
import com.garfiec.librechat.core.model.insights.InsightsOverview
import com.garfiec.librechat.core.model.insights.insightsOffered
import com.garfiec.librechat.core.network.api.InsightsApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.datetime.TimeZone

/** The server's usage dashboard. What it answers is never stored on the device. */
interface InsightsRepository {
    /** Whether asking [loadScopes] makes sense on this server for an account that [isAdmin] or not. */
    fun offered(isAdmin: Boolean): Flow<Boolean>

    /** The scopes the active account may read, as last answered; empty until then. */
    val scopes: Flow<List<String>>

    /** Asks which scopes the account may read. No access is an empty list, not an error. */
    suspend fun loadScopes(): Result<List<String>>

    suspend fun overview(range: String, scope: String, agentId: String?): Result<InsightsOverview>
}

class InsightsRepositoryImpl(
    private val api: InsightsApi,
    private val configRepository: ConfigRepository,
    private val activeAccountProvider: ActiveAccountProvider,
) : InsightsRepository {
    private val answers = MutableStateFlow<Map<AccountId, List<String>>>(emptyMap())

    override fun offered(isAdmin: Boolean): Flow<Boolean> =
        combine(configRepository.startupConfig, configRepository.detectedBackend) { config, backend ->
            BackendVersion.supportsFeature(backend, MIN_VERSION, LANDED) && insightsOffered(config, isAdmin)
        }

    override val scopes: Flow<List<String>> =
        activeAccountProvider.flatMapAccountOrEmpty(emptyList()) { id -> answers.map { it[id].orEmpty() } }

    override suspend fun loadScopes(): Result<List<String>> {
        val account = activeAccountProvider.currentAccountId()
        val result = apiCallCatching<Result<List<String>>>({ Result.Success(api.access().scopes) }) { failure ->
            if (failure.isInsightsRefusal()) Result.Success(emptyList()) else failure.toSafeError()
        }
        if (account != null && result is Result.Success) answers.update { it + (account to result.data) }
        return result
    }

    override suspend fun overview(range: String, scope: String, agentId: String?) =
        safeApiCall { api.overview(range, scope, agentId, TimeZone.currentSystemDefault().id) }

    private companion object {
        /** v0.8.8 and v0.8.9 serve an older Insights in another shape. */
        const val MIN_VERSION = "0.9.0-rc1"
        const val LANDED = "2026-12-09"
    }
}

/** Insights is off for this account (404) or it may not read what was asked for (403). */
fun Throwable?.isInsightsRefusal(): Boolean = this is ApiException && (statusCode == 403 || statusCode == 404)
