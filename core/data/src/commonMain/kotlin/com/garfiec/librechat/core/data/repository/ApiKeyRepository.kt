package com.garfiec.librechat.core.data.repository

import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.model.ApiKey
import com.garfiec.librechat.core.model.ApiKeyAgent
import com.garfiec.librechat.core.model.ApiKeysResponse
import com.garfiec.librechat.core.model.request.CreateApiKeyRequest
import com.garfiec.librechat.core.model.schedule.ScheduleAuthorization
import com.garfiec.librechat.core.model.schedule.ScheduleMcpConsentView

interface ApiKeyRepository {
    suspend fun createApiKey(request: CreateApiKeyRequest): Result<ApiKey>
    suspend fun listApiKeys(): Result<ApiKeysResponse>
    suspend fun deleteApiKey(id: String): Result<Unit>

    /** The agents a key can be granted MCP access for, when the list says `grants: true`. */
    suspend fun listGrantAgents(): Result<List<ApiKeyAgent>>

    /** What a run started with key [keyId] may use of [agentId]'s MCP servers and tools. */
    suspend fun getMcpGrant(keyId: String, agentId: String): Result<ScheduleMcpConsentView>

    suspend fun confirmMcpGrant(keyId: String, agentId: String, authorization: ScheduleAuthorization): Result<ScheduleMcpConsentView>

    suspend fun revokeMcpGrant(keyId: String, agentId: String, expectedRevision: String): Result<Unit>
}
