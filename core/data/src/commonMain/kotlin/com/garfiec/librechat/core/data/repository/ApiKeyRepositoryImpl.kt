package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.common.result.safeApiCall
import com.garfiec.librechat.core.model.ApiKey
import com.garfiec.librechat.core.model.ApiKeyAgent
import com.garfiec.librechat.core.model.ApiKeysResponse
import com.garfiec.librechat.core.model.request.CreateApiKeyRequest
import com.garfiec.librechat.core.model.schedule.RevokeScheduleMcpConsentRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView
import com.garfiec.librechat.core.model.schedule.confirmRunGrantBody
import com.garfiec.librechat.core.network.api.ApiKeysApi

class ApiKeyRepositoryImpl(
    private val apiKeysApi: ApiKeysApi,
) : ApiKeyRepository {

    override suspend fun createApiKey(request: CreateApiKeyRequest): Result<ApiKey> = safeApiCall {
        apiKeysApi.createApiKey(request)
    }

    override suspend fun listApiKeys(): Result<ApiKeysResponse> = safeApiCall {
        apiKeysApi.listApiKeys()
    }

    override suspend fun deleteApiKey(id: String): Result<Unit> = safeApiCall {
        apiKeysApi.deleteApiKey(id)
    }

    override suspend fun listGrantAgents(): Result<List<ApiKeyAgent>> = safeApiCall {
        apiKeysApi.listGrantAgents().agents
    }

    override suspend fun getMcpGrant(keyId: String, agentId: String): Result<ScheduleMcpConsentView> = safeApiCall {
        apiKeysApi.getMcpGrant(keyId, agentId)
    }

    override suspend fun confirmMcpGrant(
        keyId: String,
        agentId: String,
        authorization: ScheduleAuthorization,
    ): Result<ScheduleMcpConsentView> = safeApiCall {
        apiKeysApi.confirmMcpGrant(keyId, agentId, confirmRunGrantBody(authorization))
    }

    override suspend fun revokeMcpGrant(keyId: String, agentId: String, expectedRevision: String): Result<Unit> = safeApiCall {
        apiKeysApi.revokeMcpGrant(keyId, agentId, RevokeScheduleMcpConsentRequest(expectedRevision))
    }
}
